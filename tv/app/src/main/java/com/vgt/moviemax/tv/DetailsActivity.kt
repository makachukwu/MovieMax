package com.vgt.moviemax.tv

import android.os.Bundle
import androidx.fragment.app.FragmentActivity

/**
 * Details activity class that loads [VideoDetailsFragment] class.
 */
class DetailsActivity : FragmentActivity() {

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val detail = supportFragmentManager.findFragmentById(R.id.details_fragment)
        if (detail is VideoDetailsFragment && detail.handleBackPress()) return
        super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureMovieExtraFromLauncherIntent()
        setContentView(R.layout.activity_details)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.details_fragment, VideoDetailsFragment())
                .commitNow()
        }
    }

    private fun ensureMovieExtraFromLauncherIntent() {
        if (intent.getSerializableExtra(MOVIE) is Movie) return

        val data = intent.data ?: return
        if (data.scheme != "moviemax" || data.host != "details") return

        val movie = Movie(
            id = data.getQueryParameter("subjectId")?.toLongOrNull()
                ?: data.getQueryParameter("detailPath")?.hashCode()?.toLong()
                ?: 0L,
            title = data.getQueryParameter("title"),
            description = data.getQueryParameter("description"),
            backgroundImageUrl = data.getQueryParameter("backgroundImageUrl")
                ?: data.getQueryParameter("cardImageUrl"),
            cardImageUrl = data.getQueryParameter("cardImageUrl"),
            studio = data.getQueryParameter("studio"),
            detailPath = data.getQueryParameter("detailPath"),
            releaseDate = data.getQueryParameter("releaseDate"),
            durationSeconds = data.getQueryParameter("durationSeconds")?.toIntOrNull(),
            rating = data.getQueryParameter("rating")?.toDoubleOrNull(),
            countryName = data.getQueryParameter("countryName"),
            subjectId = data.getQueryParameter("subjectId"),
            subjectType = data.getQueryParameter("subjectType")?.toIntOrNull(),
            currentSeason = data.getQueryParameter("currentSeason")?.toIntOrNull() ?: 0,
            currentEpisode = data.getQueryParameter("currentEpisode")?.toIntOrNull() ?: 0,
            watchProgressSeconds = data.getQueryParameter("watchProgressSeconds")?.toIntOrNull() ?: 0,
            watchDurationSeconds = data.getQueryParameter("watchDurationSeconds")?.toIntOrNull() ?: 0,
            tmdbId = data.getQueryParameter("tmdbId")?.toIntOrNull(),
        )
        intent.putExtra(MOVIE, movie)
    }

    companion object {
        const val SHARED_ELEMENT_NAME = "hero"
        const val MOVIE = "Movie"
    }
}
