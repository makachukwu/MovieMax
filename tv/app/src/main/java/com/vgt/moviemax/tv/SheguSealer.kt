package com.vgt.moviemax.tv

import android.util.Log
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.wasm.Parser
import com.dylibso.chicory.wasm.WasmModule
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seals Shegu/Cinejoy requests with crush.wasm.
 * Caches the parsed module — re-parsing on every seal is too slow on Android TV.
 */
internal object SheguSealer {
    private const val TAG = "SheguSealer"
    private const val HEADER_SIZE = 98
    private const val RANDOM_SIZE = 44
    private const val OVERHEAD = 512
    private val AAD_PREFIX = "lumen-gate-v2".toByteArray(Charsets.UTF_8)

    data class Sealed(
        val responseKey: ByteArray,
        val keyId: Int,
        val ephemeralPublic: ByteArray,
        val body: ByteArray,
    )

    private val lock = Any()
    private var wasmBytes: ByteArray? = null
    private var cachedModule: WasmModule? = null

    fun warmUp() {
        Thread({
            runCatching {
                synchronized(lock) { ensureModule() }
                Log.i(TAG, "crush.wasm module ready")
            }.onFailure { Log.w(TAG, "warmUp failed", it) }
        }, "shegu-warmup").apply { isDaemon = true }.start()
    }

    fun seal(path: String, payload: Map<String, String>): Sealed = synchronized(lock) {
        Thread.interrupted()
        sealSync(path, payload)
    }

    private fun ensureModule(): WasmModule {
        cachedModule?.let { return it }
        val bytes = loadWasm() ?: throw IllegalStateException("crush.wasm unavailable")
        return Parser.parse(bytes).also { cachedModule = it }
    }

    private fun sealSync(path: String, payload: Map<String, String>): Sealed {
        val module = ensureModule()
        val instance = Instance.builder(module).build()
        val memory = instance.memory()
            ?: throw IllegalStateException("crush.wasm missing memory export")
        val alloc = instance.export("alloc")
        val dealloc = instance.export("dealloc")
        val sealRequest = instance.export("seal_request")

        val payloadJson = JSONObject()
        payload.forEach { (key, value) -> payloadJson.put(key, value) }
        val envelope = JSONObject()
            .put("path", path)
            .put("payload", payloadJson)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val rand = ByteArray(RANDOM_SIZE).also { SecureRandom().nextBytes(it) }
        val outCap = envelope.size + OVERHEAD

        val jsonPtr = alloc.apply(envelope.size.toLong())[0].toInt()
        val randPtr = alloc.apply(rand.size.toLong())[0].toInt()
        val outPtr = alloc.apply(outCap.toLong())[0].toInt()
        try {
            memory.write(jsonPtr, envelope)
            memory.write(randPtr, rand)
            val sealedLen = sealRequest.apply(
                jsonPtr.toLong(),
                envelope.size.toLong(),
                randPtr.toLong(),
                rand.size.toLong(),
                outPtr.toLong(),
                outCap.toLong(),
            )[0].toInt()
            if (sealedLen <= HEADER_SIZE || sealedLen > outCap) {
                throw IllegalStateException("seal_request failed: $sealedLen")
            }
            val sealed = memory.readBytes(outPtr, sealedLen)
            return Sealed(
                responseKey = sealed.copyOfRange(0, 32),
                keyId = sealed[32].toInt() and 0xFF,
                ephemeralPublic = sealed.copyOfRange(33, HEADER_SIZE),
                body = sealed.copyOfRange(HEADER_SIZE, sealed.size),
            )
        } finally {
            runCatching { dealloc.apply(jsonPtr.toLong(), envelope.size.toLong()) }
            runCatching { dealloc.apply(randPtr.toLong(), rand.size.toLong()) }
            runCatching { dealloc.apply(outPtr.toLong(), outCap.toLong()) }
        }
    }

    fun decrypt(response: ByteArray, sealed: Sealed): ByteArray {
        if (response.size <= 12 + 16) throw IllegalArgumentException("shegu response too short")
        val iv = response.copyOfRange(0, 12)
        val ciphertextAndTag = response.copyOfRange(12, response.size)
        val aad = ByteArray(AAD_PREFIX.size + 3 + sealed.ephemeralPublic.size).also { out ->
            System.arraycopy(AAD_PREFIX, 0, out, 0, AAD_PREFIX.size)
            out[AAD_PREFIX.size] = 0
            out[AAD_PREFIX.size + 1] = 2
            out[AAD_PREFIX.size + 2] = sealed.keyId.toByte()
            System.arraycopy(
                sealed.ephemeralPublic,
                0,
                out,
                AAD_PREFIX.size + 3,
                sealed.ephemeralPublic.size,
            )
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(sealed.responseKey, "AES"),
            GCMParameterSpec(128, iv),
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertextAndTag)
    }

    private fun loadWasm(): ByteArray? {
        wasmBytes?.let { return it }
        val app = runCatching { MovieMaxTvApp.instance }.getOrNull() ?: return downloadWasm()?.also {
            wasmBytes = it
        }
        val fromAssets = runCatching {
            app.assets.open("crush.wasm").use { it.readBytes() }
        }.getOrNull()
        if (fromAssets != null && fromAssets.isNotEmpty()) {
            wasmBytes = fromAssets
            return fromAssets
        }
        val cache = File(app.cacheDir, "crush.wasm")
        if (cache.isFile && cache.length() > 0) {
            val cached = cache.readBytes()
            wasmBytes = cached
            return cached
        }
        val remote = downloadWasm() ?: return null
        runCatching { cache.writeBytes(remote) }
        wasmBytes = remote
        return remote
    }

    private fun downloadWasm(): ByteArray? {
        return try {
            val connection = (URL("${SheguClient.API_BASE}/crush.wasm").openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 20_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", SheguClient.USER_AGENT)
                setRequestProperty("Referer", "${SheguClient.SITE_ORIGIN}/")
                setRequestProperty("Origin", SheguClient.SITE_ORIGIN)
                connect()
            }
            try {
                if (connection.responseCode !in 200..299) {
                    Log.w(TAG, "crush.wasm HTTP ${connection.responseCode}")
                    null
                } else {
                    connection.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() }
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            Log.w(TAG, "crush.wasm download failed", error)
            null
        }
    }
}
