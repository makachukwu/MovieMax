package com.vgt.moviemax.tv

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Device-local My List, watch history, profile name, and anonymous device id.
 *
 * Everything is stored in SharedPreferences on the TV. No account, sync,
 * telemetry, or MovieMax backend is involved.
 */
object LocalContentStore {
    private const val TAG = "LocalContentStore"
    private const val PREFS = "moviemax_local_store"
    private const val KEY_MY_LIST = "my_list"
    private const val KEY_WATCH_HISTORY = "watch_history"
    private const val KEY_PROFILE_NAME = "profile_name"
    private const val KEY_DEVICE_ID = "device_id"
    private const val DEFAULT_PROFILE_NAME = "MovieMax Viewer"
    private const val MAX_ITEMS = 200
    private val lock = Any()

    fun deviceId(context: Context): String = synchronized(lock) {
        val prefs = prefs(context)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return@synchronized existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        generated
    }

    fun profileName(context: Context): String = synchronized(lock) {
        prefs(context).getString(KEY_PROFILE_NAME, null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_PROFILE_NAME
    }

    fun setProfileName(context: Context, name: String): Boolean = synchronized(lock) {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return@synchronized false
        prefs(context).edit().putString(KEY_PROFILE_NAME, clean).apply()
        true
    }

    suspend fun fetchMyList(context: Context): List<Movie> = withContext(Dispatchers.IO) {
        readMovies(context, KEY_MY_LIST)
    }

    suspend fun fetchWatchHistory(context: Context): List<Movie> = withContext(Dispatchers.IO) {
        val seen = mutableSetOf<String>()
        readMovies(context, KEY_WATCH_HISTORY).filter { movie ->
            val key = movie.mediaKey() ?: return@filter false
            seen.add(key)
        }
    }

    suspend fun fetchContinueWatching(context: Context): List<Movie> {
        return fetchWatchHistory(context).filter { it.isResumable }
    }

    suspend fun fetchLatestHistory(context: Context, movie: Movie): Movie? = withContext(Dispatchers.IO) {
        val mediaId = movie.mediaKey() ?: return@withContext null
        readMovies(context, KEY_WATCH_HISTORY).firstOrNull { it.mediaKey() == mediaId }
    }

    suspend fun isInMyList(context: Context, movie: Movie): Boolean = withContext(Dispatchers.IO) {
        val mediaId = movie.mediaKey() ?: return@withContext false
        readMovies(context, KEY_MY_LIST).any { it.mediaKey() == mediaId }
    }

    suspend fun addToMyList(context: Context, movie: Movie): Boolean = withContext(Dispatchers.IO) {
        val mediaId = movie.mediaKey() ?: return@withContext false
        synchronized(lock) {
            val next = readMoviesLocked(context, KEY_MY_LIST)
                .filterNot { it.mediaKey() == mediaId }
                .toMutableList()
            next.add(0, movie.forStorage())
            writeMoviesLocked(context, KEY_MY_LIST, next.take(MAX_ITEMS))
        }
        true
    }

    suspend fun removeFromMyList(context: Context, movie: Movie): Boolean = withContext(Dispatchers.IO) {
        val mediaId = movie.mediaKey() ?: return@withContext false
        synchronized(lock) {
            val next = readMoviesLocked(context, KEY_MY_LIST)
                .filterNot { it.mediaKey() == mediaId }
            writeMoviesLocked(context, KEY_MY_LIST, next)
        }
        true
    }

    suspend fun upsertWatchHistory(
        context: Context,
        movie: Movie,
        progressSeconds: Int,
        durationSeconds: Int,
    ): Boolean = withContext(Dispatchers.IO) {
        if (movie.isLiveStream || movie.isAuthAction) return@withContext false
        val mediaId = movie.mediaKey() ?: return@withContext false
        val entry = movie.copy(
            watchProgressSeconds = progressSeconds.coerceAtLeast(0),
            watchDurationSeconds = durationSeconds.coerceAtLeast(0),
            lastWatchedAt = isoNow(),
        ).forStorage()

        synchronized(lock) {
            val next = readMoviesLocked(context, KEY_WATCH_HISTORY)
                .filterNot { it.mediaKey() == mediaId }
                .toMutableList()
            next.add(0, entry)
            writeMoviesLocked(context, KEY_WATCH_HISTORY, next.take(MAX_ITEMS))
        }
        true
    }

    private fun readMovies(context: Context, key: String): List<Movie> {
        return synchronized(lock) { readMoviesLocked(context, key) }
    }

    private fun readMoviesLocked(context: Context, key: String): List<Movie> {
        val raw = prefs(context).getString(key, null) ?: return emptyList()
        return try {
            ApiJson.gson.fromJson(raw, Array<Movie>::class.java)?.toList().orEmpty()
        } catch (error: Exception) {
            Log.w(TAG, "Failed to read $key", error)
            emptyList()
        }
    }

    private fun writeMoviesLocked(context: Context, key: String, movies: List<Movie>) {
        val encoded = ApiJson.gson.toJson(movies.toTypedArray())
        prefs(context).edit().putString(key, encoded).apply()
    }

    private fun Movie.mediaKey(): String? {
        return subjectId?.takeIf { it.isNotBlank() } ?: id.takeIf { it > 0 }?.toString()
    }

    /** Persist metadata only — never streams, headers, captions, or episode trees. */
    private fun Movie.forStorage(): Movie = copy(
        videoUrl = null,
        streamHeaders = null,
        videoSources = arrayListOf(),
        captions = arrayListOf(),
        audioTracks = arrayListOf(),
        seasons = arrayListOf(),
        isSubscriptionRequired = false,
        isSignInRequired = false,
        isAuthAction = false,
        isLiveStream = false,
    )

    private fun isoNow(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        formatter.timeZone = TimeZone.getTimeZone("UTC")
        return formatter.format(Date())
    }

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}
