package com.vgt.moviemax.tv

import android.net.Uri

/** Helpers for trailer URLs (YouTube embed vs direct progressive/HLS). */
object TrailerUrls {

    fun isYouTube(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        // Bare 11-char YouTube ids from TMDB.
        if (trimmed.matches(Regex("^[A-Za-z0-9_-]{11}$"))) return true
        val host = Uri.parse(trimmed).host?.lowercase().orEmpty()
        return host.contains("youtube.com") ||
            host.contains("youtu.be") ||
            host.contains("youtube-nocookie.com")
    }

    fun youtubeVideoId(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.matches(Regex("^[A-Za-z0-9_-]{11}$"))) return trimmed
        val uri = Uri.parse(trimmed)
        val host = uri.host?.lowercase().orEmpty()
        when {
            host.contains("youtu.be") -> {
                val id = uri.lastPathSegment?.substringBefore('?')?.trim().orEmpty()
                return id.takeIf { it.isNotEmpty() }
            }
            host.contains("youtube.com") || host.contains("youtube-nocookie.com") -> {
                uri.getQueryParameter("v")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
                val path = uri.path.orEmpty()
                val markers = listOf("/embed/", "/shorts/", "/live/", "/v/")
                for (marker in markers) {
                    val index = path.indexOf(marker)
                    if (index >= 0) {
                        val id = path.substring(index + marker.length)
                            .substringBefore('/')
                            .substringBefore('?')
                        if (id.isNotBlank()) return id
                    }
                }
            }
        }
        return null
    }

    /**
     * TV WebView-safe embed URL.
     * Do not set enablejsapi/origin — mismatched origin causes YouTube's
     * "Video player configuration error" in Android TV WebViews.
     */
    fun youtubeEmbedUrl(urlOrKey: String): String {
        val key = youtubeVideoId(urlOrKey) ?: urlOrKey.trim()
        return "https://www.youtube-nocookie.com/embed/$key" +
            "?autoplay=1&playsinline=1&rel=0&modestbranding=1&controls=1&fs=1"
    }

    fun youtubeWatchUrl(urlOrKey: String): String {
        val key = youtubeVideoId(urlOrKey) ?: urlOrKey.trim()
        return "https://www.youtube.com/watch?v=$key"
    }

    fun pickTmdbTrailerUrl(videosJson: com.google.gson.JsonObject?): String? {
        val results = videosJson?.getAsJsonArray("results") ?: return null
        data class Ranked(val score: Int, val key: String)
        val ranked = buildList {
            results.forEach { element ->
                val item = element as? com.google.gson.JsonObject ?: return@forEach
                val site = item.get("site")?.asString?.lowercase().orEmpty()
                if (site != "youtube") return@forEach
                val key = item.get("key")?.asString?.trim().orEmpty()
                if (key.isEmpty()) return@forEach
                val kind = item.get("type")?.asString?.lowercase().orEmpty()
                val official = if (item.get("official")?.asBoolean == true) 10 else 0
                val typeScore = when (kind) {
                    "trailer" -> 2
                    "teaser" -> 1
                    else -> 0
                }
                add(Ranked(official + typeScore, key))
            }
        }
        val best = ranked.maxByOrNull { it.score }?.key ?: return null
        return youtubeWatchUrl(best)
    }
}
