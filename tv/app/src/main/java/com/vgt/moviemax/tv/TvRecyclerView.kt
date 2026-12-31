package com.vgt.moviemax.tv

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Keeps TV D-pad lists from losing focus and jumping to the top when scrolling quickly. */
internal fun VerticalGridView.configureForTvVerticalGrid(
    columns: Int,
    spacing: Int,
    prefetchRows: Int = 4,
) {
    setNumColumns(columns)
    horizontalSpacing = spacing
    setItemSpacing(spacing)
    clipChildren = false
    clipToPadding = false
    isHorizontalScrollBarEnabled = false
    isHorizontalFadingEdgeEnabled = false
    isFocusable = false
    descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    setHasFixedSize(true)
    setItemViewCacheSize(32)
    windowAlignment = BaseGridView.WINDOW_ALIGN_NO_EDGE
    windowAlignmentOffset = 0
    windowAlignmentOffsetPercent = 0f
    isItemAlignmentOffsetWithPadding = true
    (layoutManager as? GridLayoutManager)?.apply {
        isItemPrefetchEnabled = true
        initialPrefetchItemCount = columns * prefetchRows
    }
}

internal class GridSpacingItemDecoration(
    private val spanCount: Int,
    private val spacing: Int,
) : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State,
    ) {
        val position = parent.getChildAdapterPosition(view)
        if (position == RecyclerView.NO_POSITION) return
        val column = position % spanCount
        outRect.left = column * spacing / spanCount
        outRect.right = spacing - (column + 1) * spacing / spanCount
        if (position >= spanCount) outRect.top = spacing
    }
}

internal fun RecyclerView.configureForTvGrid(
    columns: Int,
    spacing: Int,
    prefetchRows: Int = 3,
) {
    layoutManager = GridLayoutManager(context, columns)
    while (itemDecorationCount > 0) removeItemDecorationAt(0)
    addItemDecoration(GridSpacingItemDecoration(columns, spacing))
    configureForTvDpadScroll(prefetchRows)
    clipChildren = true
    clipToPadding = true
    overScrollMode = RecyclerView.OVER_SCROLL_NEVER
    isHorizontalScrollBarEnabled = false
}

internal fun RecyclerView.configureForTvDpadScroll(prefetchRows: Int = 4) {
    isFocusable = false
    descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    setHasFixedSize(true)
    setItemViewCacheSize(32)
    when (val manager = layoutManager) {
        is LinearLayoutManager -> {
            manager.isItemPrefetchEnabled = true
            manager.initialPrefetchItemCount = prefetchRows * 2
        }
        is GridLayoutManager -> {
            manager.isItemPrefetchEnabled = true
            manager.initialPrefetchItemCount = manager.spanCount * prefetchRows
        }
    }
}

internal data class RecyclerScrollAnchor(
    val position: Int,
    val offset: Int,
)

internal fun RecyclerView.captureScrollAnchor(): RecyclerScrollAnchor? {
    val manager = layoutManager ?: return null
    val position = when (manager) {
        is GridLayoutManager -> manager.findFirstVisibleItemPosition()
        is LinearLayoutManager -> manager.findFirstVisibleItemPosition()
        else -> RecyclerView.NO_POSITION
    }
    if (position == RecyclerView.NO_POSITION) return null
    val offset = manager.findViewByPosition(position)?.top ?: 0
    return RecyclerScrollAnchor(position, offset)
}

internal fun RecyclerView.restoreScrollAnchor(anchor: RecyclerScrollAnchor?) {
    if (anchor == null || anchor.position <= 0) return
    when (val manager = layoutManager) {
        is GridLayoutManager -> manager.scrollToPositionWithOffset(anchor.position, anchor.offset)
        is LinearLayoutManager -> manager.scrollToPositionWithOffset(anchor.position, anchor.offset)
    }
}

internal fun RecyclerView.focusedAdapterPosition(): Int {
    val focused = findFocus() ?: return RecyclerView.NO_POSITION
    return findContainingViewHolder(focused)?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
}
