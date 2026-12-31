package com.vgt.moviemax.tv

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct MovieBox / Lookr client (ported from HDEPIC-BACKEND's lookr_play.py).
 *
 * Resolves a TMDB title to a Lookr subject id, then fetches direct MP4/HLS
 * streams and subtitle tracks without the MovieMax stream backend.
 */
object MovieBoxClient {
    private const val TAG = "MovieBoxClient"
    private const val API_HOST = "https://api.lookr.cloud"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000

    data class Result(
        val sources: List<MovieVideoSource>,
        val captions: List<MovieCaption>,
        val title: String?,
    )

    private data class Candidate(
        val id: String,
        val title: String,
        val type: Int?,
        val year: String?,
        val hasResource: Boolean,
    )

    private data class PlayInfo(
        val streams: List<JsonObject>,
        val title: String?,
    )

    private val subjectCache = ConcurrentHashMap<String, String>()

    suspend fun fetchMediaFiles(
        subjectId: String?,
        tmdbId: Int?,
        tv: Boolean,
        season: Int,
        episode: Int,
    ): Result? = withContext(Dispatchers.IO) {
        try {
            val lookrId = resolveSubjectId(subjectId, tmdbId, tv) ?: return@withContext null
            val deviceId = md5(UUID.randomUUID().toString().lowercase(Locale.US))
            val play = fetchPlayInfo(lookrId, season, episode, deviceId) ?: return@withContext null
            val sources = makeSources(play.streams)
            if (sources.isEmpty()) return@withContext null
            val captions = fetchCaptions(lookrId, play.streams, season, episode, deviceId)
            Log.i(
                TAG,
                "Lookr resolved subject=$lookrId sources=${sources.size} captions=${captions.size}",
            )
            Result(sources = sources, captions = captions, title = play.title)
        } catch (error: Exception) {
            Log.w(TAG, "MovieBox/Lookr lookup failed", error)
            null
        }
    }

    // MARK: - TMDB -> Lookr subject

    private suspend fun resolveSubjectId(subjectId: String?, tmdbId: Int?, tv: Boolean): String? {
        numericSubjectId(subjectId)?.let { return it }

        val tmdb = tmdbId ?: parseTmdbId(subjectId) ?: return null
        if (tmdb <= 0) return null
        val cacheKey = "$tmdb|${if (tv) "tv" else "movie"}"
        subjectCache[cacheKey]?.let { return it }

        val info = TmdbBrowseClient.fetchBasicInfo(tmdb, tv) ?: return null
        val titles = linkedSetOf(info.title)
        info.originalTitle?.takeIf { it.isNotBlank() }?.let(titles::add)

        for (title in titles) {
            val match = findSubject(title, info.year, tv) ?: continue
            if (subjectCache.size >= 150) subjectCache.clear()
            subjectCache[cacheKey] = match
            return match
        }
        return null
    }

    private suspend fun findSubject(title: String, year: String?, tv: Boolean): String? {
        val candidates = search(title, tv).toMutableList()
        if (bestMatch(candidates, title, year, tv) == null) {
            candidates += search(title, null)
        }
        return bestMatch(candidates, title, year, tv)
    }

    private fun search(title: String, tv: Boolean?): List<Candidate> {
        val body = JsonObject().apply {
            addProperty("keyword", title)
            addProperty("page", 1)
            addProperty("perPage", 12)
            if (tv != null) addProperty("subjectType", if (tv) 2 else 1)
        }
        requestJson("POST", "/wefeed-gogo-bff/subject/search", body = body)?.let { data ->
            val candidates = parseCandidates(data)
            if (candidates.isNotEmpty()) return candidates
        }

        // Some Lookr rollouts only expose the v3 search route.
        val v3Body = JsonObject().apply {
            addProperty("keyword", title)
            addProperty("page", 1)
            addProperty("perPage", 12)
        }
        return requestJson("POST", "/wefeed-gogo-bff/subject/search/v3", body = v3Body)
            ?.let(::parseCandidates)
            ?: emptyList()
    }

    private fun parseCandidates(data: JsonElement): List<Candidate> {
        val root = data.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyList()
        val items = root.arrayOrNull("items") ?: root.arrayOrNull("cards") ?: return emptyList()
        return items.mapNotNull { element ->
            val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val source = item.objectOrNull("subject") ?: item
            val id = source.stringOrNull("subjectId") ?: source.stringOrNull("id") ?: return@mapNotNull null
            val title = source.stringOrNull("title") ?: source.stringOrNull("name") ?: return@mapNotNull null
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            val release = source.stringOrNull("releaseDate") ?: item.stringOrNull("releaseDate")
            val hasResource = source.boolOrNull("hasResource")
                ?: item.boolOrNull("hasResource")
                ?: true
            Candidate(
                id = id,
                title = title,
                type = source.intOrNull("subjectType") ?: item.intOrNull("subjectType"),
                year = release?.take(4),
                hasResource = hasResource,
            )
        }
    }

    private fun bestMatch(
        candidates: List<Candidate>,
        title: String,
        year: String?,
        tv: Boolean,
    ): String? {
        val query = normalize(title)
        val queryTokens = query.split(" ").filter { it.isNotBlank() }.toSet()
        val expectedYear = year?.toIntOrNull()
        var bestId: String? = null
        var bestScore = Int.MIN_VALUE

        for (candidate in candidates) {
            if (!candidate.hasResource) continue
            val type = candidate.type
            if (type != null && type != 0) {
                val candidateIsTv = type == 2 || type == 3
                if (candidateIsTv != tv) continue
            }

            val name = normalize(candidate.title)
            var score = when {
                name == query -> 100
                name.contains(query) || query.contains(name) -> 72
                else -> {
                    val tokens = name.split(" ").filter { it.isNotBlank() }.toSet()
                    val overlap = queryTokens.intersect(tokens).size
                    val ratio = overlap.toDouble() / queryTokens.size.coerceAtLeast(1)
                    when {
                        ratio >= 0.75 -> 60
                        ratio >= 0.5 -> 40
                        else -> continue
                    }
                }
            }

            if (expectedYear != null) {
                val candidateYear = candidate.year?.toIntOrNull()
                if (candidateYear != null) {
                    score += when {
                        candidateYear == expectedYear -> 30
                        kotlin.math.abs(candidateYear - expectedYear) <= 1 -> 10
                        else -> -25
                    }
                }
            }
            if (candidate.hasResource) score += 5

            if (score > bestScore) {
                bestScore = score
                bestId = candidate.id
            }
        }

        return bestId?.takeIf { bestScore >= 65 }
    }

    // MARK: - Lookr playback

    private fun fetchPlayInfo(
        subjectId: String,
        season: Int,
        episode: Int,
        deviceId: String,
    ): PlayInfo? {
        val data = requestJson(
            method = "GET",
            path = "/wefeed-gogo-bff/subject/play-info",
            query = linkedMapOf(
                "subjectId" to subjectId,
                "se" to season.coerceAtLeast(0).toString(),
                "ep" to episode.coerceAtLeast(0).toString(),
                "onlyRes" to "true",
            ),
            deviceId = deviceId,
        ) ?: return null
        val root = data.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val streams = root.arrayOrNull("streams")
            ?.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }
            ?: return null
        if (streams.isEmpty()) return null
        return PlayInfo(streams = streams, title = root.stringOrNull("title"))
    }

    private fun makeSources(streams: List<JsonObject>): List<MovieVideoSource> {
        val seen = mutableSetOf<String>()
        return streams.mapNotNull { stream ->
            val url = stream.stringOrNull("url")?.trim().orEmpty()
            if (url.isBlank() || !seen.add(url)) return@mapNotNull null
            val format = stream.stringOrNull("format")
            val formatLower = format.orEmpty().lowercase(Locale.US)
            val isM3u8 = formatLower.contains("m3u8") ||
                formatLower.contains("hls") ||
                url.lowercase(Locale.US).contains(".m3u8")
            val resolution = resolutionText(stream.get("resolutions") ?: stream.get("resolution"))
            val size = stream.longOrNull("size") ?: 0L
            MovieVideoSource(
                url = url,
                resolution = resolution,
                size = size,
                isM3u8 = isM3u8,
                headers = HashMap(playbackHeaders(url)),
                provider = MovieVideoSource.PROVIDER_MOVIEBOX,
            )
        }
    }

    private fun fetchCaptions(
        subjectId: String,
        streams: List<JsonObject>,
        season: Int,
        episode: Int,
        deviceId: String,
    ): List<MovieCaption> {
        val resource = streams.maxByOrNull { resolutionHeight(it) } ?: return emptyList()
        val resourceId = resource.stringOrNull("id") ?: return emptyList()
        val data = requestJson(
            method = "GET",
            path = "/wefeed-gogo-bff/subject/get-ext-captions",
            query = linkedMapOf(
                "subjectId" to subjectId,
                "resourceId" to resourceId,
                "se" to season.coerceAtLeast(0).toString(),
                "ep" to episode.coerceAtLeast(0).toString(),
            ),
            deviceId = deviceId,
        ) ?: return emptyList()
        val rows = data.takeIf { it.isJsonObject }?.asJsonObject
            ?.arrayOrNull("extCaptions")
            ?: return emptyList()
        val seen = mutableSetOf<String>()
        return rows.mapNotNull { element ->
            val row = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val url = row.stringOrNull("url")?.trim().orEmpty()
            if (url.isBlank() || !seen.add(url)) return@mapNotNull null
            val language = row.stringOrNull("lan").orEmpty()
            val name = row.stringOrNull("lanName")?.takeIf { it.isNotBlank() } ?: language
            MovieCaption(
                url = url,
                language = language,
                languageName = name.ifBlank { "Subtitle" },
                provider = MovieVideoSource.PROVIDER_MOVIEBOX,
            )
        }
    }

    private fun resolutionHeight(stream: JsonObject): Int {
        val text = resolutionText(stream.get("resolutions") ?: stream.get("resolution"))
        return text.toIntOrNull() ?: 0
    }

    private fun resolutionText(value: JsonElement?): String {
        val raw = primitiveText(value)?.trim().orEmpty()
        if (raw.equals("auto", ignoreCase = true)) return "auto"
        val digits = raw.filter { it.isDigit() }
        return digits.ifBlank { "0" }
    }

    // MARK: - Networking

    private fun requestJson(
        method: String,
        path: String,
        query: Map<String, String>? = null,
        body: JsonObject? = null,
        deviceId: String = md5(UUID.randomUUID().toString().lowercase(Locale.US)),
    ): JsonElement? {
        val url = buildString {
            append(API_HOST)
            append(path)
            if (!query.isNullOrEmpty()) {
                append('?')
                append(
                    query.entries.joinToString("&") { (key, value) ->
                        "${encode(key)}=${encode(value)}"
                    },
                )
            }
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = method
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "okhttp/4.12.0")
            lookrHeaders(deviceId).forEach { (key, value) -> setRequestProperty(key, value) }
        }
        return try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { stream ->
                    stream.write(body.toString().toByteArray(StandardCharsets.UTF_8))
                }
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "Lookr HTTP $code for $path")
                return null
            }
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JsonParser.parseString(text).takeIf { it.isJsonObject }?.asJsonObject
                ?: return null
            val resultCode = root.intOrNull("code") ?: 1
            if (resultCode != 0) {
                Log.w(TAG, "Lookr error code=$resultCode message=${root.stringOrNull("message")}")
                return null
            }
            root.get("data")
        } catch (error: Exception) {
            Log.w(TAG, "Lookr request failed ($method $path)", error)
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun lookrHeaders(deviceId: String): Map<String, String> {
        val timestamp = System.currentTimeMillis().toString()
        val signature = md5(timestamp.reversed().toString())
        val info = JsonObject().apply {
            addProperty("package_name", "com.wecloud.lookr")
            addProperty("version_name", "3.0.15")
            addProperty("version_code", 315)
            addProperty("os", "android")
            addProperty("os_version", "14")
            addProperty("device_id", deviceId)
            addProperty("install_store", "gp")
            addProperty("brand", "Google")
            addProperty("model", "Pixel 7")
            addProperty("system_language", "en")
            addProperty("net", "NETWORK_WIFI")
            addProperty("region", "US")
            addProperty("timezone", "America/New_York")
            addProperty("sp_code", "")
        }
        return mapOf(
            "LR-Client-Token" to "$timestamp,$signature",
            "X-Client-Info" to info.toString(),
            "X-Client-Status" to "1",
        )
    }

    /** Direct CDN playback headers — mirrors HDEPIC-BACKEND constants.py. */
    private fun playbackHeaders(url: String): Map<String, String> {
        val host = runCatching { URL(url).host.lowercase(Locale.US) }.getOrDefault("")
        if (host == "bcdnxw.hakunaymatata.com" || host.endsWith(".bcdnxw.hakunaymatata.com")) {
            return mapOf(
                "Accept" to "*/*",
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36",
                "Origin" to "https://netfilm.world",
                "Referer" to "https://netfilm.world/",
            )
        }
        val sheguMarkers = listOf(
            "movieboxnoob.", "shegu.", "bright67.", "cinejoy.", "wing.", "solarpanelcleaning.",
        )
        if (sheguMarkers.any { host.contains(it) }) {
            return mapOf(
                "Accept" to "*/*",
                "User-Agent" to "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1",
                "Origin" to "https://cinejoy.pk",
                "Referer" to "https://cinejoy.pk/",
            )
        }
        return mapOf(
            "Accept" to "*/*",
            "User-Agent" to "okhttp/4.12.0",
        )
    }

    // MARK: - Helpers

    private fun numericSubjectId(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.length >= 6 && trimmed.all { it.isDigit() }) return trimmed
        if (trimmed.contains("id=")) {
            val id = trimmed.substringAfter("id=").substringBefore("&").trim()
            if (id.length >= 6 && id.all { it.isDigit() }) return id
        }
        return null
    }

    private fun parseTmdbId(subjectId: String?): Int? {
        val raw = subjectId?.trim().orEmpty()
        if (!raw.startsWith("tmdb:", ignoreCase = true)) return null
        return raw.split(':').lastOrNull()?.toIntOrNull()
    }

    private fun normalize(value: String): String {
        val folded = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.US)
            .replace("&", " and ")
        return Regex("[^a-z0-9]+").replace(folded, " ").trim()
    }

    private fun primitiveText(value: JsonElement?): String? {
        if (value == null || value.isJsonNull || !value.isJsonPrimitive) return null
        return runCatching { value.asString }.getOrNull()
    }

    private fun md5(value: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(value.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun JsonObject.stringOrNull(key: String): String? {
        val element = get(key) ?: return null
        return primitiveText(element)
    }

    private fun JsonObject.intOrNull(key: String): Int? {
        val element = get(key) ?: return null
        if (element.isJsonNull || !element.isJsonPrimitive) return null
        return runCatching {
            if (element.asJsonPrimitive.isNumber) element.asInt else element.asString.toIntOrNull()
        }.getOrNull()
    }

    private fun JsonObject.boolOrNull(key: String): Boolean? {
        val element = get(key) ?: return null
        if (element.isJsonNull || !element.isJsonPrimitive) return null
        return runCatching { element.asBoolean }.getOrNull()
    }

    private fun JsonObject.longOrNull(key: String): Long? {
        val element = get(key) ?: return null
        if (element.isJsonNull || !element.isJsonPrimitive) return null
        return runCatching {
            if (element.asJsonPrimitive.isNumber) element.asLong else element.asString.toLongOrNull()
        }.getOrNull()
    }

    private fun JsonObject.objectOrNull(key: String): JsonObject? {
        val element = get(key) ?: return null
        return element.takeIf { it.isJsonObject }?.asJsonObject
    }

    private fun JsonObject.arrayOrNull(key: String): JsonArray? {
        val element = get(key) ?: return null
        return element.takeIf { it.isJsonArray }?.asJsonArray
    }
}
