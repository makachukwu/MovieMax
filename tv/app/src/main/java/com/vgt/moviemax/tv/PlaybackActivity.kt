package com.vgt.moviemax.tv

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity

/** Loads [PlaybackVideoFragment]. */
class PlaybackActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureMovieExtraFromLauncherIntent()
        enterFullscreen()
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, PlaybackVideoFragment())
                .commit()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterFullscreen()
    }

    private fun enterFullscreen() {
        window.addFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    private fun ensureMovieExtraFromLauncherIntent() {
        if (intent.getSerializableExtra(DetailsActivity.MOVIE) is Movie) return

        val data = intent.data ?: return
        if (data.scheme != "moviemax" || data.host != "playback") return

        val headers = hashMapOf<String, String>().apply {
            data.getQueryParameter("referer")?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
            data.getQueryParameter("origin")?.takeIf { it.isNotBlank() }?.let { put("Origin", it) }
            data.getQueryParameter("userAgent")?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
        }
        val title = data.getQueryParameter("title")
        val movie = Movie(
            id = title?.hashCode()?.toLong() ?: data.getQueryParameter("videoUrl")?.hashCode()?.toLong() ?: 0L,
            title = title,
            description = data.getQueryParameter("description"),
            backgroundImageUrl = data.getQueryParameter("backgroundImageUrl")
                ?: data.getQueryParameter("cardImageUrl"),
            cardImageUrl = data.getQueryParameter("cardImageUrl"),
            videoUrl = data.getQueryParameter("videoUrl"),
            studio = data.getQueryParameter("studio"),
            streamHeaders = headers.takeIf { it.isNotEmpty() },
            isLiveStream = data.getQueryParameter("isLiveStream").toBoolean()
        )
        intent.putExtra(DetailsActivity.MOVIE, movie)
    }
}
