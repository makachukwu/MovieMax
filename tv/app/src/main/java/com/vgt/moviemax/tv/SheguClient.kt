package com.vgt.moviemax.tv

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Cinejoy / Shegu for Android TV.
 * Sequential mirror probe (cached wasm); master heights fetched once after first hit.
 * Captions never block resolve. Playback resume must start at 0 then seek after READY.
 */
object SheguClient {
    private const val TAG = "SheguClient"
    const val API_BASE = "https://api.shegu.st"
    const val SITE_ORIGIN = "https://cinejoy.to"
    private const val SUBTITLES_BASE = "https://subtitles.shegu.st"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 12_000
    private const val CAPTIONS_ATTACH_TIMEOUT_MS = 400L

    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val preferredServers = listOf(
        "Lisbon", "Nebula", "Solara", "Athens", "Joy", "Castle", "Sakura", "Canaias",
    )

    data class Playlist(
        val playlistUrl: String,
        val referer: String,
        val server: String,
        val variants: List<VixSrcClient.StreamVariant>,
        val captions: List<VixSrcClient.StreamCaption>,
    )

    fun fetchPlaylist(tmdbId: Int, tv: Boolean, season: Int, episode: Int): Playlist? {
        if (tmdbId <= 0) return null
        return try {
            val pathAction = if (tv) "series" else "movie"
            val payload = linkedMapOf("tmdb" to tmdbId.toString()).also { map ->
                if (tv) {
                    map["season"] = season.coerceAtLeast(1).toString()
                    map["episode"] = episode.coerceAtLeast(1).toString()
                }
            }

            val captionsExecutor = Executors.newSingleThreadExecutor()
            val captionsFuture = captionsExecutor.submit<List<VixSrcClient.StreamCaption>> {
                fetchCaptions(tmdbId, tv, season, episode)
            }
            try {
                val tried = linkedSetOf<String>()
                fun tryName(name: String): Playlist? {
                    if (!tried.add(name)) return null
                    return resolveServer(name, pathAction, payload, emptyList(), parseVariants = false)
                }

                var base: Playlist? = null
                for (name in preferredServers) {
                    base = tryName(name)
                    if (base != null) break
                }
                if (base == null) {
                    val remote = runCatching { fetchServerNames() }.getOrDefault(emptyList())
                    for (name in preferServers(remote)) {
                        base = tryName(name)
                        if (base != null) break
                    }
                }
                val playlist = base ?: return null

                val variants = fetchVariants(playlist.playlistUrl, playbackHeaders())
                val captions = runCatching {
                    captionsFuture.get(CAPTIONS_ATTACH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }.getOrDefault(emptyList())
                val merged = playlist.copy(
                    variants = variants,
                    captions = dedupeCaptions(playlist.captions + captions),
                )
                Log.i(
                    TAG,
                    "Shegu ok tmdb=$tmdbId tv=$tv s=$season e=$episode server=${merged.server} " +
                        "variants=${merged.variants.size} caps=${merged.captions.size}",
                )
                merged
            } finally {
                captionsFuture.cancel(false)
                captionsExecutor.shutdownNow()
            }
        } catch (error: Exception) {
            Log.w(TAG, "Shegu failed tmdb=$tmdbId tv=$tv", error)
            null
        }
    }

    fun playbackHeaders(referer: String = "$SITE_ORIGIN/"): Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT,
        "Referer" to referer,
        "Origin" to SITE_ORIGIN,
        "Accept" to "*/*",
        "Accept-Language" to "en-US,en;q=0.9",
    )

