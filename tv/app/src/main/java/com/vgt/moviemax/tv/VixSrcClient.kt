package com.vgt.moviemax.tv

import android.util.Log
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Fetches VixSrc HLS directly from the TV device (residential IP), like Streamflix Reborn.
 * Server-side extraction fails because VixSrc blocks datacenter IPs.
 */
object VixSrcClient {
    private const val TAG = "VixSrcClient"
    private const val BASE_URL = "https://vixsrc.to"
    private const val LANG = "en"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 18_000

    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    data class PlaylistResult(
        val playlistUrl: String,
        val referer: String,
        val variants: List<StreamVariant> = emptyList(),
        val captions: List<StreamCaption> = emptyList(),
        val audioTracks: List<StreamAudioTrack> = emptyList(),
    )

    data class StreamVariant(
        val url: String,
        val resolution: String,
        val bandwidth: Long = 0L,
    )

    data class StreamCaption(
        val url: String,
        val language: String,
        val languageName: String,
    )

    data class StreamAudioTrack(
        val language: String,
        val languageName: String,
        val isDefault: Boolean = false,
    )

    fun fetchPlaylist(
        tmdbId: Int,
        tv: Boolean,
        season: Int,
        episode: Int,
    ): PlaylistResult? {
        if (tmdbId <= 0) return null

        return try {
            val apiPath = if (tv) {
                val s = season.coerceAtLeast(1)
                val e = episode.coerceAtLeast(1)
                "api/tv/$tmdbId/$s/$e?lang=$LANG"
            } else {
                "api/movie/$tmdbId?lang=$LANG"
            }

            val apiBody = httpGet(
                url = "$BASE_URL/$apiPath",
                referer = "$BASE_URL/",
                origin = BASE_URL,
                accept = "application/json, text/plain, */*",
                xhr = true,
            ) ?: return null

            val apiJson = JsonParser.parseString(apiBody).asJsonObject
            val embedPath = apiJson.get("src")?.asString?.trim()?.trimStart('/') ?: return null
            val embedUrl = "$BASE_URL/$embedPath"

            val embedHtml = httpGet(
                url = embedUrl,
                referer = "$BASE_URL/",
                origin = BASE_URL,
                accept = "text/html,application/xhtml+xml",
                xhr = true,
            ) ?: return null

            val playlistBlock = scriptBlock(embedHtml, "window.masterPlaylist")
            val videoId = pickScriptValue(embedHtml, "window.video", "id")
                ?: Regex("""id:\s*['"](\d+)['"]""").find(embedHtml)?.groupValues?.getOrNull(1)
            val token = pickKeyValue(playlistBlock, "token")
            val expires = pickKeyValue(playlistBlock, "expires")
            if (videoId.isNullOrBlank() || token.isNullOrBlank() || expires.isNullOrBlank()) {
                Log.w(TAG, "Missing embed tokens for tmdb=$tmdbId tv=$tv")
                return null
            }

            val basePlaylistUrl = parseActiveStreamUrl(embedHtml)
                ?: pickUnquotedKey(playlistBlock, "url")
                ?: "$BASE_URL/playlist/$videoId"

            val extraParams = linkedMapOf(
                "token" to token,
                "expires" to expires,
                "lang" to LANG,
            )
            if (!basePlaylistUrl.contains("b=1") &&
                Regex("""url:\s*['"][^'"]*b=1""").containsMatchIn(playlistBlock.orEmpty())
            ) {
                extraParams["b"] = "1"
            }
            if (embedHtml.contains("window.canPlayFHD = true")) {
                extraParams["h"] = "1"
            }

            val playlistUrl = appendQueryParams(basePlaylistUrl, extraParams)
            val playlist = httpGet(
                url = playlistUrl,
                referer = embedUrl,
                accept = "*/*",
            ) ?: return null

            if (!playlist.contains("#EXTM3U")) {
                Log.w(TAG, "Playlist missing EXT-M3U for tmdb=$tmdbId")
                return null
            }

            val parsed = parseMasterPlaylist(playlist, playlistUrl)
            Log.i(
                TAG,
                "VixSrc ok tmdb=$tmdbId tv=$tv s=$season e=$episode " +
                    "variants=${parsed.variants.size} captions=${parsed.captions.size} " +
                    "audio=${parsed.audioTracks.size}",
            )
            PlaylistResult(
                playlistUrl = playlistUrl,
                referer = embedUrl,
                variants = parsed.variants,
                captions = parsed.captions,
                audioTracks = parsed.audioTracks,
            )
        } catch (error: Exception) {
            Log.w(TAG, "VixSrc failed tmdb=$tmdbId tv=$tv", error)
            null
        }
    }

