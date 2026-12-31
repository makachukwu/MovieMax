package com.vgt.moviemax.tv

import android.content.Context

/**
 * TMDB API key configuration. A key entered on the TV is stored locally and
 * overrides any build-time key. Release builds ship without a shared key.
 */
object TmdbKeyStore {
    private const val PREFS_NAME = "moviemax_settings"
    private const val KEY_TMDB_API = "tmdb_api_key"

    fun current(context: Context = MovieMaxTvApp.instance): String {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TMDB_API, null)
            .orEmpty()
            .trim()
        return saved.ifEmpty { BuildConfig.TMDB_API_KEY.trim() }
    }

    fun hasSavedKey(context: Context = MovieMaxTvApp.instance): Boolean {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TMDB_API, null)
            .orEmpty()
            .trim()
        return saved.isNotEmpty()
    }

    fun savedKey(context: Context = MovieMaxTvApp.instance): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TMDB_API, null)
            .orEmpty()
            .trim()
    }

    fun save(context: Context, rawKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TMDB_API, rawKey.trim())
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_TMDB_API)
            .apply()
    }
}
