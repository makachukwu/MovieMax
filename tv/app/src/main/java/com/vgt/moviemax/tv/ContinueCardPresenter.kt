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

/** Compact Continue Watching tile with progress bar (MovieBox-style). */
class ContinueCardPresenter : Presenter() {

    private var defaultCardImage: Drawable? = null

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        defaultCardImage = ContextCompat.getDrawable(parent.context, R.drawable.movie)
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_continue_card, parent, false)
        view.setOnFocusChangeListener { v, hasFocus ->
            v.findViewById<ImageView>(R.id.continue_card_cover)?.transitionName =
                if (hasFocus) DetailsActivity.SHARED_ELEMENT_NAME else null
            applyFocusVisuals(v, hasFocus)
        }
        return ViewHolder(view)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
        val movie = item as Movie
        val cover = viewHolder.view.findViewById<ImageView>(R.id.continue_card_cover)
        val title = viewHolder.view.findViewById<TextView>(R.id.continue_card_title)
        val progressLabel = viewHolder.view.findViewById<TextView>(R.id.continue_card_progress)
        val fill = viewHolder.view.findViewById<View>(R.id.continue_progress_fill)
        val track = viewHolder.view.findViewById<View>(R.id.continue_progress_track)

        title.text = movie.displayTitle()
        progressLabel.text = formatProgress(movie)
        cover.transitionName = if (viewHolder.view.hasFocus()) {
            DetailsActivity.SHARED_ELEMENT_NAME
        } else {
            null
        }

        val res = viewHolder.view.resources
        val w = res.getDimensionPixelSize(R.dimen.continue_card_cover_width)
        val h = res.getDimensionPixelSize(R.dimen.continue_card_height)
        if (!movie.cardImageUrl.isNullOrBlank()) {
            Glide.with(viewHolder.view.context)
                .load(movie.cardImageUrl)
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

        val duration = movie.watchDurationSeconds.takeIf { it > 0 }
            ?: (movie.watchProgressSeconds * 2).coerceAtLeast(1)
        val fraction = if (movie.watchProgressSeconds > 0) {
            (movie.watchProgressSeconds.toFloat() / duration.toFloat()).coerceIn(0.04f, 1f)
        } else {
            0.04f
        }
        track.post {
            val width = ((track.width.takeIf { it > 0 } ?: track.measuredWidth) * fraction)
                .toInt()
                .coerceAtLeast(res.getDimensionPixelSize(R.dimen.card_progress_height))
            fill.layoutParams = fill.layoutParams.apply { this.width = width }
            fill.requestLayout()
        }

        applyFocusVisuals(viewHolder.view, viewHolder.view.hasFocus(), animate = false)
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val cover = viewHolder.view.findViewById<ImageView>(R.id.continue_card_cover)
        viewHolder.view.animate().cancel()
        viewHolder.view.scaleX = 1f
        viewHolder.view.scaleY = 1f
        viewHolder.view.alpha = 1f
        cover.transitionName = null
        Glide.with(viewHolder.view.context.applicationContext).clear(cover)
        cover.setImageDrawable(null)
    }

    private fun applyFocusVisuals(view: View, focused: Boolean, animate: Boolean = true) {
        val targetScale = if (focused) 1.03f else 1f
        val targetAlpha = if (focused) 1f else 0.85f
        view.animate().cancel()
        if (animate) {
            view.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .alpha(targetAlpha)
                .setDuration(140L)
                .start()
        } else {
            view.scaleX = targetScale
            view.scaleY = targetScale
            view.alpha = targetAlpha
        }
    }

    private fun formatProgress(movie: Movie): String {
        val minutes = movie.watchProgressSeconds / 60
        val durationMinutes = movie.watchDurationSeconds.takeIf { it > 0 }?.let { it / 60 }
        val episode = if ((movie.subjectType ?: 1) != 1 && movie.currentEpisode > 0) {
            "S${movie.currentSeason} E${movie.currentEpisode}  ·  "
        } else {
            ""
        }
        return if (durationMinutes != null && durationMinutes > 0) {
            "$episode${minutes}m / ${durationMinutes}m"
        } else if (minutes > 0) {
            "$episode${minutes}m"
        } else {
            episode.trim(' ', '·').ifBlank { "Resume" }
        }
    }
}
