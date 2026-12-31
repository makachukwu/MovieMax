package com.vgt.moviemax.tv

import android.app.SearchManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lets Android TV / Google list MovieMax under Searchable apps and return
 * title suggestions for global / Assistant search.
 */
class MovieMaxSearchSuggestionProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        if (URI_MATCHER.match(uri) != SEARCH_SUGGEST) return null
        val rawQuery = selectionArgs?.firstOrNull()
            ?: uri.lastPathSegment?.takeUnless { it == SearchManager.SUGGEST_URI_PATH_QUERY }
            ?: uri.getQueryParameter("q")
            ?: ""
        val query = VoiceQueryNormalizer.normalize(rawQuery).ifBlank { rawQuery.trim() }
        if (query.length < 1) return emptyCursor()
        val limit = uri.getQueryParameter("limit")?.toIntOrNull()?.coerceIn(1, 12) ?: 8
        val movies = runBlocking {
            withTimeoutOrNull(4_000) {
                HomeContentManager.searchMovies(query, perPage = limit)
            }.orEmpty()
        }
        val cursor = MatrixCursor(COLUMNS)
        movies.forEachIndexed { index, movie ->
            val title = movie.title?.trim().orEmpty()
            if (title.isEmpty()) return@forEachIndexed
            val year = movie.releaseDate?.take(4)?.takeIf { it.all(Char::isDigit) }
            val durationMs = movie.durationSeconds?.takeIf { it > 0 }?.times(1000L)
            cursor.addRow(
                arrayOf(
                    movie.tmdbId?.toLong() ?: movie.id.takeIf { it != 0L } ?: index.toLong(),
                    title,
                    movie.studio ?: year ?: "MovieMax",
                    movie.cardImageUrl,
                    year,
                    durationMs,
                    "video/mp4",
                    IntentActionView,
                    detailsUri(movie).toString(),
                    if (movie.isLiveStream) 1 else 0,
                ),
            )
        }
        return cursor
    }

    override fun getType(uri: Uri): String? {
        return when (URI_MATCHER.match(uri)) {
            SEARCH_SUGGEST -> SearchManager.SUGGEST_MIME_TYPE
            else -> null
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val AUTHORITY = "com.vgt.moviemax.tv.search"
        private const val SEARCH_SUGGEST = 1
        private const val IntentActionView = "android.intent.action.VIEW"

        private val URI_MATCHER = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, SearchManager.SUGGEST_URI_PATH_QUERY, SEARCH_SUGGEST)
            addURI(AUTHORITY, "${SearchManager.SUGGEST_URI_PATH_QUERY}/*", SEARCH_SUGGEST)
        }

        private val COLUMNS = arrayOf(
            "_id",
            SearchManager.SUGGEST_COLUMN_TEXT_1,
            SearchManager.SUGGEST_COLUMN_TEXT_2,
            SearchManager.SUGGEST_COLUMN_RESULT_CARD_IMAGE,
            SearchManager.SUGGEST_COLUMN_PRODUCTION_YEAR,
            SearchManager.SUGGEST_COLUMN_DURATION,
            SearchManager.SUGGEST_COLUMN_CONTENT_TYPE,
            SearchManager.SUGGEST_COLUMN_INTENT_ACTION,
            SearchManager.SUGGEST_COLUMN_INTENT_DATA,
            SearchManager.SUGGEST_COLUMN_IS_LIVE,
        )

        fun detailsUri(movie: Movie): Uri {
            return Uri.Builder()
                .scheme("moviemax")
                .authority("details")
                .appendQueryParameter("title", movie.title.orEmpty())
                .appendQueryParameter("description", movie.description.orEmpty())
                .appendQueryParameter("cardImageUrl", movie.cardImageUrl.orEmpty())
                .appendQueryParameter("backgroundImageUrl", movie.backgroundImageUrl.orEmpty())
                .appendQueryParameter("studio", movie.studio.orEmpty())
                .appendQueryParameter("detailPath", movie.detailPath.orEmpty())
                .appendQueryParameter("releaseDate", movie.releaseDate.orEmpty())
                .appendQueryParameter("subjectId", movie.subjectId.orEmpty())
                .appendQueryParameter("subjectType", (movie.subjectType ?: 1).toString())
                .apply {
                    movie.tmdbId?.let { appendQueryParameter("tmdbId", it.toString()) }
                    movie.durationSeconds?.let { appendQueryParameter("durationSeconds", it.toString()) }
                    movie.rating?.let { appendQueryParameter("rating", it.toString()) }
                }
                .build()
        }

        private fun emptyCursor(): Cursor = MatrixCursor(COLUMNS)
    }
}
