package com.vgt.moviemax.tv

import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.RowHeaderPresenter
import androidx.leanback.widget.RowPresenter

/** Continue Watching row with brand-colored header and soft card zoom. */
class ContinueWatchingRowPresenter : ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE, false) {

    init {
        shadowEnabled = false
        selectEffectEnabled = false
        headerPresenter = RowHeaderPresenter(R.layout.view_continue_row_header)
    }

    override fun isUsingDefaultListSelectEffect(): Boolean = false

    override fun initializeRowViewHolder(holder: RowPresenter.ViewHolder) {
        super.initializeRowViewHolder(holder)
        val rowHolder = holder as? ViewHolder ?: return
        val spacing = rowHolder.view.resources.getDimensionPixelSize(R.dimen.continue_card_spacing)
        rowHolder.gridView.apply {
            clipChildren = false
            clipToPadding = false
            horizontalSpacing = spacing
            setPadding(
                resources.getDimensionPixelSize(R.dimen.row_horizontal_padding),
                8,
                resources.getDimensionPixelSize(R.dimen.row_horizontal_padding),
                8,
            )
        }
    }
}
