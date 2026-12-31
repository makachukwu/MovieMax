package com.vgt.moviemax.tv

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.app.ActivityOptionsCompat
import androidx.leanback.app.VerticalGridSupportFragment
import androidx.leanback.R as LeanbackR
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.BrowseFrameLayout
import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import androidx.leanback.widget.VerticalGridPresenter
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Paginated Movies / TV Shows grid backed by GET /filter (channel_id 1 or 2).
 * Uses the same dense shelf cards as the home shelves.
 */
class CategoryBrowseFragment : VerticalGridSupportFragment() {

    interface Host {
        fun onCategoryFiltersChanged(year: String?, genre: String?, country: String?)
        fun onCategoryGridReady(fragment: CategoryBrowseFragment)
        fun showCategoryLoadingShimmer()
        fun hideCategoryLoadingShimmer()
    }

    private val gridAdapter = ArrayObjectAdapter(ShelfCardPresenter())
    private var channelId: Int = CHANNEL_MOVIES
    private var selectedYear: String? = null
    private var selectedGenre: String? = null
    private var selectedCountry: String? = null
    private var currentPage = 1
    private var hasMore = true
    private var isLoading = false
    private var loadJob: Job? = null
    private val loadedKeys = linkedSetOf<String>()
    private var gridView: VerticalGridView? = null
    private var columnCount = 4
    private var lastFocusedPosition = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        channelId = arguments?.getInt(ARG_CHANNEL_ID, CHANNEL_MOVIES) ?: CHANNEL_MOVIES
        title = arguments?.getString(ARG_TITLE).orEmpty()
        selectedYear = savedInstanceState?.getString(STATE_YEAR)
        selectedGenre = savedInstanceState?.getString(STATE_GENRE)
        selectedCountry = savedInstanceState?.getString(STATE_COUNTRY)
        columnCount = resources.getInteger(R.integer.category_grid_columns)

