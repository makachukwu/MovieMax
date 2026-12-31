package com.vgt.moviemax.tv

/** Filter lists matching the Flutter CategoryScreen. */
object CategoryFilterOptions {
    const val ALL = "All"

    val years: List<String> = listOf(ALL) + (2026 downTo 1995).map { it.toString() }

    val genres: List<String> = listOf(
        ALL, "Action", "Adventure", "Animation", "Biography", "Comedy", "Crime",
        "Documentary", "Drama", "Family", "Fantasy", "Film-Noir", "Game-Show",
        "History", "Horror", "Music", "Musical", "Mystery", "News", "Reality-TV",
        "Romance", "Sci-Fi", "Short", "Sport", "Talk-Show", "Thriller", "War",
        "Western", "Other",
    )

    val countries: List<String> = listOf(
        ALL, "United States", "United Kingdom", "Korea", "Japan", "Bangladesh",
        "China", "Egypt", "France", "Germany", "India", "Indonesia", "Iraq", "Italy",
        "Ivory Coast", "Kenya", "Lebanon", "Mexico", "Morocco", "Nigeria", "Pakistan",
        "Philippines", "Russia", "Saudi Arabia", "South Africa", "Spain", "Syria",
        "Thailand", "Malaysia", "Turkey", "Other",
    )

    fun normalize(value: String?): String? {
        if (value.isNullOrBlank() || value == ALL) return null
        return value
    }
}
