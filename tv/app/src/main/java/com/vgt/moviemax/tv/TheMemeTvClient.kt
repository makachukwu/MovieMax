package com.vgt.moviemax.tv

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** BBNaija live streams from TheMemeTv — direct on device. */
object TheMemeTvClient {
    private const val TAG = "TheMemeTvClient"
    private const val API_URL = "https://thememetv.xyz/admin_panel/public/api/section_detail"
    private const val LIVE_SECTION_ID = 15
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val LEAGUE = "BBNaija"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    fun fetchBbnaijaMatches(): List<LiveMatchResponse> {
        return try {
            val body = buildFormBody(
                "section_id" to LIVE_SECTION_ID.toString(),
                "user_id" to "0",
                "page_no" to "1",
            )
            val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = connection.responseCode
            val responseText = if (code in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            }
            connection.disconnect()
            if (code !in 200..299) {
                Log.w(TAG, "TheMemeTv HTTP $code body=${responseText.take(120)}")
                return emptyList()
            }
            val items = parseSectionItems(responseText)
            val matches = items.mapNotNull { item -> itemToMatch(item) }
            Log.i(TAG, "BBNaija matches=${matches.size}")
            matches
        } catch (error: Exception) {
            Log.w(TAG, "TheMemeTv fetch failed", error)
            emptyList()
        }
    }

    private fun parseSectionItems(responseText: String): List<JsonObject> {
        val root = JsonParser.parseString(responseText).asJsonObject
        val result = root.get("result") ?: return emptyList()
        val array: JsonArray? = when {
            result.isJsonArray -> result.asJsonArray
            result.isJsonObject -> result.asJsonObject.getAsJsonArray("data")
            else -> null
        }
        return array?.mapNotNull { element ->
            element.takeIf { it.isJsonObject }?.asJsonObject
        }.orEmpty()
    }

    private fun itemToMatch(item: JsonObject): LiveMatchResponse? {
        val name = item.get("name")?.asString.orEmpty()
        if (!isBbnaijaItem(name)) return null

        val uploadType = item.get("video_upload_type")?.asString.orEmpty()
        val streamUrl = pickStreamUrl(item)
        val isLive = uploadType == "live_stream_url" || streamUrl.contains(".m3u8", ignoreCase = true)
        if (!isLive || streamUrl.isBlank()) return null

        val itemId = item.get("id")?.asString ?: item.get("id")?.asInt?.toString() ?: return null
        val title = cleanTitle(name)
        val thumbnail = item.get("landscape")?.asString?.takeIf { it.isNotBlank() }
            ?: item.get("thumbnail")?.asString

        return LiveMatchResponse(
            id = "bbnaija-$itemId",
            title = title,
            time = "Live",
            scheduledTime = "Live",
            league = LEAGUE,
            thumbnail = thumbnail,
            streamUrl = streamUrl,
            referrer = "",
            origin = "",
            userAgent = USER_AGENT,
            cookie = null,
        )
    }

    private fun isBbnaijaItem(name: String): Boolean {
        return Regex("big\\s*brother|bbnaija|bb\\s*naija", RegexOption.IGNORE_CASE).containsMatchIn(name)
    }

    private fun cleanTitle(name: String): String {
        val cleaned = name.replace(Regex("^[\\W_🔴🟢🟡]+"), "").trim()
        return cleaned.ifBlank { name.trim().ifBlank { "BBNaija Live" } }
    }

    private fun pickStreamUrl(item: JsonObject): String {
        for (key in listOf("video_1080", "video_720", "video_480", "video_320")) {
            val value = item.get(key)?.asString?.trim().orEmpty()
            if (value.startsWith("http")) return value
        }
        return ""
    }

    private fun buildFormBody(vararg pairs: Pair<String, String>): String {
        return pairs.joinToString("&") { (key, value) ->
            encode(key) + "=" + encode(value)
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
