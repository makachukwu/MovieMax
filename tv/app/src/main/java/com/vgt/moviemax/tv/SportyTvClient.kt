package com.vgt.moviemax.tv

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * SportyTV live on the TV (residential NG IP): event list + signed playback URLs.
 * Skips the legacy backend for both listing and playback when possible.
 */
object SportyTvClient {
    private const val TAG = "SportyTvClient"
    private const val BASE_URL = "https://sporty.com"
    private const val PLAY_URL_BASE = "sportytv://"
    private const val LEAGUE = "SportyTV"
    private const val SUCCESS_CODE = 10_000
    private const val TZ_OFFSET = "+01:00"
    private const val APP_VERSION = "2.36.1"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private val LAGOS_TIMEZONE = java.util.TimeZone.getTimeZone("Africa/Lagos")

    const val USER_AGENT = "okhttp/4.12.0"

    data class PlaybackResult(
        val url: String,
        val headers: Map<String, String>,
    )

    fun fetchMatches(context: Context): List<LiveMatchResponse> {
        return try {
            val events = collectEvents(context)
            var fallbackThumb = ""
            val eventMatches = events.mapNotNull { event ->
                eventToMatch(event)?.also { match ->
                    if (fallbackThumb.isBlank() && !match.thumbnail.isNullOrBlank()) {
                        fallbackThumb = match.thumbnail!!
                    }
                }
            }
            val matches = ArrayList<LiveMatchResponse>(eventMatches.size + 1)
            matches.add(channel247Match(fallbackThumb))
            matches.addAll(eventMatches)
            Log.i(TAG, "SportyTV matches=${matches.size}")
            matches
        } catch (error: Exception) {
            Log.w(TAG, "SportyTV list failed", error)
            emptyList()
        }
    }

    private fun collectEvents(context: Context): List<com.google.gson.JsonObject> {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .apply { timeZone = LAGOS_TIMEZONE }
            .format(java.util.Date())
        val carousel = sportyGetList(
            context,
            "/api/media/v3/sporty-tv/events/carousel",
        )
        val byDate = sportyGetList(
            context,
            "/api/media/v3/sporty-tv/events/by-date?date=$today&userTimeZone=${encode(TZ_OFFSET)}",
        )

        val events = linkedMapOf<String, com.google.gson.JsonObject>()
        for (batch in listOf(carousel, byDate)) {
            for (item in batch) {
                val status = item.get("liveStreamStatus")?.asString.orEmpty().uppercase()
                if (status !in setOf("LIVE", "SCHEDULED")) continue
                val eventId = item.get("id")?.asString?.trim().orEmpty()
                if (eventId.isBlank()) continue
                events.putIfAbsent(eventId, item)
            }
        }

        return events.values.sortedWith(
            compareBy(
                { if (it.get("liveStreamStatus")?.asString.orEmpty().uppercase() == "LIVE") 0 else 1 },
                { eventTimestamp(it) ?: 0L },
            ),
        )
    }

    private fun channel247Match(thumbnail: String): LiveMatchResponse {
        return LiveMatchResponse(
            id = "sportytv-channel247",
            title = "SportyTV 24/7",
            time = "Live",
            scheduledTime = "Live",
            league = LEAGUE,
            thumbnail = thumbnail.takeIf { it.isNotBlank() },
            streamUrl = listPlayUrl("sportytv-channel247"),
            referrer = "",
            origin = "",
            userAgent = USER_AGENT,
            cookie = null,
        )
    }

    private fun eventToMatch(event: com.google.gson.JsonObject): LiveMatchResponse? {
        val eventId = event.get("id")?.asString?.trim().orEmpty()
        if (eventId.isBlank()) return null
        val status = event.get("liveStreamStatus")?.asString.orEmpty().uppercase()
        val title = event.get("title")?.asString?.trim().orEmpty().ifBlank { "SportyTV Live" }
        val startLabel = formatStartTime(event)
        val timeLabel = if (status == "LIVE") "Live" else startLabel.ifBlank { "Upcoming" }
        val matchId = "sportytv-$eventId"
        return LiveMatchResponse(
            id = matchId,
            title = title,
            time = timeLabel,
            scheduledTime = startLabel.ifBlank { timeLabel },
            league = LEAGUE,
            thumbnail = pickThumbnail(event),
            streamUrl = listPlayUrl(matchId),
            referrer = "",
            origin = "",
            userAgent = USER_AGENT,
            cookie = null,
        )
    }

    private fun listPlayUrl(matchId: String): String = PLAY_URL_BASE + matchId

    private fun pickThumbnail(event: com.google.gson.JsonObject): String? {
        event.getAsJsonObject("thumbnails")?.let { thumbs ->
            for (key in listOf("web", "wap")) {
                thumbs.get(key)?.asString?.trim()?.takeIf { it.startsWith("http") }?.let { return it }
            }
        }
        for (key in listOf("heroImage", "thumbnail", "image")) {
            event.get(key)?.asString?.trim()?.takeIf { it.startsWith("http") }?.let { return it }
        }
        return null
    }

