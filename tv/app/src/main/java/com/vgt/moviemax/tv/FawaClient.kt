package com.vgt.moviemax.tv

import android.net.Uri

/**
 * ScoreSwiss FAWA streams need fawanews.sc Referer/Origin.
 * Android TV ExoPlayer can send those headers, so playback uses the direct URL.
 */
object FawaClient {
    private const val DEFAULT_REFERER = "http://www.fawanews.sc/"
    private const val DEFAULT_ORIGIN = "http://www.fawanews.sc/"
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val FAWA_IP_HOST = Regex("""193\.47\.62\.\d+""")

    data class ResolvedPlayback(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val fallbackUrl: String? = null,
    )

    fun isFawaMatch(match: LiveMatchResponse): Boolean {
        val title = match.title.orEmpty()
        val referrer = match.referrer.orEmpty()
        val url = match.streamUrl.orEmpty()
        return title.contains("(FAWA)", ignoreCase = true) ||
            referrer.contains("fawanews", ignoreCase = true) ||
            isFawaHost(url)
    }

    fun isFawaMovie(movie: Movie): Boolean {
        val title = movie.title.orEmpty()
        val referer = headerValue(movie.streamHeaders, "Referer")
        val url = movie.videoUrl.orEmpty()
        return title.contains("(FAWA)", ignoreCase = true) ||
            referer.contains("fawanews", ignoreCase = true) ||
            isFawaHost(url)
    }

    fun isProxiedUrl(url: String): Boolean {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val path = parsed.path.orEmpty()
        return path == "/stream" || path.endsWith("/stream")
    }

    fun resolvePlayback(match: LiveMatchResponse): ResolvedPlayback {
        return resolve(
            directUrl = match.streamUrl.orEmpty(),
            referrer = match.referrer.orEmpty(),
            origin = match.origin.orEmpty(),
            userAgent = match.userAgent.orEmpty(),
        )
    }

    fun resolvePlayback(movie: Movie): ResolvedPlayback? {
        val direct = movie.videoUrl?.trim().orEmpty()
        if (direct.isBlank()) return null
        val headers = movie.streamHeaders.orEmpty()
        return resolve(
            directUrl = direct,
            referrer = headerValue(headers, "Referer"),
            origin = headerValue(headers, "Origin"),
            userAgent = headerValue(headers, "User-Agent"),
        )
    }

    private fun resolve(
        directUrl: String,
        referrer: String,
        origin: String,
        userAgent: String,
    ): ResolvedPlayback {
        val unwrapped = unwrapProxy(directUrl)
        val playbackHeaders = playbackHeaders(referrer, origin, userAgent)
        return ResolvedPlayback(
            url = unwrapped,
            headers = playbackHeaders,
            fallbackUrl = null,
        )
    }

    private fun playbackHeaders(
        referrer: String,
        origin: String,
        userAgent: String,
    ): Map<String, String> {
        val resolvedReferer = referrer.trim().ifBlank { DEFAULT_REFERER }
        val resolvedOrigin = origin.trim().ifBlank { DEFAULT_ORIGIN }
        val resolvedUa = userAgent.trim().ifBlank { DEFAULT_USER_AGENT }
        return mapOf(
            "Referer" to resolvedReferer,
            "Origin" to resolvedOrigin,
            "User-Agent" to resolvedUa,
            "Accept" to "*/*",
        )
    }

    private fun isFawaHost(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("fawanews") ||
            lower.contains("rtmpcdn.com") ||
            FAWA_IP_HOST.containsMatchIn(lower)
    }

    private fun unwrapProxy(url: String): String {
        val raw = url.trim()
        if (raw.isBlank() || !isProxiedUrl(raw)) return raw
        return Uri.parse(raw).getQueryParameter("url")?.trim().orEmpty().ifBlank { raw }
    }

    private fun headerValue(headers: Map<String, String>?, name: String): String {
        return headers?.entries
            ?.firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value
            .orEmpty()
    }
}
