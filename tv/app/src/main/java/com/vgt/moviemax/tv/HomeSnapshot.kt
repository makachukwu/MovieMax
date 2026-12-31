package com.vgt.moviemax.tv

/** Cached home shell: TMDB rows + live + user shelves. */
data class HomeSnapshot(
    val homeResponse: HomeResponse?,
    val liveMatches: List<Movie>,
    val continueWatching: List<Movie>,
    val watchHistory: List<Movie>,
    val savedAtMs: Long,
) {
    val hasContent: Boolean
        get() = homeResponse?.operatingList?.isNotEmpty() == true ||
            liveMatches.isNotEmpty() ||
            continueWatching.isNotEmpty() ||
            watchHistory.isNotEmpty()

    fun contentFingerprint(): String = buildString {
        homeResponse?.operatingList?.forEach { row ->
            append(row.title.orEmpty()).append(':')
            append(row.subjects?.size ?: 0).append('|')
        }
        append("#live:")
        liveMatches.forEach { append(it.subjectId ?: it.id).append(',') }
        append("#cw:")
        continueWatching.forEach { append(it.subjectId ?: it.id).append(',') }
        append("#wh:")
        watchHistory.forEach { append(it.subjectId ?: it.id).append(',') }
    }
}
