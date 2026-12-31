package com.vgt.moviemax.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import androidx.core.app.ActivityOptionsCompat
import androidx.leanback.app.VerticalGridSupportFragment
import androidx.leanback.R as LeanbackR
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.BrowseFrameLayout
import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import androidx.leanback.widget.VerticalGridPresenter
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

/**
 * Dedicated My List grid screen.
 */
class MyListFragment : VerticalGridSupportFragment() {

    interface Host {
        fun onMyListGridReady(fragment: MyListFragment)
        fun showMyListLoadingShimmer()
        fun hideMyListLoadingShimmer()
    }

    private val gridAdapter = ArrayObjectAdapter(ShelfCardPresenter())
    private var gridView: VerticalGridView? = null
    private var columnCount = 4
    private var loadedContentKey: String? = null
    private var lastReloadAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.nav_my_list)
        columnCount = resources.getInteger(R.integer.category_grid_columns)

        val gridPresenter = VerticalGridPresenter(FocusHighlight.ZOOM_FACTOR_NONE, false).apply {
            numberOfColumns = columnCount
            shadowEnabled = false
        }
        setGridPresenter(gridPresenter)
        adapter = gridAdapter
        setOnItemViewClickedListener(ItemClickListener())
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val spacing = resources.getDimensionPixelSize(R.dimen.category_card_spacing)
        gridView = findVerticalGridView(view)?.apply {
            id = R.id.my_list_grid
            clipChildren = false
            clipToPadding = false
            isHorizontalScrollBarEnabled = false
            horizontalSpacing = spacing
            setItemSpacing(spacing)
            val side = resources.getDimensionPixelSize(R.dimen.row_horizontal_padding)
            val top = resources.getDimensionPixelSize(R.dimen.my_list_grid_margin_top)
            setPadding(side, top, side, resources.getDimensionPixelSize(R.dimen.category_grid_margin_bottom))
            nextFocusUpId = R.id.nav_my_list
            setOnKeyInterceptListener(KeyInterceptListener())
        }
        configureBrowseFocusEscape(view)
        reload()
        (activity as? Host)?.onMyListGridReady(this)
    }

    override fun onDestroyView() {
        gridView = null
        super.onDestroyView()
    }

    fun scrollGridToTop() {
        gridView?.apply {
            scrollToPosition(0)
            selectedPosition = 0
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAdded && gridView != null && !isHidden) {
            reload()
        }
    }

    fun requestGridFocus() {
        gridView?.requestFocus()
    }

    fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            val context = context ?: return@launch
            val host = activity as? Host
            val now = System.currentTimeMillis()
            if (gridAdapter.size() > 0 && now - lastReloadAtMs < LIST_RELOAD_TTL_MS) {
                return@launch
            }
            val showShimmer = gridAdapter.size() == 0
            if (showShimmer) {
                host?.showMyListLoadingShimmer()
            }
            try {
                val items = LocalContentStore.fetchMyList(context)
                val contentKey = items.joinToString("|") { movie ->
                    movie.subjectId?.takeIf { it.isNotBlank() } ?: "id:${movie.id}"
                }
                lastReloadAtMs = System.currentTimeMillis()
                if (contentKey == loadedContentKey && gridAdapter.size() > 0) {
                    return@launch
                }
                loadedContentKey = contentKey
                gridAdapter.clear()
                items.forEach { gridAdapter.add(it) }
                if (items.isEmpty()) {
                    title = getString(R.string.my_list_empty)
                    titleView?.visibility = View.VISIBLE
                } else {
                    title = getString(R.string.nav_my_list)
                    titleView?.visibility = View.GONE
                }
            } finally {
                if (showShimmer) {
                    host?.hideMyListLoadingShimmer()
                }
            }
        }
    }

    private fun configureBrowseFocusEscape(root: View) {
        root.findViewById<BrowseFrameLayout>(LeanbackR.id.browse_frame)?.setOnFocusSearchListener(
            BrowseFrameLayout.OnFocusSearchListener { _, direction ->
                if (direction == View.FOCUS_UP && isOnFirstRow()) {
                    focusTopNav()
                } else {
                    null
                }
            }
        )
    }

    private fun focusTopNav(): View? {
        scrollGridToTop()
        val nav = activity?.findViewById<View>(R.id.nav_my_list) ?: return null
        nav.requestFocus()
        return nav
    }

    private fun isOnFirstRow(): Boolean {
        val grid = gridView ?: return true
        val selected = grid.selectedPosition
        if (selected != RecyclerView.NO_POSITION && selected < columnCount) {
            return true
        }
        val focused = grid.findFocus() ?: return selected < columnCount
        val holder = grid.findContainingViewHolder(focused) ?: return selected < columnCount
        val adapterPos = holder.bindingAdapterPosition
        return adapterPos != RecyclerView.NO_POSITION && adapterPos < columnCount
    }

    private inner class KeyInterceptListener : BaseGridView.OnKeyInterceptListener {
        override fun onInterceptKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN || event.keyCode != KeyEvent.KEYCODE_DPAD_UP) {
                return false
            }
            if (!isOnFirstRow()) {
                return false
            }
            return focusTopNav() != null
        }
    }

    private fun findVerticalGridView(root: View): VerticalGridView? {
        if (root is VerticalGridView) return root
        if (root is android.view.ViewGroup) {
            for (index in 0 until root.childCount) {
                findVerticalGridView(root.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private inner class ItemClickListener : OnItemViewClickedListener {
        override fun onItemClicked(
            itemViewHolder: Presenter.ViewHolder,
            item: Any?,
            rowViewHolder: RowPresenter.ViewHolder?,
            row: Row?,
        ) {
            val movie = item as? Movie ?: return
            val imageView = itemViewHolder.view.findViewById<android.widget.ImageView>(R.id.shelf_card_cover)
            val intent = Intent(requireContext(), DetailsActivity::class.java)
            intent.putExtra(DetailsActivity.MOVIE, movie)
            val bundle = if (imageView != null) {
                ActivityOptionsCompat.makeSceneTransitionAnimation(
                    requireActivity(),
                    imageView,
                    DetailsActivity.SHARED_ELEMENT_NAME,
                ).toBundle()
            } else {
                null
            }
            startActivity(intent, bundle)
        }
    }

    companion object {
        private const val LIST_RELOAD_TTL_MS = 60_000L
    }
}