        val gridPresenter = VerticalGridPresenter(FocusHighlight.ZOOM_FACTOR_NONE, false).apply {
            numberOfColumns = columnCount
            shadowEnabled = false
        }
        setGridPresenter(gridPresenter)
        adapter = gridAdapter
        setOnItemViewClickedListener(ItemClickListener())
        setOnItemViewSelectedListener(SelectionListener())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_YEAR, selectedYear)
        outState.putString(STATE_GENRE, selectedGenre)
        outState.putString(STATE_COUNTRY, selectedCountry)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        titleView?.visibility = View.GONE
        val spacing = resources.getDimensionPixelSize(R.dimen.category_card_spacing)
        bindGridView(view, spacing)
        // Leanback finishes wiring the grid after onViewCreated — rebind once more.
        view.post { bindGridView(view, spacing) }
        configureBrowseFocusEscape(view)
        notifyHostFiltersChanged()
        if (gridAdapter.size() == 0) {
            reloadContent()
        }
        (activity as? Host)?.onCategoryGridReady(this)
    }

    private fun bindGridView(root: View, spacing: Int) {
        val grid = findVerticalGridView(root) ?: return
        if (gridView === grid) return
        gridView = grid
        grid.apply {
            id = R.id.category_grid
            clipChildren = false
            clipToPadding = false
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = false
            horizontalSpacing = spacing
            setItemSpacing(spacing)
            val side = resources.getDimensionPixelSize(R.dimen.row_horizontal_padding)
            val top = resources.getDimensionPixelSize(R.dimen.category_grid_margin_top)
            setPadding(
                side,
                top,
                side,
                resources.getDimensionPixelSize(R.dimen.category_grid_margin_bottom),
            )
            nextFocusUpId = R.id.filter_year
            clearOnScrollListeners()
            addOnScrollListener(ScrollListener())
            setOnKeyInterceptListener(KeyInterceptListener())
        }
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        gridView = null
        super.onDestroyView()
    }

    override fun onPause() {
        captureFocusedPosition()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (isAdded && !isHidden && gridView != null && gridAdapter.size() > 0) {
            restoreGridFocus()
        }
    }

    fun requestGridFocus() {
        focusGridFromFilters()
    }

    /** Move focus onto a real shelf card (not the empty grid container). */
    fun focusGridFromFilters(): Boolean {
        val grid = gridView ?: return false
        if (gridAdapter.size() == 0) return false
        val position = lastFocusedPosition
            .takeIf { it in 0 until gridAdapter.size() && it < columnCount }
            ?: 0
        lastFocusedPosition = position
        grid.selectedPosition = position
        val holder = grid.findViewHolderForAdapterPosition(position)
        if (holder != null) {
            return holder.itemView.requestFocus()
        }
        grid.scrollToPosition(position)
        grid.post {
            grid.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
        }
        return true
    }

    fun focusFilterChip(type: FilterType) {
        val id = when (type) {
            FilterType.YEAR -> R.id.filter_year
            FilterType.GENRE -> R.id.filter_genre
            FilterType.COUNTRY -> R.id.filter_country
        }
        activity?.findViewById<View>(id)?.requestFocus()
    }

    fun scrollGridToTop() {
        lastFocusedPosition = 0
        gridView?.apply {
            scrollToPosition(0)
            selectedPosition = 0
        }
    }

    private fun captureFocusedPosition() {
        val grid = gridView ?: return
        val position = grid.focusedAdapterPosition().takeIf { it != RecyclerView.NO_POSITION }
            ?: grid.selectedPosition.takeIf { it != RecyclerView.NO_POSITION }
            ?: return
        lastFocusedPosition = position
    }

    private fun restoreGridFocus() {
        gridView?.post {
            val grid = gridView ?: return@post
            if (gridAdapter.size() == 0) return@post
            val position = lastFocusedPosition.coerceIn(0, gridAdapter.size() - 1)
            grid.requestFocus()
            grid.selectedPosition = position
            val focusedView = grid.findViewHolderForAdapterPosition(position)?.itemView
            if (focusedView != null) {
                focusedView.requestFocus()
            } else {
                grid.scrollToPosition(position)
                grid.post {
                    grid.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
                }
            }
        }
    }

    private fun configureBrowseFocusEscape(root: View) {
        root.findViewById<BrowseFrameLayout>(LeanbackR.id.browse_frame)?.setOnFocusSearchListener(
            BrowseFrameLayout.OnFocusSearchListener { _, direction ->
                if (direction == View.FOCUS_UP && isOnFirstRow()) {
                    focusCategoryHeader()
                } else {
                    null
                }
            }
        )
    }

    private fun focusCategoryHeader(): View? {
        scrollGridToTop()
        val filter = activity?.findViewById<View>(R.id.filter_year) ?: return null
        filter.requestFocus()
        return filter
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
            if (event.action != KeyEvent.ACTION_DOWN) return false
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    view?.post { ensureContentBuffer() }
                    return false
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (!isOnFirstRow()) return false
                    return focusCategoryHeader() != null
                }
                else -> return false
            }
        }
    }

    fun showFilterPicker(type: FilterType) {
        val options = when (type) {
            FilterType.YEAR -> CategoryFilterOptions.years
            FilterType.GENRE -> CategoryFilterOptions.genres
            FilterType.COUNTRY -> CategoryFilterOptions.countries
        }
        val current = when (type) {
            FilterType.YEAR -> selectedYear ?: CategoryFilterOptions.ALL
            FilterType.GENRE -> selectedGenre ?: CategoryFilterOptions.ALL
            FilterType.COUNTRY -> selectedCountry ?: CategoryFilterOptions.ALL
        }
        val manager = fragmentManager ?: return
        FilterPickerFragment.show(manager, type, options, current) { value ->
            when (type) {
                FilterType.YEAR -> selectedYear = value.takeUnless { it == CategoryFilterOptions.ALL }
                FilterType.GENRE -> selectedGenre = value.takeUnless { it == CategoryFilterOptions.ALL }
                FilterType.COUNTRY -> selectedCountry = value.takeUnless { it == CategoryFilterOptions.ALL }
            }
            notifyHostFiltersChanged()
            reloadContent()
            view?.post { focusFilterChip(type) }
        }
    }

    private fun notifyHostFiltersChanged() {
        (activity as? Host)?.onCategoryFiltersChanged(selectedYear, selectedGenre, selectedCountry)
    }

    private fun reloadContent() {
        loadJob?.cancel()
        isLoading = false
        currentPage = 1
        hasMore = true
        loadedKeys.clear()
        gridAdapter.clear()
        loadNextPage(showShimmer = true)
    }

    private fun loadNextPage(showShimmer: Boolean = false) {
        if (!isAdded || isLoading || !hasMore) return
        isLoading = true
        val page = currentPage
        val host = activity as? Host
        if (showShimmer && page == 1) {
            host?.showCategoryLoadingShimmer()
        }
        Log.d(TAG, "loadNextPage channel=$channelId page=$page")
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = HomeContentManager.fetchFilteredContent(
                    channelId = channelId,
                    page = page,
                    perPage = PAGE_SIZE,
                    genre = CategoryFilterOptions.normalize(selectedGenre),
                    country = CategoryFilterOptions.normalize(selectedCountry),
                    year = CategoryFilterOptions.normalize(selectedYear),
                )
                if (!isAdded) return@launch
                hasMore = result.hasMore
                val fresh = result.items.filter { movie ->
                    loadedKeys.add(dedupeKey(movie))
                }
                fresh.forEach { gridAdapter.add(it) }
                Log.d(
                    TAG,
                    "page=$page fetched=${result.items.size} added=${fresh.size} " +
                        "total=${gridAdapter.size()} hasMore=$hasMore",
                )
                if (page == 1 && gridAdapter.size() == 0) {
                    setTitle(getString(R.string.no_category_results))
                    titleView?.visibility = View.VISIBLE
                } else {
                    titleView?.visibility = View.GONE
                }
                if (result.hasMore) {
                    currentPage = page + 1
                } else if (result.items.isEmpty() && page > 1) {
                    hasMore = false
                }
            } catch (e: Exception) {
                Log.e(TAG, "loadNextPage failed page=$page", e)
            } finally {
                isLoading = false
                if (showShimmer && page == 1) {
                    host?.hideCategoryLoadingShimmer()
                }
                view?.post { ensureContentBuffer() }
            }
        }
    }

    private fun dedupeKey(movie: Movie): String {
        return movie.subjectId?.takeIf { it.isNotBlank() }
            ?: movie.detailPath?.takeIf { it.isNotBlank() }
            ?: "id:${movie.id}"
    }

    private fun selectedAdapterPosition(): Int {
        val grid = gridView ?: return RecyclerView.NO_POSITION
        val selected = grid.selectedPosition
        if (selected != RecyclerView.NO_POSITION) return selected
        val focused = grid.focusedAdapterPosition()
        if (focused != RecyclerView.NO_POSITION) return focused
        val focusedView = grid.findFocus() ?: return RecyclerView.NO_POSITION
        return grid.findContainingViewHolder(focusedView)?.bindingAdapterPosition
            ?: RecyclerView.NO_POSITION
    }

    /** Keep enough rows buffered for TV D-pad navigation and load when focus nears the end. */
    private fun ensureContentBuffer(focusPosition: Int = selectedAdapterPosition()) {
        if (isLoading || !hasMore) return
        val size = gridAdapter.size()
        if (size == 0) return

        val minItems = columnCount * PREFETCH_ROWS
        if (size < minItems) {
            Log.d(TAG, "ensureContentBuffer prefetch size=$size min=$minItems")
            loadNextPage()
            return
        }

        val position = focusPosition.takeIf { it != RecyclerView.NO_POSITION } ?: lastFocusedPosition
        maybeLoadMore(position)
    }

    private fun maybeLoadMore(position: Int) {
        if (isLoading || !hasMore) return
        val size = gridAdapter.size()
        if (size == 0 || position == RecyclerView.NO_POSITION) return
        val thresholdIndex = (size - columnCount * LOAD_MORE_ROWS_FROM_END).coerceAtLeast(0)
        if (position >= thresholdIndex) {
            Log.d(TAG, "maybeLoadMore position=$position threshold=$thresholdIndex size=$size")
            loadNextPage()
        }
    }

    private fun findVerticalGridView(root: View): VerticalGridView? {
        if (root is VerticalGridView) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findVerticalGridView(root.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private inner class ScrollListener : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (isLoading || !hasMore) return
            ensureContentBuffer()
        }

        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                ensureContentBuffer()
            }
        }
    }

    private inner class SelectionListener : OnItemViewSelectedListener {
        override fun onItemSelected(
            itemViewHolder: Presenter.ViewHolder?,
            item: Any?,
            rowViewHolder: RowPresenter.ViewHolder?,
            row: Row?,
        ) {
            itemViewHolder?.view?.nextFocusUpId = if (isOnFirstRow()) {
                R.id.filter_year
            } else {
                View.NO_ID
            }
            val position = selectedAdapterPosition().takeIf { it != RecyclerView.NO_POSITION }
                ?: lastFocusedPosition
            if (position != RecyclerView.NO_POSITION) {
                lastFocusedPosition = position
            }
            ensureContentBuffer(position)
        }
    }

    private inner class ItemClickListener : OnItemViewClickedListener {
        override fun onItemClicked(
            itemViewHolder: Presenter.ViewHolder,
            item: Any?,
            rowViewHolder: RowPresenter.ViewHolder?,
            row: Row?,
        ) {
            val movie = item as? Movie ?: return
            val safeContext = context ?: return
            captureFocusedPosition()
            val clickPosition = (itemViewHolder.view.parent as? RecyclerView)
                ?.getChildAdapterPosition(itemViewHolder.view)
                ?: selectedAdapterPosition()
            if (clickPosition != RecyclerView.NO_POSITION) {
                lastFocusedPosition = clickPosition
            }
            val intent = Intent(safeContext, DetailsActivity::class.java)
            intent.putExtra(DetailsActivity.MOVIE, movie)
            val cardRoot = itemViewHolder.view
            val imageView = cardRoot.findViewById<android.widget.ImageView>(R.id.shelf_card_cover)
            val bundle = if (imageView != null && activity != null) {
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

    enum class FilterType {
        YEAR, GENRE, COUNTRY,
    }

    companion object {
        private const val TAG = "CategoryBrowse"

        const val CHANNEL_MOVIES = 1
        const val CHANNEL_SHOWS = 2

        private const val ARG_CHANNEL_ID = "channel_id"
        private const val ARG_TITLE = "title"
        private const val STATE_YEAR = "state_year"
        private const val STATE_GENRE = "state_genre"
        private const val STATE_COUNTRY = "state_country"
        private const val PAGE_SIZE = 24
        private const val PREFETCH_ROWS = 8
        private const val LOAD_MORE_ROWS_FROM_END = 2

        fun newInstance(channelId: Int, title: String): CategoryBrowseFragment {
            return CategoryBrowseFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_CHANNEL_ID, channelId)
                    putString(ARG_TITLE, title)
                }
            }
        }
    }
}
