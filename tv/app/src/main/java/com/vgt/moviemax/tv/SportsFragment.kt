package com.vgt.moviemax.tv

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.Toast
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
 * Dedicated live sports / streams grid.
 */
class SportsFragment : VerticalGridSupportFragment() {

    interface Host {
        fun onSportsGridReady(fragment: SportsFragment)
        fun showSportsLoadingShimmer()
        fun hideSportsLoadingShimmer()
    }

    private val gridAdapter = ArrayObjectAdapter(ShelfCardPresenter())
    private var gridView: VerticalGridView? = null
    private var columnCount = 4
    private var playableMatches: List<Movie> = emptyList()
    private var loadedContentKey: String? = null
    private var lastFocusedPosition = 0
    private var lastReloadAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.nav_sports)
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
            id = R.id.sports_grid
            clipChildren = false
            clipToPadding = false
            isHorizontalScrollBarEnabled = false
            horizontalSpacing = spacing
            setItemSpacing(spacing)
            val side = resources.getDimensionPixelSize(R.dimen.row_horizontal_padding)
            val top = resources.getDimensionPixelSize(R.dimen.category_grid_margin_top)
            setPadding(side, top, side, resources.getDimensionPixelSize(R.dimen.category_grid_margin_bottom))
            nextFocusUpId = R.id.nav_sports
            setOnKeyInterceptListener(KeyInterceptListener())
        }
        configureBrowseFocusEscape(view)
        reload()
        (activity as? Host)?.onSportsGridReady(this)
    }

    override fun onDestroyView() {
        gridView = null
        super.onDestroyView()
    }

    override fun onPause() {
        captureFocusedPosition()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (isAdded && gridView != null && !isHidden) {
            reload(restoreFocus = true)
        }
    }

    fun scrollGridToTop() {
        gridView?.apply {
            scrollToPosition(0)
            selectedPosition = 0
        }
    }

    fun requestGridFocus() {
        restoreGridFocus()
    }

    fun reload(restoreFocus: Boolean = false) {
        viewLifecycleOwner.lifecycleScope.launch {
            val context = context ?: return@launch
            val host = activity as? Host
            val now = System.currentTimeMillis()
            if (gridAdapter.size() > 0 &&
                now - lastReloadAtMs < RELOAD_TTL_MS &&
                loadedContentKey != null
            ) {
                if (restoreFocus) {
                    restoreGridFocus()
                }
                return@launch
            }
            val showShimmer = gridAdapter.size() == 0
            if (showShimmer) {
                host?.showSportsLoadingShimmer()
            }
            try {
                val matches = HomeContentManager.fetchLiveMatches(context)
                playableMatches = matches.filter { it.isLiveStream && !it.videoUrl.isNullOrBlank() }
                val contentKey = buildContentKey(matches, playableMatches)
                lastReloadAtMs = System.currentTimeMillis()
                if (contentKey == loadedContentKey && gridAdapter.size() > 0) {
                    if (restoreFocus) {
                        restoreGridFocus()
                    }
                    return@launch
                }
                loadedContentKey = contentKey

                gridAdapter.clear()
                if (playableMatches.isEmpty()) {
                    title = getString(R.string.sports_empty)
                    titleView?.visibility = View.VISIBLE
                } else {
                    gridAdapter.add(createLiveSearchMovie())
                    playableMatches.forEach { gridAdapter.add(it) }
                    title = getString(R.string.nav_sports)
                    titleView?.visibility = View.GONE
                }
                if (restoreFocus) {
                    restoreGridFocus()
                }
            } finally {
                if (showShimmer) {
                    host?.hideSportsLoadingShimmer()
                }
            }
        }
    }

    private fun buildContentKey(matches: List<Movie>, playable: List<Movie>): String {
        return buildString {
            append("search:")
            append(playable.isNotEmpty())
            append("|")
            playable.forEach { append(it.id).append(',') }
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

    private fun createLiveSearchMovie(): Movie {
        return Movie(
            id = -2L,
            title = getString(R.string.sports_search_title),
            description = getString(R.string.sports_search_description),
            isLiveSearchAction = true,
        )
    }

    private fun handleMovieClick(item: Movie) {
        if (item.isLiveSearchAction) {
            showLiveSportsSearch()
            return
        }
        if (item.isLiveStream && !item.videoUrl.isNullOrBlank()) {
            startLivePlayback(item)
        }
    }

    private fun showLiveSportsSearch() {
        if (playableMatches.isEmpty()) {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.sports_search_title)
                .setMessage(R.string.sports_empty)
                .setPositiveButton(R.string.dismiss_error, null)
                .show()
            return
        }

        val input = EditText(requireContext()).apply {
            hint = getString(R.string.sports_search_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setPadding(32, 18, 32, 18)
        }

        AlertDialog.Builder(requireContext())
            .setTitle(R.string.sports_search_title)
            .setView(input)
            .setNegativeButton(R.string.dismiss_error, null)
            .setPositiveButton(R.string.search) { _, _ ->
                showLiveSportsResults(input.text?.toString().orEmpty())
            }
            .show()
    }

    private fun showLiveSportsResults(query: String) {
        val cleanQuery = query.trim()
        val results = if (cleanQuery.isBlank()) {
            playableMatches
        } else {
            playableMatches.filter { match ->
                listOfNotNull(match.title, match.studio, match.description)
                    .any { it.contains(cleanQuery, ignoreCase = true) }
            }
        }

        if (results.isEmpty()) {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.sports_search_title)
                .setMessage(R.string.sports_no_results)
                .setPositiveButton(R.string.dismiss_error, null)
                .show()
            return
        }

        AlertDialog.Builder(requireContext())
            .setTitle(
                if (cleanQuery.isBlank()) {
                    getString(R.string.nav_sports)
                } else {
                    getString(R.string.sports_results_for, cleanQuery)
                },
            )
            .setItems(results.map { buildLiveResultLabel(it) }.toTypedArray()) { _, index ->
                startLivePlayback(results[index])
            }
            .setNegativeButton(R.string.dismiss_error, null)
            .show()
    }

    private fun buildLiveResultLabel(match: Movie): String {
        return listOfNotNull(
            match.title?.takeIf { it.isNotBlank() },
            match.studio?.takeIf { it.isNotBlank() },
        ).joinToString("  |  ").ifBlank { getString(R.string.nav_sports) }
    }

    private fun startLivePlayback(match: Movie) {
        captureFocusedPosition()
        val intent = Intent(requireContext(), PlaybackActivity::class.java)
        intent.putExtra(DetailsActivity.MOVIE, match)
        startActivity(intent)
    }

    private fun configureBrowseFocusEscape(root: View) {
        root.findViewById<BrowseFrameLayout>(LeanbackR.id.browse_frame)?.setOnFocusSearchListener(
            BrowseFrameLayout.OnFocusSearchListener { _, direction ->
                if (direction == View.FOCUS_UP && isOnFirstRow()) {
                    focusTopNav()
                } else {
                    null
                }
            },
        )
    }

    private fun focusTopNav(): View? {
        scrollGridToTop()
        val nav = activity?.findViewById<View>(R.id.nav_sports) ?: return null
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
            handleMovieClick(movie)
        }
    }

    companion object {
        private const val RELOAD_TTL_MS = 60_000L
    }
}
