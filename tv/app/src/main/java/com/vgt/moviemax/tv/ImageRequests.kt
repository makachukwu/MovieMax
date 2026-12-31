package com.vgt.moviemax.tv

import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import androidx.fragment.app.Fragment
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target

/**
 * Image request helpers. Some CDNs (notably cdn.hdmovo.com posters) gate by User-Agent
 * and return 404 to Android's default HttpURLConnection client.
 */
object ImageRequests {
    private const val USER_AGENT = "MovieMaxTV"
    private val TMDB_SIZE = Regex("""(https?://image\.tmdb\.org/t/p/)(original|w\d+)(/)""", RegexOption.IGNORE_CASE)

    fun glideModel(url: String?): Any? {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return GlideUrl(
            trimmed,
            LazyHeaders.Builder()
                .addHeader("User-Agent", USER_AGENT)
                .build()
        )
    }

    /**
     * TMDB title logos at /original/ are often 4–5k wide PNGs. Mi TV / Android TV
     * GPUs typically cap textures at 2048 or 4096, so Glide fails and the text
     * title stays on screen. Downscale and skip SVG (ImageView cannot decode it).
     */
    fun displayLogoUrl(logoUrl: String?): String? {
        val trimmed = logoUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.endsWith(".svg", ignoreCase = true)) return null
        return TMDB_SIZE.replace(trimmed) { match ->
            val size = match.groupValues[2]
            val width = size.drop(1).toIntOrNull()
            val tooLarge = size.equals("original", ignoreCase = true) || (width != null && width > 500)
            match.groupValues[1] + (if (tooLarge) "w500" else size) + match.groupValues[3]
        }
    }

    fun preferImageUrl(vararg urls: String?): String? {
        val cleaned = urls.mapNotNull { it?.trim()?.takeIf { it.isNotBlank() } }.distinct()
        if (cleaned.isEmpty()) return null
        // Prefer browse/CDN hosts that already render on cards over poster CDN paths.
        return cleaned.firstOrNull { !it.contains("cdn.hdmovo.com/media/posters", ignoreCase = true) }
            ?: cleaned.firstOrNull()
    }

    fun backdropCandidates(movie: Movie): List<String> {
        return listOfNotNull(
            preferImageUrl(movie.backgroundImageUrl, movie.cardImageUrl),
            movie.cardImageUrl?.trim()?.takeIf { it.isNotEmpty() },
            movie.backgroundImageUrl?.trim()?.takeIf { it.isNotEmpty() },
        ).distinct()
    }

    fun bindTitleLogo(
        fragment: Fragment,
        logoUrl: String?,
        logoView: ImageView?,
        titleView: View?,
        onResolved: (() -> Unit)? = null,
    ) {
        if (logoView == null) {
            titleView?.visibility = View.VISIBLE
            onResolved?.invoke()
            return
        }
        val model = glideModel(displayLogoUrl(logoUrl))
        if (model == null) {
            logoView.visibility = View.GONE
            titleView?.visibility = View.VISIBLE
            onResolved?.invoke()
            return
        }
        val density = logoView.resources.displayMetrics.density
        val heightPx = logoView.layoutParams.height.takeIf { it > 0 }
            ?: (72 * density).toInt()
        val widthPx = logoView.maxWidth.takeIf { it > 0 }
            ?: (280 * density).toInt()
        // Avoid text→logo flash: hide the title before Glide finishes.
        titleView?.visibility = View.GONE
        logoView.visibility = View.INVISIBLE
        Glide.with(fragment).clear(logoView)
        Glide.with(fragment)
            .load(model)
            .override(widthPx, heightPx)
            .fitCenter()
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .listener(object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    targetView: Target<Drawable>,
                    isFirstResource: Boolean,
                ): Boolean {
                    logoView.visibility = View.GONE
                    titleView?.visibility = View.VISIBLE
                    onResolved?.invoke()
                    return true
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    targetView: Target<Drawable>,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean {
                    logoView.visibility = View.VISIBLE
                    titleView?.visibility = View.GONE
                    onResolved?.invoke()
                    return false
                }
            })
            .into(logoView)
    }
}
