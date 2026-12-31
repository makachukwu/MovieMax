package com.vgt.moviemax.tv

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.Presenter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions

/** Dense shelf poster with in-card title that inverts on focus (MovieBox-style). */
class ShelfCardPresenter : Presenter() {

    private var defaultCardImage: Drawable? = null

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        defaultCardImage = ContextCompat.getDrawable(parent.context, R.drawable.movie)
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_shelf_card, parent, false)
        view.setOnFocusChangeListener { v, hasFocus ->
            val title = v.findViewById<TextView>(R.id.shelf_card_title)
            title?.isSelected = hasFocus
            v.findViewById<ImageView>(R.id.shelf_card_cover)?.transitionName =
                if (hasFocus) DetailsActivity.SHARED_ELEMENT_NAME else null
            applyFocusVisuals(v, hasFocus)
        }
        return ViewHolder(view)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
        val movie = item as Movie
        val root = viewHolder.view
        val cover = root.findViewById<ImageView>(R.id.shelf_card_cover)
        val title = root.findViewById<TextView>(R.id.shelf_card_title)
        val liveBadge = root.findViewById<TextView>(R.id.shelf_card_live_badge)

        title.text = when {
            movie.isLiveStream && !movie.studio.isNullOrBlank() ->
                "${movie.displayTitle()} · ${movie.studio}"
            else -> movie.displayTitle()
        }
        title.isSelected = root.hasFocus()
        cover.transitionName = if (root.hasFocus()) {
            DetailsActivity.SHARED_ELEMENT_NAME
        } else {
            null
        }
        liveBadge.visibility = if (movie.isLiveStream) View.VISIBLE else View.GONE

        val res = root.resources
        val w = res.getDimensionPixelSize(R.dimen.card_width)
        val h = res.getDimensionPixelSize(R.dimen.card_height)
        val imageUrl = movie.cardImageUrl?.takeIf { it.isNotBlank() }
            ?: movie.backgroundImageUrl?.takeIf { it.isNotBlank() }
        if (imageUrl != null) {
            Glide.with(root.context)
                .load(imageUrl)
                .centerCrop()
                .override(w, h)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .transition(DrawableTransitionOptions.withCrossFade(180))
                .placeholder(defaultCardImage)
                .error(defaultCardImage)
                .into(cover)
        } else {
            cover.setImageDrawable(defaultCardImage)
        }
        applyFocusVisuals(root, root.hasFocus(), animate = false)
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val cover = viewHolder.view.findViewById<ImageView>(R.id.shelf_card_cover)
        val liveBadge = viewHolder.view.findViewById<TextView>(R.id.shelf_card_live_badge)
        viewHolder.view.animate().cancel()
        viewHolder.view.scaleX = 1f
        viewHolder.view.scaleY = 1f
        viewHolder.view.alpha = 1f
        liveBadge.visibility = View.GONE
        cover.transitionName = null
        Glide.with(viewHolder.view.context.applicationContext).clear(cover)
        cover.setImageDrawable(null)
    }

    private fun applyFocusVisuals(view: View, focused: Boolean, animate: Boolean = true) {
        val targetScale = if (focused) FOCUS_SCALE else 1f
        val targetAlpha = if (focused) 1f else UNFOCUSED_ALPHA
        view.animate().cancel()
        if (animate) {
            view.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .alpha(targetAlpha)
                .setDuration(160L)
                .start()
        } else {
            view.scaleX = targetScale
            view.scaleY = targetScale
            view.alpha = targetAlpha
        }
    }

    companion object {
        private const val FOCUS_SCALE = 1.04f
        private const val UNFOCUSED_ALPHA = 0.78f
    }
}
