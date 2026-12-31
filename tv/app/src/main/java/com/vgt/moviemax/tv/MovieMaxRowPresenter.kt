package com.vgt.moviemax.tv

import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.RowPresenter

/**
 * Row presenter with subtle card zoom and tighter horizontal spacing.
 */
class MovieMaxRowPresenter : ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE, false) {

    init {
        shadowEnabled = false
        selectEffectEnabled = false
    }

    override fun isUsingDefaultListSelectEffect(): Boolean = false

    override fun initializeRowViewHolder(holder: RowPresenter.ViewHolder) {
        super.initializeRowViewHolder(holder)
        val rowHolder = holder as? ViewHolder ?: return
        val spacing = rowHolder.view.resources.getDimensionPixelSize(R.dimen.card_row_spacing)
        rowHolder.gridView.apply {
            clipChildren = false
            clipToPadding = false
            horizontalSpacing = spacing
            setPadding(
                resources.getDimensionPixelSize(R.dimen.row_horizontal_padding),
                0,
                resources.getDimensionPixelSize(R.dimen.row_horizontal_padding),
                0
            )
        }
    }
}