    private fun formatStartTime(event: com.google.gson.JsonObject): String {
        val status = event.get("liveStreamStatus")?.asString.orEmpty().uppercase()
        if (status == "LIVE") return "Live"
        val ts = eventTimestamp(event) ?: return status.replaceFirstChar { it.titlecase() }
            .ifBlank { "Upcoming" }
        return java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(ts * 1000L))
    }

    private fun eventTimestamp(event: com.google.gson.JsonObject): Long? {
        val raw = event.get("liveStreamStartTime") ?: return null
        val ts = when {
            raw.isJsonNull -> return null
            raw.isJsonPrimitive && raw.asJsonPrimitive.isNumber -> raw.asLong
            else -> raw.asString.toLongOrNull()
        } ?: return null
        return if (ts > 10_000_000_000L) ts / 1000L else ts
    }

    private fun sportyGetList(context: Context, path: String): List<com.google.gson.JsonObject> {
        val data = sportyGetData(context, path) ?: return emptyList()
        if (!data.isJsonArray) return emptyList()
        return data.asJsonArray.mapNotNull { element ->
            element.takeIf { it.isJsonObject }?.asJsonObject
        }
    }

    fun isSportyMatch(movie: Movie): Boolean {
        return matchId(movie) != null
    }

    fun matchId(movie: Movie): String? {
        movie.subjectId
            ?.takeIf { it.startsWith("sportytv-") }
            ?.let { return it }
        val url = movie.videoUrl.orEmpty()
        return Regex("sportytv-[A-Za-z0-9_-]+").find(url)?.value
    }

    fun resolvePlayback(context: Context, movie: Movie): PlaybackResult? {
        val matchId = matchId(movie) ?: return null
        return resolvePlayback(context, matchId)
    }

    fun resolvePlayback(context: Context, matchId: String): PlaybackResult? {
        if (!matchId.startsWith("sportytv-")) return null
        return try {
            val path = when (matchId) {
                "sportytv-channel247" ->
                    "/api/media/v3/sporty-tv/stream?userTimeZone=${encode(TZ_OFFSET)}"
                else -> {
                    val videoId = matchId.removePrefix("sportytv-")
                    if (videoId.isBlank()) return null
                    "/api/media/v3/sporty-tv/video/$videoId"
                }
            }
            val payload = sportyGetData(context, path)?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            extractPlayback(payload)?.let { (url, cookie) ->
                Log.i(TAG, "SportyTV ok match=$matchId host=${URL(url).host}")
                PlaybackResult(url = url, headers = playbackHeaders(context, cookie))
            }
        } catch (error: Exception) {
            Log.w(TAG, "SportyTV resolve failed match=$matchId", error)
            null
        }
    }

    private fun playbackHeaders(context: Context, cookie: String): Map<String, String> {
        return buildMap {
            put("User-Agent", USER_AGENT)
            put("Accept", "*/*")
            put("Referer", "$BASE_URL/")
            put("Origin", BASE_URL)
            if (cookie.isNotBlank()) put("Cookie", cookie)
        }
    }

    private fun sportyGetData(context: Context, path: String): com.google.gson.JsonElement? {
        val connection = (URL("$BASE_URL$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Sporty-Brand", "sporty-tv")
            setRequestProperty("Platform", "android")
            setRequestProperty("App-Version", APP_VERSION)
            setRequestProperty("Device-Id", LocalContentStore.deviceId(context))
            setRequestProperty("download-source", "google-play-store")
            setRequestProperty("country-code", "ng")
            setRequestProperty("accept-language", "en")
            setRequestProperty("PhoneModel", "Pixel 7")
            connect()
        }

        val code = connection.responseCode
        val body = if (code in 200..299) {
            connection.inputStream.bufferedReader().use { it.readText() }
        } else {
            connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        }
        connection.disconnect()

        if (code !in 200..299) {
            Log.w(TAG, "SportyTV HTTP $code path=$path body=${body.take(120)}")
            return null
        }

        val root = JsonParser.parseString(body).asJsonObject
        if (root.get("bizCode")?.asInt != SUCCESS_CODE) {
            Log.w(TAG, "SportyTV bizCode=${root.get("bizCode")} path=$path")
            return null
        }
        return root.get("data")
    }

    private fun extractPlayback(payload: JsonObject): Pair<String, String>? {
        if (payload.get("limitReached")?.asBoolean == true) {
            Log.w(TAG, "SportyTV limitReached")
            return null
        }

        val signed = payload.getAsJsonObject("signedQueryParams")
        val cookie = cloudFrontCookie(signed)
        val inner = payload.getAsJsonObject("data")
        val rawUrl = inner?.get("url")?.asString?.trim()
            ?: payload.get("streamUrl")?.asString?.trim()
            ?: payload.get("url")?.asString?.trim()
        if (rawUrl.isNullOrBlank() || !rawUrl.startsWith("http")) return null
        return appendSignedParams(rawUrl, signed) to cookie
    }

    private fun cloudFrontCookie(signed: JsonObject?): String {
        if (signed == null) return ""
        return listOf(
            "Policy" to "CloudFront-Policy",
            "Signature" to "CloudFront-Signature",
            "Key-Pair-Id" to "CloudFront-Key-Pair-Id",
        ).mapNotNull { (src, dst) ->
            signed.get(src)?.asString?.takeIf { it.isNotBlank() }?.let { "$dst=$it" }
        }.joinToString("; ")
    }

    private fun appendSignedParams(url: String, signed: JsonObject?): String {
        if (signed == null) return url
        if ("Policy=" in url || "Signature=" in url || "Key-Pair-Id=" in url) return url
        val params = listOf("Policy", "Signature", "Key-Pair-Id")
            .mapNotNull { key ->
                signed.get(key)?.asString?.takeIf { it.isNotBlank() }
                    ?.let { key to it }
            }
        if (params.isEmpty()) return url
        val query = params.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        return if ("?" in url) "$url&$query" else "$url?$query"
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
