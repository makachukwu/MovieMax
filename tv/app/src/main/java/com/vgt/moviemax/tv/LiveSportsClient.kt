package com.vgt.moviemax.tv

import android.content.Context
import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Aggregates live sports from device-side providers (same order as backend). */
object LiveSportsClient {
    private const val TAG = "LiveSportsClient"

    suspend fun fetchMatches(context: Context): List<LiveMatchResponse> = coroutineScope {
        val bbnaijaDeferred = async { TheMemeTvClient.fetchBbnaijaMatches() }
        val sportyDeferred = async { SportyTvClient.fetchMatches(context) }
        val scoreswissDeferred = async { ScoreSwissClient.fetchMatches() }

        val bbnaija = bbnaijaDeferred.await()
        val sporty = sportyDeferred.await()
        val scoreswiss = scoreswissDeferred.await()
        val merged = bbnaija + sporty + scoreswiss
        Log.i(
            TAG,
            "device live total=${merged.size} bbnaija=${bbnaija.size} sporty=${sporty.size} scoreswiss=${scoreswiss.size}",
        )
        merged
    }
}
