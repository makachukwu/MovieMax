package com.vgt.moviemax.tv

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.Presenter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions

/**
 * Wide cinematic featured card with title under the image.
 */
class FeaturedCardPresenter : Presenter() {

    private var defaultCardImage: Drawable? = null

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        defaultCardImage = ContextCompat.getDrawable(parent.context, R.drawable.movie)
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_featured_card, parent, false)
        view.setOnFocusChangeListener { v, hasFocus ->
            v.findViewById<ImageView>(R.id.featured_image)?.transitionName =
                if (hasFocus) DetailsActivity.SHARED_ELEMENT_NAME else null
            applyFocusVisuals(v, hasFocus)
        }
        return ViewHolder(view)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
        val movie = item as Movie
        val root = viewHolder.view
        val imageView = root.findViewById<ImageView>(R.id.featured_image)
        val titleView = root.findViewById<TextView>(R.id.featured_title)
        val metaView = root.findViewById<TextView>(R.id.featured_meta)

        imageView.transitionName = if (root.hasFocus()) {
            DetailsActivity.SHARED_ELEMENT_NAME
        } else {
            null
        }

        titleView.text = movie.displayTitle()
        val meta = buildMeta(movie)
        if (meta.isBlank()) {
            metaView.visibility = android.view.View.GONE
            metaView.text = ""
        } else {
            metaView.visibility = android.view.View.VISIBLE
            metaView.text = meta
        }

        val imageUrl = movie.cardImageUrl?.takeIf { it.isNotBlank() }
            ?: movie.backgroundImageUrl?.takeIf { it.isNotBlank() }
        val res = root.resources
        val w = res.getDimensionPixelSize(R.dimen.featured_card_width)
        val h = res.getDimensionPixelSize(R.dimen.featured_card_height)

        if (imageUrl != null) {
            Glide.with(root.context)
                .load(imageUrl)
                .centerCrop()
                .override(w, h)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .transition(DrawableTransitionOptions.withCrossFade(180))
                .placeholder(defaultCardImage)
                .error(defaultCardImage)
                .into(imageView)
        } else {
            imageView.setImageDrawable(defaultCardImage)
        }
        applyFocusVisuals(root, root.hasFocus(), animate = false)
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val imageView = viewHolder.view.findViewById<ImageView>(R.id.featured_image)
        viewHolder.view.animate().cancel()
        viewHolder.view.alpha = 1f
        viewHolder.view.scaleX = 1f
        viewHolder.view.scaleY = 1f
        imageView.transitionName = null
        Glide.with(viewHolder.view.context.applicationContext).clear(imageView)
        imageView.setImageDrawable(null)
    }

    private fun applyFocusVisuals(view: android.view.View, focused: Boolean, animate: Boolean = true) {
        val titleView = view.findViewById<TextView>(R.id.featured_title)
        val metaView = view.findViewById<TextView>(R.id.featured_meta)
        val titleColor = ContextCompat.getColor(
            view.context,
            if (focused) R.color.text_primary else R.color.text_secondary,
        )
        titleView.setTextColor(titleColor)
        metaView.alpha = if (focused) 1f else 0.75f
        view.alpha = if (focused) 1f else UNFOCUSED_ALPHA
    }

    private fun buildMeta(movie: Movie): String {
        return listOfNotNull(
            movie.releaseDate?.take(4)?.takeIf { it.all(Char::isDigit) },
            movie.rating?.takeIf { it > 0 }?.let { "IMDb ${String.format("%.1f", it)}" },
            movie.durationSeconds?.takeIf { it > 0 }?.let { seconds ->
                val hours = seconds / 3600
                val minutes = (seconds % 3600) / 60
                if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
            },
            movie.studio?.takeIf { it.isNotBlank() },
        ).joinToString(" • ")
    }

    companion object {
        private const val UNFOCUSED_ALPHA = 0.78f
    }
}
