package com.vgt.moviemax.tv

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Football / sports live streams.
 *
 * FawaNews is the primary source because it carries the full schedule and every
 * channel; ScoreSwiss only exposes a partial subset. If FawaNews is unavailable,
 * fall back to the ScoreSwiss API.
 */
object ScoreSwissClient {
    private const val TAG = "ScoreSwissClient"
    private const val BASE_URL = "https://api.scoreswiss.com"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    fun fetchMatches(): List<LiveMatchResponse> {
        val fawa = FawaNewsClient.fetchMatches()
        if (fawa.isNotEmpty()) {
            Log.i(TAG, "FawaNews primary matches=${fawa.size}")
            return fawa
        }
        val scoreSwiss = fetchScoreSwissMatches()
        Log.i(TAG, "FawaNews empty — ScoreSwiss fallback matches=${scoreSwiss.size}")
        return scoreSwiss
    }

    private fun fetchScoreSwissMatches(): List<LiveMatchResponse> {
        return try {
            val connection = (URL("$BASE_URL/matches").openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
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
                Log.w(TAG, "ScoreSwiss HTTP $code body=${body.take(120)}")
                return emptyList()
            }
            val matches = ApiJson.gson.fromJson(body, Array<LiveMatchResponse>::class.java)
                ?.filter { !it.streamUrl.isNullOrBlank() }
                .orEmpty()
            Log.i(TAG, "ScoreSwiss matches=${matches.size}")
            matches
        } catch (error: Exception) {
            Log.w(TAG, "ScoreSwiss fetch failed", error)
            emptyList()
        }
    }
}
