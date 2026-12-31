package com.vgt.moviemax.tv

/**
 * Strips trailing season markers from titles, e.g. "Show Name S1-S3" → "Show Name".
 * Mirrors Flutter [StringUtils.cleanTitle].
 */
object TitleUtils {
    private val SEASON_SUFFIX = Regex(
        """\s+(?:S|Season)\s*(\d+(?:-\d+)?).*$""",
        RegexOption.IGNORE_CASE,
    )

    fun cleanTitle(title: String?): String? {
        if (title.isNullOrBlank()) return title
        return title.replace(SEASON_SUFFIX, "").trim().ifBlank { title.trim() }
    }
}

fun Movie.displayTitle(): String = TitleUtils.cleanTitle(title) ?: title.orEmpty()
