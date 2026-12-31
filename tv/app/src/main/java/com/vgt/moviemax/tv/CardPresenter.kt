package com.vgt.moviemax.tv

import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.R as LeanbackR
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.Presenter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions

/**
 * Standard Leanback card. ImageCardView is the root view for correct TV focus/click.
 * LIVE label appears in the subtitle area only for actual live streams.
 */
class CardPresenter(
    private val forCategoryGrid: Boolean = false,
    private val gridColumnCount: Int? = null,
    private val useLandscapeAspect: Boolean = false,
    private val showCardInfo: Boolean = true,
    private val alwaysShowCardInfo: Boolean = false,
) : Presenter() {

    private var defaultCardImage: Drawable? = null

    override fun onCreateViewHolder(parent: ViewGroup): Presenter.ViewHolder {
        defaultCardImage = ContextCompat.getDrawable(parent.context, R.drawable.movie)

        val cardView = ImageCardView(parent.context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            infoVisibility = ImageCardView.CARD_REGION_VISIBLE_ACTIVATED
            setBackgroundColor(Color.TRANSPARENT)
            setInfoAreaBackgroundColor(Color.TRANSPARENT)
            setOnFocusChangeListener { view, hasFocus ->
                findImageCardView(view)?.let { applyFocusVisuals(it, hasFocus) }
            }
        }

        return Presenter.ViewHolder(cardView)
    }

    override fun onBindViewHolder(viewHolder: Presenter.ViewHolder, item: Any?) {
        val movie = item as Movie
        val cardView = findImageCardView(viewHolder.view) ?: return
        val useWideLiveCard = !forCategoryGrid && (movie.isLiveStream || movie.isLiveSearchAction)
        val res = cardView.context.resources
        val cardWDp: Int
        val cardHDp: Int
        val cardWPx: Int
        val cardHPx: Int
        if (useWideLiveCard) {
            cardWDp = LIVE_CARD_WIDTH
            cardHDp = LIVE_CARD_HEIGHT
            cardWPx = (LIVE_CARD_WIDTH * res.displayMetrics.density).toInt()
            cardHPx = (LIVE_CARD_HEIGHT * res.displayMetrics.density).toInt()
        } else if (forCategoryGrid) {
            val cols = gridColumnCount ?: res.getInteger(R.integer.category_grid_columns)
            val density = res.displayMetrics.density
            val spacingPx = res.getDimensionPixelSize(R.dimen.category_card_spacing)
            val parentWidthPx = (viewHolder.view.parent as? View)?.width?.takeIf { it > 0 }
                ?: run {
                    val sidePadding = res.getDimension(R.dimen.row_horizontal_padding)
                    res.displayMetrics.widthPixels - sidePadding.toInt() * 2
                }
            val gaps = (cols - 1).coerceAtLeast(0)
            cardWPx = ((parentWidthPx - spacingPx * gaps) / cols).coerceAtLeast(1)
            cardHPx = if (useLandscapeAspect) cardWPx * 9 / 16 else cardWPx * 3 / 2
            cardWDp = (cardWPx / density + 0.5f).toInt()
            cardHDp = (cardHPx / density + 0.5f).toInt()
        } else {
            cardWDp = res.getDimension(R.dimen.card_width).toDp(res)
            cardHDp = res.getDimension(R.dimen.card_height).toDp(res)
            cardWPx = res.getDimensionPixelSize(R.dimen.card_width)
            cardHPx = res.getDimensionPixelSize(R.dimen.card_height)
        }

        cardView.titleText = if (showCardInfo) movie.displayTitle() else null
        if (showCardInfo) {
            cardView.infoVisibility = if (alwaysShowCardInfo) {
                ImageCardView.CARD_REGION_VISIBLE_ALWAYS
            } else {
                ImageCardView.CARD_REGION_VISIBLE_ACTIVATED
            }
            cardView.findViewById<ViewGroup>(LeanbackR.id.info_field)?.visibility = View.VISIBLE
        } else {
            cardView.findViewById<ViewGroup>(LeanbackR.id.info_field)?.visibility = View.GONE
        }
        cardView.contentText = when {
            movie.isAuthAction -> movie.description
            movie.isLiveSearchAction -> movie.description
            movie.isLiveStream -> {
                val studio = movie.studio?.takeIf { it.isNotBlank() }
                val liveLabel = spacedBadge("LIVE")
                if (studio != null) "$liveLabel  ·  $studio" else liveLabel
            }
            movie.watchProgressSeconds > 0 -> formatProgress(movie)
            else -> null
        }

        cardView.setMainImageDimensions(cardWDp, cardHDp)
        val currentParams = cardView.layoutParams
        if (currentParams?.width != cardWPx) {
            cardView.layoutParams = (currentParams ?: ViewGroup.LayoutParams(
                cardWPx,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )).apply {
                width = cardWPx
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
        }
        cardView.badgeImage = null

        if (movie.cardImageUrl != null) {
            Glide.with(viewHolder.view.context)
                .load(movie.cardImageUrl)
                .centerCrop()
                .override(cardWPx, cardHPx)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .transition(DrawableTransitionOptions.withCrossFade(180))
                .placeholder(defaultCardImage)
                .error(defaultCardImage)
                .into(cardView.mainImageView!!)
        } else {
            cardView.mainImage = defaultCardImage
        }

        styleCardText(cardView)
        bindContinueProgress(cardView, movie)
        applyFocusVisuals(cardView, viewHolder.view.hasFocus() || cardView.hasFocus(), animate = false)
        cardView.post {
            applyFocusVisuals(cardView, cardView.hasFocus(), animate = false)
        }
    }

    private fun findImageCardView(view: View): ImageCardView? {
        if (view is ImageCardView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findImageCardView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun styleCardText(cardView: ImageCardView) {
        val res = cardView.context.resources
        cardView.findViewById<TextView>(LeanbackR.id.title_text)?.apply {
            setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                res.getDimension(
                    if (forCategoryGrid) R.dimen.category_card_title_text_size
                    else R.dimen.card_title_text_size
                )
            )
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        cardView.findViewById<TextView>(LeanbackR.id.content_text)?.apply {
            setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                res.getDimension(
                    if (forCategoryGrid) R.dimen.category_card_content_text_size
                    else R.dimen.card_content_text_size
                )
            )
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        cardView.findViewById<ViewGroup>(LeanbackR.id.info_field)?.apply {
            val side = paddingLeft
            setPadding(side, res.getDimensionPixelSize(R.dimen.card_info_padding_top), side, 0)
        }
    }

    private fun bindContinueProgress(cardView: ImageCardView, movie: Movie) {
        val imageView = cardView.mainImageView ?: return
        val parent = imageView.parent as? ViewGroup ?: return
        val track = parent.findViewById<View>(R.id.card_progress_track)
        val fill = parent.findViewById<View>(R.id.card_progress_fill)
        val showProgress = movie.watchProgressSeconds > 0 &&
            !movie.isLiveStream &&
            !movie.isLiveSearchAction &&
            !movie.isAuthAction

        if (!showProgress) {
            track?.visibility = View.GONE
            fill?.visibility = View.GONE
            return
        }

        val progressHeight = cardView.resources.getDimensionPixelSize(R.dimen.card_progress_height)
        val trackView = track ?: View(cardView.context).apply {
            id = R.id.card_progress_track
            background = ContextCompat.getDrawable(context, R.drawable.card_progress_track)
            parent.addView(
                this,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    progressHeight,
                    Gravity.BOTTOM,
                ),
            )
        }
        val fillView = fill ?: View(cardView.context).apply {
            id = R.id.card_progress_fill
            background = ContextCompat.getDrawable(context, R.drawable.card_progress_fill)
            parent.addView(
                this,
                FrameLayout.LayoutParams(
                    0,
                    progressHeight,
                    Gravity.BOTTOM or Gravity.START,
                ),
            )
        }

        trackView.visibility = View.VISIBLE
        fillView.visibility = View.VISIBLE
        val duration = movie.watchDurationSeconds.takeIf { it > 0 } ?: (movie.watchProgressSeconds * 2)
        val fraction = (movie.watchProgressSeconds.toFloat() / duration.toFloat()).coerceIn(0.04f, 1f)
        fillView.post {
            val width = (trackView.width.takeIf { it > 0 } ?: parent.width) * fraction
            fillView.layoutParams = (fillView.layoutParams as FrameLayout.LayoutParams).apply {
                this.width = width.toInt().coerceAtLeast(progressHeight)
                height = progressHeight
                gravity = Gravity.BOTTOM or Gravity.START
            }
            fillView.requestLayout()
        }
    }

    private fun applyFocusVisuals(cardView: ImageCardView, focused: Boolean, animate: Boolean = true) {
        val ring = if (focused) {
            ContextCompat.getDrawable(cardView.context, R.drawable.card_image_focus_ring)
        } else {
            null
        }
        cardView.mainImageView?.foreground = ring

        val targetScale = if (focused && !forCategoryGrid) FOCUS_SCALE else 1f
        val targetAlpha = if (focused || forCategoryGrid) 1f else UNFOCUSED_ALPHA
        val targetElevation = if (focused) 12f else 0f

        cardView.animate().cancel()
        if (animate) {
            cardView.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .alpha(targetAlpha)
                .setDuration(160L)
                .start()
        } else {
            cardView.scaleX = targetScale
            cardView.scaleY = targetScale
            cardView.alpha = targetAlpha
        }
        cardView.elevation = targetElevation
    }

    override fun onUnbindViewHolder(viewHolder: Presenter.ViewHolder) {
        val cardView = findImageCardView(viewHolder.view) ?: return
        cardView.animate().cancel()
        cardView.scaleX = 1f
        cardView.scaleY = 1f
        cardView.alpha = 1f
        cardView.elevation = 0f
        cardView.mainImageView?.foreground = null
        (cardView.mainImageView?.parent as? ViewGroup)?.let { parent ->
            parent.findViewById<View>(R.id.card_progress_track)?.visibility = View.GONE
            parent.findViewById<View>(R.id.card_progress_fill)?.visibility = View.GONE
        }
        cardView.mainImageView?.let {
            Glide.with(viewHolder.view.context.applicationContext).clear(it)
        }
        cardView.badgeImage = null
        cardView.mainImage = null
    }

    private fun spacedBadge(text: String): String {
        // Approximate letterSpacing for Leanback contentText (CharSequence only).
        return text.toCharArray().joinToString("\u200A")
    }

    private fun formatProgress(movie: Movie): String {
        val minutes = movie.watchProgressSeconds / 60
        val durationMinutes = movie.watchDurationSeconds.takeIf { it > 0 }?.let { it / 60 }
        val episode = if ((movie.subjectType ?: 1) != 1 && movie.currentEpisode > 0) {
            "S${movie.currentSeason} E${movie.currentEpisode}  |  "
        } else {
            ""
        }
        return if (durationMinutes != null && durationMinutes > 0) {
            "$episode${minutes}m / ${durationMinutes}m"
        } else {
            "$episode${minutes}m"
        }
    }

    companion object {
        private const val LIVE_CARD_WIDTH = 260
        private const val LIVE_CARD_HEIGHT = 146
        private const val FOCUS_SCALE = 1.04f
        private const val UNFOCUSED_ALPHA = 0.78f

        private fun Float.toDp(res: android.content.res.Resources): Int {
            return (this / res.displayMetrics.density + 0.5f).toInt()
        }
    }
}
