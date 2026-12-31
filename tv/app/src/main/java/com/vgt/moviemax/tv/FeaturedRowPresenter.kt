package com.vgt.moviemax.tv

import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.RowHeaderPresenter
import androidx.leanback.widget.RowPresenter

/**
 * Featured landscape rail — focus ring only, no Leanback zoom (zoom made cards look uneven).
 */
class FeaturedRowPresenter : ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE, false) {

    init {
        shadowEnabled = false
        selectEffectEnabled = false
        headerPresenter = RowHeaderPresenter(R.layout.view_featured_row_header)
    }

    override fun isUsingDefaultListSelectEffect(): Boolean = false

    override fun initializeRowViewHolder(holder: RowPresenter.ViewHolder) {
        super.initializeRowViewHolder(holder)
        val rowHolder = holder as? ViewHolder ?: return
        val spacing = rowHolder.view.resources.getDimensionPixelSize(R.dimen.featured_card_spacing)
        val side = rowHolder.view.resources.getDimensionPixelSize(R.dimen.row_horizontal_padding)
        rowHolder.gridView.apply {
            clipChildren = false
            clipToPadding = false
            horizontalSpacing = spacing
            setPadding(
                side,
                resources.getDimensionPixelSize(R.dimen.featured_row_padding_top),
                side,
                resources.getDimensionPixelSize(R.dimen.featured_row_padding_bottom),
            )
        }
    }
}