    internal fun parseMasterPlaylist(content: String, baseUrl: String): PlaylistResult {
        val variants = mutableListOf<StreamVariant>()
        val captions = mutableListOf<StreamCaption>()
        val audioTracks = mutableListOf<StreamAudioTrack>()
        var pendingStreamInf: String? = null
        val uriRegex = Regex("""URI="([^"]+)"""")
        val nameRegex = Regex("""NAME="([^"]+)"""")
        val languageRegex = Regex("""LANGUAGE="([^"]+)"""")

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> pendingStreamInf = line
                line.startsWith("#EXT-X-MEDIA:TYPE=AUDIO") -> {
                    val name = nameRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    val language = languageRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    audioTracks.add(
                        StreamAudioTrack(
                            language = language.ifBlank { name },
                            languageName = name.ifBlank { language.ifBlank { "Audio" } },
                            isDefault = line.contains("DEFAULT=YES"),
                        )
                    )
                }
                line.startsWith("#EXT-X-MEDIA:TYPE=SUBTITLES") -> {
                    val subtitleUrl = uriRegex.find(line)?.groupValues?.getOrNull(1)?.let { resolveUrl(baseUrl, it) }
                        ?: return@forEach
                    val name = nameRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    val language = languageRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    captions.add(
                        StreamCaption(
                            url = subtitleUrl,
                            language = language.ifBlank { name },
                            languageName = name.ifBlank { language.ifBlank { "Subtitle" } },
                        )
                    )
                }
                line.startsWith("#") -> Unit
                line.isNotBlank() && pendingStreamInf != null -> {
                    val variantUrl = resolveUrl(baseUrl, line)
                    val resolution = Regex("""RESOLUTION=\d+x(\d+)""").find(pendingStreamInf.orEmpty())
                        ?.groupValues?.getOrNull(1)
                        ?: Regex("""rendition=(\d+)p""", RegexOption.IGNORE_CASE).find(variantUrl)
                            ?.groupValues?.getOrNull(1)
                        ?: "0"
                    val bandwidth = Regex("""BANDWIDTH=(\d+)""").find(pendingStreamInf.orEmpty())
                        ?.groupValues?.getOrNull(1)
                        ?.toLongOrNull()
                        ?: 0L
                    variants.add(StreamVariant(url = variantUrl, resolution = resolution, bandwidth = bandwidth))
                    pendingStreamInf = null
                }
            }
        }

        val sortedVariants = variants
            .sortedWith(compareByDescending<StreamVariant> { it.resolution.toIntOrNull() ?: 0 }
                .thenByDescending { it.bandwidth })
            .distinctBy { it.resolution }

        return PlaylistResult(
            playlistUrl = baseUrl,
            referer = "",
            variants = sortedVariants,
            captions = captions.distinctBy { it.language.lowercase() + "|" + it.languageName.lowercase() },
            audioTracks = audioTracks.distinctBy { it.language.lowercase() + "|" + it.languageName.lowercase() },
        )
    }

    private fun resolveUrl(baseUrl: String, relative: String): String {
        if (relative.startsWith("http://") || relative.startsWith("https://")) return relative
        val base = URL(baseUrl)
        return URL(base, relative).toString()
    }

    private fun scriptBlock(html: String, marker: String): String? {
        val start = html.indexOf(marker)
        if (start < 0) return null
        val end = html.indexOf("window.", start + marker.length).let { if (it < 0) html.length else it }
        return html.substring(start, end)
    }

    private fun pickScriptValue(html: String, objectName: String, key: String): String? {
        val block = scriptBlock(html, objectName) ?: return null
        return pickKeyValue(block, key) ?: pickUnquotedKey(block, key)
    }

    /** Reads quoted or unquoted keys, including nested `params: { 'token': '...' }`. */
    private fun pickKeyValue(block: String?, key: String): String? {
        if (block.isNullOrBlank()) return null
        val quotedKey = Regex("""['"]${Regex.escape(key)}['"]\s*:\s*['"]([^'"]+)['"]""")
        return quotedKey.find(block)?.groupValues?.getOrNull(1)
    }

    private fun pickUnquotedKey(block: String?, key: String): String? {
        if (block.isNullOrBlank()) return null
        val pattern = Regex("""\b${Regex.escape(key)}\s*:\s*['"]([^'"]+)['"]""")
        return pattern.find(block)?.groupValues?.getOrNull(1)
    }

    private fun parseActiveStreamUrl(html: String): String? {
        val match = Regex("""window\.streams\s*=\s*(\[[^\]]+\])""").find(html) ?: return null
        val rawJson = match.groupValues[1].replace("\\/", "/")
        return try {
            val streams = JsonParser.parseString(rawJson).asJsonArray
            streams.firstOrNull { element ->
                isActiveJson(element.asJsonObject.get("active"))
            }?.asJsonObject?.get("url")?.asString?.trim()?.takeIf { it.isNotBlank() }
                ?: streams.firstOrNull()?.asJsonObject?.get("url")?.asString?.trim()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun isActiveJson(element: com.google.gson.JsonElement?): Boolean {
        if (element == null || element.isJsonNull || !element.isJsonPrimitive) return false
        val primitive = element.asJsonPrimitive
        return when {
            primitive.isBoolean -> primitive.asBoolean
            primitive.isNumber -> primitive.asInt == 1
            else -> false
        }
    }

    private fun appendQueryParams(url: String, params: Map<String, String>): String {
        val additions = params.entries
            .filter { (_, value) -> value.isNotBlank() }
            .filter { (key, _) -> !Regex("(?:^|[?&])${Regex.escape(key)}=").containsMatchIn(url) }
            .joinToString("&") { (key, value) -> "$key=${encode(value)}" }
        if (additions.isEmpty()) return url
        return if (url.contains("?")) "$url&$additions" else "$url?$additions"
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun httpGet(
        url: String,
        referer: String? = null,
        origin: String? = null,
        accept: String = "*/*",
        xhr: Boolean = false,
    ): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", accept)
            referer?.let { setRequestProperty("Referer", it) }
            origin?.let { setRequestProperty("Origin", it) }
            if (xhr) {
                setRequestProperty("X-Requested-With", "XMLHttpRequest")
            }
            connect()
        }

        return try {
            if (connection.responseCode !in 200..299) {
                Log.w(TAG, "HTTP ${connection.responseCode} for $url")
                null
            } else {
                connection.inputStream.bufferedReader().use { it.readText() }
            }
        } finally {
            connection.disconnect()
        }
    }
}
