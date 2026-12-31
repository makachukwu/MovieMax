package com.vgt.moviemax.tv

import android.content.Context
import android.util.Log
import java.io.File

/** Persists [HomeSnapshot] across app restarts for instant home load. */
object HomeCacheStore {
    private const val TAG = "HomeCacheStore"
    private const val CACHE_FILE = "home_snapshot.json"

    fun load(context: Context): HomeSnapshot? {
        return try {
            val file = cacheFile(context)
            if (!file.exists() || file.length() == 0L) return null
            val snapshot = ApiJson.gson.fromJson(file.readText(), HomeSnapshot::class.java)
            if (snapshot?.hasContent != true) return null
            HomeContentManager.seedMemoryCache(snapshot)
            Log.d(TAG, "disk hit age=${(System.currentTimeMillis() - snapshot.savedAtMs) / 1000}s")
            snapshot
        } catch (error: Exception) {
            Log.w(TAG, "disk load failed", error)
            null
        }
    }

    fun save(context: Context, snapshot: HomeSnapshot) {
        if (!snapshot.hasContent) return
        try {
            val file = cacheFile(context)
            file.writeText(ApiJson.gson.toJson(snapshot))
            HomeContentManager.seedMemoryCache(snapshot)
            Log.d(TAG, "disk saved rows=${snapshot.homeResponse?.operatingList?.size ?: 0}")
        } catch (error: Exception) {
            Log.w(TAG, "disk save failed", error)
        }
    }

    fun clear(context: Context) {
        try {
            val file = cacheFile(context)
            if (file.exists()) file.delete()
        } catch (error: Exception) {
            Log.w(TAG, "disk clear failed", error)
        }
    }

    private fun cacheFile(context: Context): File =
        File(context.cacheDir, CACHE_FILE)
}
