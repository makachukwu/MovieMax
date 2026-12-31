package com.vgt.moviemax.tv

data class FilterPageResult(
    val items: List<Movie>,
    val hasMore: Boolean,
)