    fun fetchCaptions(
        tmdbId: Int,
        tv: Boolean,
        season: Int,
        episode: Int,
    ): List<VixSrcClient.StreamCaption> {
        var url = "$SUBTITLES_BASE/subtitles?type=${if (tv) "tv" else "movie"}&tmdb=$tmdbId"
        if (tv) {
            url += "&season=${season.coerceAtLeast(1)}&episode=${episode.coerceAtLeast(1)}"
        }
        val body = httpGet(url, playbackHeaders()) ?: return emptyList()
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            val items = root.getAsJsonArray("subtitles") ?: return emptyList()
            val mapped = buildList {
                items.forEach { element ->
                    val item = element as? JsonObject ?: return@forEach
                    val capUrl = item.str("url")?.takeIf { it.isNotBlank() } ?: return@forEach
                    val language = item.str("language").orEmpty()
                    val display = item.str("display") ?: language
                    add(
                        VixSrcClient.StreamCaption(
                            url = capUrl,
                            language = language,
                            languageName = prettyCaptionName(language, display),
                        ),
                    )
                }
            }
            val english = mapped.filter { it.language.lowercase().startsWith("en") }
            if (english.size >= 3) return english.take(8)
            (english + mapped.filter { !it.language.lowercase().startsWith("en") }).take(12)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun resolveServer(
        name: String,
        pathAction: String,
        payload: Map<String, String>,
        captions: List<VixSrcClient.StreamCaption>,
        parseVariants: Boolean,
    ): Playlist? {
        val json = sealedPost("/$name/$pathAction", payload) ?: return null
        if (json.get("status")?.takeIf { !it.isJsonNull }?.asInt != 200) return null
        val streams = json.getAsJsonObject("data")?.getAsJsonArray("stream") ?: return null
        for (element in streams) {
            val stream = element as? JsonObject ?: continue
            val type = stream.str("type")?.lowercase().orEmpty()
            if (type == "hls") {
                val playlist = stream.str("playlist")?.takeIf { it.startsWith("http") } ?: continue
                val headers = playbackHeaders()
                val variants = if (parseVariants) fetchVariants(playlist, headers) else emptyList()
                val streamCaptions = parseInlineCaptions(stream.get("captions")) + captions
                return Playlist(
                    playlistUrl = playlist,
                    referer = "$SITE_ORIGIN/",
                    server = name,
                    variants = variants,
                    captions = dedupeCaptions(streamCaptions),
                )
            }
            if (type == "file") {
                val qualities = stream.getAsJsonObject("qualities") ?: continue
                for ((res, value) in qualities.entrySet()) {
                    val map = value as? JsonObject ?: continue
                    val url = map.str("url")?.takeIf { it.startsWith("http") } ?: continue
                    val isHls = map.str("type")?.equals("hls", ignoreCase = true) == true ||
                        url.contains(".m3u8", ignoreCase = true)
                    if (!isHls) continue
                    val resolution = res.filter { it.isDigit() }.ifBlank { "auto" }
                    return Playlist(
                        playlistUrl = url,
                        referer = "$SITE_ORIGIN/",
                        server = name,
                        variants = listOf(
                            VixSrcClient.StreamVariant(
                                url = url,
                                resolution = resolution,
                                bandwidth = 0L,
                            ),
                        ),
                        captions = captions,
                    )
                }
            }
        }
        return null
    }

    private fun fetchVariants(
        playlistUrl: String,
        headers: Map<String, String>,
    ): List<VixSrcClient.StreamVariant> {
        val body = httpGet(playlistUrl, headers) ?: return emptyList()
        if (!body.contains("#EXTM3U")) return emptyList()
        return VixSrcClient.parseMasterPlaylist(body, playlistUrl).variants
    }

    private fun preferServers(names: List<String>): List<String> {
        val seen = linkedSetOf<String>()
        val out = mutableListOf<String>()
        for (name in preferredServers) {
            if (name in names && seen.add(name)) out += name
        }
        for (name in names) {
            if (seen.add(name)) out += name
        }
        return out
    }

    private fun fetchServerNames(): List<String> {
        val body = httpGet("$API_BASE/servers", playbackHeaders()) ?: return emptyList()
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            val servers = root.getAsJsonArray("servers") ?: return emptyList()
            buildList {
                servers.forEach { element ->
                    val item = element as? JsonObject ?: return@forEach
                    if (item.str("status") != "ok") return@forEach
                    item.str("name")?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseInlineCaptions(raw: com.google.gson.JsonElement?): List<VixSrcClient.StreamCaption> {
        val array = raw as? JsonArray ?: return emptyList()
        return buildList {
            array.forEach { element ->
                val item = element as? JsonObject ?: return@forEach
                val url = item.str("url") ?: item.str("file")
                if (url.isNullOrBlank() || !url.startsWith("http")) return@forEach
                val language = item.str("language") ?: item.str("lang").orEmpty()
                val name = item.str("label") ?: item.str("display") ?: language
                add(
                    VixSrcClient.StreamCaption(
                        url = url,
                        language = language,
                        languageName = name.ifBlank { "Subtitle" },
                    ),
                )
            }
        }
    }

    private fun dedupeCaptions(
        captions: List<VixSrcClient.StreamCaption>,
    ): List<VixSrcClient.StreamCaption> {
        val seen = linkedSetOf<String>()
        return captions.filter { seen.add(it.url) }
    }

    private fun prettyCaptionName(language: String, display: String): String {
        val lang = language.trim()
        if (lang.isNotEmpty()) {
            val name = runCatching {
                Locale.forLanguageTag(lang).displayLanguage.takeIf { it.isNotBlank() && it != lang }
                    ?: Locale("en").getDisplayLanguage(Locale.forLanguageTag(lang))
            }.getOrNull()
            if (!name.isNullOrBlank() && !name.equals(lang, ignoreCase = true)) return name
        }
        val raw = display.trim().ifBlank { return "Subtitle" }
        return Regex("""\s*\(\d+\)\s*$""").replace(raw, "").trim().ifBlank { raw }
    }

    private fun sealedPost(path: String, payload: Map<String, String>): JsonObject? {
        return try {
            val sealed = SheguSealer.seal(path, payload)
            val connection = (URL("$API_BASE/g").openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "text/plain;charset=UTF-8")
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Origin", SITE_ORIGIN)
                setRequestProperty("Referer", "$SITE_ORIGIN/")
                connect()
            }
            try {
                connection.outputStream.use { it.write(sealed.body) }
                if (connection.responseCode !in 200..299) {
                    Log.i(TAG, "Shegu sealed POST $path -> ${connection.responseCode}")
                    return null
                }
                val encrypted = connection.inputStream.use { it.readBytes() }
                val plain = SheguSealer.decrypt(encrypted, sealed)
                JsonParser.parseString(String(plain, Charsets.UTF_8)).asJsonObject
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            Log.w(TAG, "Shegu sealed POST $path failed", error)
            null
        }
    }

    private fun httpGet(url: String, headers: Map<String, String>): String? {
        return try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
                connect()
            }
            try {
                if (connection.responseCode !in 200..299) {
                    Log.w(TAG, "HTTP ${connection.responseCode} for $url")
                    null
                } else {
                    connection.inputStream.bufferedReader().use { it.readText() }
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            Log.w(TAG, "GET failed $url: ${error.message}")
            null
        }
    }

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() }
}
