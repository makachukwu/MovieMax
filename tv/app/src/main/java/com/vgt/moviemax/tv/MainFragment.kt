package com.vgt.moviemax.tv

import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import androidx.leanback.widget.BrowseFrameLayout
import androidx.leanback.app.BackgroundManager
import androidx.leanback.app.BrowseSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.ContextCompat
import android.util.DisplayMetrics
import android.util.Log
import android.widget.ImageView
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Loads a grid of cards with movies to browse.
 */
class MainFragment : BrowseSupportFragment() {

    private lateinit var mBackgroundManager: BackgroundManager
    private var mDefaultBackground: Drawable? = null
    private lateinit var mMetrics: DisplayMetrics
    private var hasLoadedRows = false
    private var latestLiveMatches: List<Movie> = emptyList()
    private var appliedHomeFingerprint: String? = null
    private var keyPromptShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must be set before onCreateView — otherwise Leanback skips creating RowsSupportFragment
        // when the adapter is still null, and rows never appear after async load.
        headersState = BrowseSupportFragment.HEADERS_DISABLED
        isHeadersTransitionOnBackEnabled = false
        super.onCreate(savedInstanceState)
        hasLoadedRows = savedInstanceState?.getBoolean(STATE_HAS_LOADED_ROWS) ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_HAS_LOADED_ROWS, hasLoadedRows)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        Log.i(FRAGMENT_TAG, "onCreate")
        super.onActivityCreated(savedInstanceState)

        prepareBackgroundManager()

        setupUIElements()

        fetchAndLoadData()

        setupEventListeners()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.post { configureLeanbackFocusSafety() }
    }

    private fun fetchAndLoadData() {
        viewLifecycleOwner.lifecycleScope.launch {
            val context = requireContext()
            var showedShimmer = false

            val cached = withContext(Dispatchers.IO) { HomeCacheStore.load(context) }
            if (cached?.hasContent == true) {
                applyHomeSnapshot(cached, preserveFocus = false)
                hasLoadedRows = true
            } else if (!TmdbBrowseClient.isConfigured()) {
                if (!hasLoadedRows) {
                    hideRequestLoading()
                    promptForTmdbKey()
                }
                return@launch
            } else if (!hasLoadedRows) {
                showRequestLoading()
                showedShimmer = true
            }

            try {
                val fresh = HomeContentManager.fetchFreshHomeSnapshot(context)
                if (fresh.hasContent) {
                    withContext(Dispatchers.IO) { HomeCacheStore.save(context, fresh) }
                    applyHomeSnapshot(fresh, preserveFocus = hasLoadedRows)
                    hasLoadedRows = true
                    publishHomeChannels(fresh.homeResponse, fresh.liveMatches, fresh.continueWatching)
                }
            } catch (error: Exception) {
                Log.w(FRAGMENT_TAG, "Home refresh failed", error)
            } finally {
                if (showedShimmer) hideRequestLoading()
            }
        }
    }

    private fun applyHomeSnapshot(snapshot: HomeSnapshot, preserveFocus: Boolean) {
        val fingerprint = snapshot.contentFingerprint()
        if (fingerprint == appliedHomeFingerprint && hasLoadedRows) return
        appliedHomeFingerprint = fingerprint
        latestLiveMatches = snapshot.liveMatches
        val homeResponse = snapshot.homeResponse
        if (homeResponse != null) {
            loadRows(
                homeResponse = homeResponse,
                liveMatches = snapshot.liveMatches,
                continueWatching = snapshot.continueWatching,
                watchHistory = snapshot.watchHistory,
                preserveFocus = preserveFocus,
            )
        } else {
            loadRows(
                liveMatches = snapshot.liveMatches,
                continueWatching = snapshot.continueWatching,
                watchHistory = snapshot.watchHistory,
                preserveFocus = preserveFocus,
            )
        }
    }

    private fun publishHomeChannels(
        homeResponse: HomeResponse?,
        liveMatches: List<Movie>,
        continueWatching: List<Movie>
    ) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (homeResponse != null) {
                    MovieMaxHomeChannelPublisher.publishFromHomeResponse(requireContext(), homeResponse)
                }
                MovieMaxHomeChannelPublisher.publishLiveSports(requireContext(), liveMatches)
                MovieMaxHomeChannelPublisher.publishContinueWatching(requireContext(), continueWatching)
            } catch (e: Exception) {
                Log.w(FRAGMENT_TAG, "Home channel publish failed", e)
            }
        }
    }

    private fun loadRows(
        homeResponse: HomeResponse,
        liveMatches: List<Movie>,
        continueWatching: List<Movie>,
        watchHistory: List<Movie>,
        preserveFocus: Boolean = false,
    ) {
        val rowsAdapter = ArrayObjectAdapter(HomeRowPresenterSelector())
        val shelfPresenter = ShelfCardPresenter()
        val continuePresenter = ContinueCardPresenter()
        val featuredPresenter = FeaturedCardPresenter()
        var bannerUsedInFeatured = false

        val featuredMovies = buildFeaturedMovies(homeResponse)
        if (featuredMovies.isNotEmpty()) {
            val featuredAdapter = ArrayObjectAdapter(featuredPresenter)
            featuredMovies.forEach { featuredAdapter.add(it) }
            rowsAdapter.add(
                FeaturedListRow(
                    HeaderItem(getString(R.string.featured_row_title)),
                    featuredAdapter
                )
            )
            bannerUsedInFeatured = homeResponse.operatingList?.any { it.type == "BANNER" } == true
        }

        addContinueWatchingRow(rowsAdapter, continuePresenter, continueWatching)
        prefetchCardImages(continueWatching)

        homeResponse.operatingList?.forEach { operatingItem ->
            when (operatingItem.type) {
                "BANNER" -> {
                    if (bannerUsedInFeatured) return@forEach
                    val bannerHeader = HeaderItem(formatApiTitle(operatingItem.title, "Featured"))
                    val bannerAdapter = ArrayObjectAdapter(shelfPresenter)
                    operatingItem.banner?.items?.forEach { bannerItem ->
                        bannerAdapter.add(HomeContentManager.mapBannerToMovie(bannerItem))
                    }
                    if (bannerAdapter.size() > 0) {
                        rowsAdapter.add(ListRow(bannerHeader, bannerAdapter))
                    }
                }
                "SUBJECTS_MOVIE", "APPOINTMENT_LIST" -> {
                    val header = HeaderItem(formatApiTitle(operatingItem.title, "Movies"))
                    val listRowAdapter = ArrayObjectAdapter(shelfPresenter)
                    operatingItem.subjects?.forEach { subject ->
                        listRowAdapter.add(HomeContentManager.mapToMovie(subject))
                    }
                    if (listRowAdapter.size() > 0) {
                        rowsAdapter.add(ListRow(header, listRowAdapter))
                    }
                }
            }
        }

        addLiveSportsRow(rowsAdapter, shelfPresenter, liveMatches)
        addMovieRow(rowsAdapter, shelfPresenter, "Watch History", watchHistory)

        applyRowsAdapter(rowsAdapter, preserveFocus)
        prefetchCardImages(featuredMovies)
        prefetchCardImages(
            homeResponse.operatingList
                ?.flatMap { item -> item.subjects.orEmpty().map(HomeContentManager::mapToMovie) }
                .orEmpty()
                .take(24),
        )
    }

    private fun buildFeaturedMovies(homeResponse: HomeResponse): List<Movie> {
        val featured = mutableListOf<Movie>()
        // Prefer editorial banners when the homepage provides them.
        homeResponse.operatingList?.forEach { item ->
            if (item.type == "BANNER") {
                item.banner?.items?.forEach { banner ->
                    featured.add(HomeContentManager.mapBannerToMovie(banner))
                }
            }
        }
        if (featured.isNotEmpty()) {
            return featured.distinctBy { featuredKey(it) }.take(12)
        }

        // No banner rail — use Trending rows (not Continue Watching; that has its own shelf).
        val subjectSections = homeResponse.operatingList.orEmpty()
            .filter { it.type == "SUBJECTS_MOVIE" || it.type == "APPOINTMENT_LIST" }
        val trendingSections = subjectSections.filter { section ->
            section.title.orEmpty().contains("trending", ignoreCase = true)
        }
        val sourceSections = trendingSections.ifEmpty { subjectSections.take(2) }
        sourceSections.forEach { item ->
            item.subjects?.forEach { subject ->
                if (featured.size >= 12) return@forEach
                featured.add(HomeContentManager.mapToMovie(subject))
            }
        }
        return featured.distinctBy { featuredKey(it) }.take(12)
    }

    private fun featuredKey(movie: Movie): String {
        return movie.subjectId?.takeIf { it.isNotBlank() }
            ?: movie.detailPath?.takeIf { it.isNotBlank() }
            ?: "id:${movie.id}"
    }

    private fun addContinueWatchingRow(
        rowsAdapter: ArrayObjectAdapter,
        cardPresenter: Presenter,
        movies: List<Movie>,
    ) {
        if (movies.isEmpty()) return
        val rowAdapter = ArrayObjectAdapter(cardPresenter)
        movies.forEach { rowAdapter.add(it) }
        rowsAdapter.add(
            ContinueWatchingListRow(
                HeaderItem(getString(R.string.continue_watching_row_title)),
                rowAdapter,
            )
        )
    }

    private fun addMovieRow(
        rowsAdapter: ArrayObjectAdapter,
        cardPresenter: Presenter,
        title: String,
        movies: List<Movie>
    ) {
        if (movies.isEmpty()) return
        val rowAdapter = ArrayObjectAdapter(cardPresenter)
        movies.forEach { rowAdapter.add(it) }
        rowsAdapter.add(ListRow(HeaderItem(title), rowAdapter))
    }

    private fun prefetchCardImages(movies: List<Movie>) {
        val context = context?.applicationContext ?: return
        movies.take(12).forEach { movie ->
            val url = movie.cardImageUrl ?: movie.backgroundImageUrl ?: return@forEach
            Glide.with(context)
                .load(url)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .preload()
        }
    }

    private fun addLiveSportsRow(
        rowsAdapter: ArrayObjectAdapter,
        cardPresenter: Presenter,
        liveMatches: List<Movie>
    ) {
        latestLiveMatches = liveMatches

        val liveHeader = HeaderItem("Live Sports")
        val liveAdapter = ArrayObjectAdapter(cardPresenter)
        liveAdapter.add(createLiveSearchMovie())
        liveMatches.forEach { liveAdapter.add(it) }
        rowsAdapter.add(ListRow(liveHeader, liveAdapter))
    }

    private fun createLiveSearchMovie(): Movie {
        return Movie(
            id = -2L,
            title = "Search Live Sports",
            description = "Find a live stream",
            backgroundImageUrl = null,
            cardImageUrl = null,
            isLiveSearchAction = true
        )
    }

    private fun formatApiTitle(title: String?, fallback: String): String {
        return when (title) {
            "Banner_Africa" -> "Trending"
            null -> fallback
            else -> title
        }
    }

    private fun prepareBackgroundManager() {
        mBackgroundManager = BackgroundManager.getInstance(activity)
        mBackgroundManager.attach(activity!!.window)
        mDefaultBackground = ContextCompat.getDrawable(context!!, R.drawable.default_background)
        mBackgroundManager.drawable = mDefaultBackground
        mMetrics = DisplayMetrics()
        activity!!.windowManager.defaultDisplay.getMetrics(mMetrics)
    }

    private fun setupUIElements() {
        title = ""
        badgeDrawable = null
        brandColor = android.graphics.Color.TRANSPARENT
        searchAffordanceColor = ContextCompat.getColor(context!!, R.color.search_opaque)
    }

    private fun configureLeanbackFocusSafety() {
        // Hide Leanback's built-in title/search orb — we use the top nav in MainActivity.
        view?.findViewById<View>(androidx.leanback.R.id.browse_title_group)?.visibility = View.GONE
        configureBrowseFocusSearch()
    }

    private fun configureBrowseFocusSearch() {
        view?.findViewById<BrowseFrameLayout>(androidx.leanback.R.id.browse_frame)?.setOnFocusSearchListener(
            BrowseFrameLayout.OnFocusSearchListener { _, direction ->
                if (direction == View.FOCUS_UP) {
                    activity?.findViewById(
                        (activity as? MainActivity)?.selectedNavId() ?: R.id.nav_home,
                    )
                } else {
                    null
                }
            }
        )
    }

    fun configureRowsFocusUp(navViewId: Int) {
        rowsSupportFragment?.verticalGridView?.apply {
            id = R.id.home_rows_grid
            nextFocusUpId = navViewId
            val rowGap = resources.getDimensionPixelSize(R.dimen.row_vertical_spacing)
            verticalSpacing = rowGap
            setItemSpacing(rowGap)
        }
        applyBrowseTopInset()
    }

    fun scrollToRowTitle(title: String) {
        val rowsAdapter = adapter as? ArrayObjectAdapter ?: return
        for (index in 0 until rowsAdapter.size()) {
            val row = rowsAdapter.get(index) as? ListRow ?: continue
            if (row.headerItem.name == title) {
                setSelectedPosition(index, true)
                return
            }
        }
    }

    fun scrollToFirstMatchingRow(titles: List<String>) {
        val rowsAdapter = adapter as? ArrayObjectAdapter ?: return
        for (hint in titles) {
            for (index in 0 until rowsAdapter.size()) {
                val row = rowsAdapter.get(index) as? ListRow ?: continue
                if (row.headerItem.name.contains(hint, ignoreCase = true)) {
                    setSelectedPosition(index, true)
                    return
                }
            }
        }
    }

    fun requestRowsFocus() {
        rowsSupportFragment?.verticalGridView?.requestFocus()
    }

    private fun loadRows(
        liveMatches: List<Movie> = emptyList(),
        continueWatching: List<Movie> = emptyList(),
        watchHistory: List<Movie> = emptyList(),
        preserveFocus: Boolean = false,
    ) {
        val list = MovieList.list

        val rowsAdapter = ArrayObjectAdapter(HomeRowPresenterSelector())
        val shelfPresenter = ShelfCardPresenter()
        val continuePresenter = ContinueCardPresenter()
        val featuredPresenter = FeaturedCardPresenter()

        val featuredAdapter = ArrayObjectAdapter(featuredPresenter)
        for (j in 0 until 8.coerceAtMost(list.size)) {
            featuredAdapter.add(list[j % list.size])
        }
        rowsAdapter.add(
            FeaturedListRow(
                HeaderItem(getString(R.string.featured_row_title)),
                featuredAdapter
            )
        )

        addContinueWatchingRow(rowsAdapter, continuePresenter, continueWatching.ifEmpty {
            list.take(2)
        })
        addMovieRow(rowsAdapter, shelfPresenter, "Watch History", watchHistory)
        addLiveSportsRow(rowsAdapter, shelfPresenter, liveMatches)

        // Demo catalog rows when API data is unavailable.
        val trendingHeader = HeaderItem(1, "Trending Now")
        val trendingAdapter = ArrayObjectAdapter(shelfPresenter)
        for (j in 0 until NUM_COLS) {
            trendingAdapter.add(list[j % 5])
        }
        rowsAdapter.add(ListRow(trendingHeader, trendingAdapter))

        for (i in 2 until MovieList.MOVIE_CATEGORY.size.coerceAtMost(5)) {
            val listRowAdapter = ArrayObjectAdapter(shelfPresenter)
            val shuffledList = list.shuffled()
            for (j in 0 until NUM_COLS) {
                listRowAdapter.add(shuffledList[j % 5])
            }
            val header = HeaderItem(i.toLong(), MovieList.MOVIE_CATEGORY[i])
            rowsAdapter.add(ListRow(header, listRowAdapter))
        }

        applyRowsAdapter(rowsAdapter, preserveFocus)
    }

    private fun applyRowsAdapter(rowsAdapter: ArrayObjectAdapter, preserveFocus: Boolean = false) {
        val previousPosition = if (preserveFocus) selectedPosition else 0
        adapter = rowsAdapter
        val targetPosition = if (preserveFocus) {
            previousPosition.coerceIn(0, (rowsAdapter.size() - 1).coerceAtLeast(0))
        } else {
            0
        }
        setSelectedPosition(targetPosition, false)
        view?.post {
            configureLeanbackFocusSafety()
            configureRowsFocusUp(R.id.nav_home)
            applyBrowseTopInset()
            rowsSupportFragment?.verticalGridView?.requestFocus()
            (activity as? MainActivity)?.onHomeRowsReady(this)
        }
    }

    private fun applyBrowseTopInset() {
        rowsSupportFragment?.verticalGridView?.apply {
            val top = resources.getDimensionPixelSize(R.dimen.browse_rows_margin_top)
            clipToPadding = false
            setPadding(paddingLeft, top, paddingRight, paddingBottom)
        }
    }

    private fun setupEventListeners() {
        onItemViewClickedListener = ItemViewClickedListener()
        onItemViewSelectedListener = ItemViewSelectedListener()
    }

    private inner class ItemViewClickedListener : OnItemViewClickedListener {
        override fun onItemClicked(
            itemViewHolder: Presenter.ViewHolder,
            item: Any,
            rowViewHolder: RowPresenter.ViewHolder,
            row: Row
        ) {

            if (item is Movie) {
                Log.d(FRAGMENT_TAG, "Item: " + item.toString())
                handleMovieAction(item, playDirectly = false, itemViewHolder)
            }
        }
    }

    private fun handleMovieAction(
        item: Movie,
        playDirectly: Boolean,
        itemViewHolder: Presenter.ViewHolder? = null
    ) {
        if (item.isLiveSearchAction) {
            showLiveSportsSearch()
            return
        }
        if (playDirectly && item.isLiveStream && !item.videoUrl.isNullOrBlank()) {
            startLivePlayback(item)
            return
        }
        if (playDirectly && item.isResumable && !item.isLiveStream) {
            openMovieDetails(item)
            return
        }
        openMovieDetails(item, itemViewHolder)
    }

    private fun openMovieDetails(item: Movie, itemViewHolder: Presenter.ViewHolder? = null) {
        val intent = Intent(context!!, DetailsActivity::class.java)
        intent.putExtra(DetailsActivity.MOVIE, item)

        val sharedView = resolveSharedElementView(itemViewHolder?.view)
        if (sharedView != null) {
            val bundle = ActivityOptionsCompat.makeSceneTransitionAnimation(
                activity!!,
                sharedView,
                DetailsActivity.SHARED_ELEMENT_NAME
            ).toBundle()
            startActivity(intent, bundle)
            return
        }

        startActivity(intent)
    }

    private fun resolveSharedElementView(view: View?): View? {
        if (view == null) return null
        when (view) {
            is ImageCardView -> view.mainImageView?.let { return it }
            is ViewGroup -> {
                view.findViewById<View>(R.id.featured_image)?.let { return it }
                view.findViewById<View>(R.id.shelf_card_cover)?.let { return it }
                view.findViewById<View>(R.id.continue_card_cover)?.let { return it }
                findCardView(view)?.mainImageView?.let { return it }
            }
        }
        return null
    }

    private fun findCardView(group: ViewGroup): ImageCardView? {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is ImageCardView) return child
            if (child is ViewGroup) {
                findCardView(child)?.let { return it }
            }
        }
        return null
    }

    private fun showLiveSportsSearch() {
        val matches = latestLiveMatches
        if (matches.isEmpty()) {
            AlertDialog.Builder(requireContext())
                .setTitle("Live Sports")
                .setMessage("No live streams available")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val input = EditText(requireContext()).apply {
            hint = "Team, league, or match"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setPadding(32, 18, 32, 18)
        }

        AlertDialog.Builder(requireContext())
            .setTitle("Search Live Sports")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Search") { _, _ ->
                showLiveSportsResults(input.text?.toString().orEmpty())
            }
            .show()
    }

    private fun showLiveSportsResults(query: String) {
        val cleanQuery = query.trim()
        val results = if (cleanQuery.isBlank()) {
            latestLiveMatches
        } else {
            latestLiveMatches.filter { match ->
                listOfNotNull(match.title, match.studio, match.description)
                    .any { it.contains(cleanQuery, ignoreCase = true) }
            }
        }

        if (results.isEmpty()) {
            AlertDialog.Builder(requireContext())
                .setTitle("Live Sports")
                .setMessage("No matching live streams")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        AlertDialog.Builder(requireContext())
            .setTitle(if (cleanQuery.isBlank()) "Live Sports" else "Results for \"$cleanQuery\"")
            .setItems(results.map { buildLiveResultLabel(it) }.toTypedArray()) { _, index ->
                startLivePlayback(results[index])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildLiveResultLabel(match: Movie): String {
        return listOfNotNull(
            match.title?.takeIf { it.isNotBlank() },
            match.studio?.takeIf { it.isNotBlank() }
        ).joinToString("  |  ").ifBlank { "Live Sports" }
    }

    private fun startLivePlayback(match: Movie) {
        val intent = Intent(context!!, PlaybackActivity::class.java)
        intent.putExtra(DetailsActivity.MOVIE, match)
        startActivity(intent)
    }

    private inner class ItemViewSelectedListener : OnItemViewSelectedListener {
        override fun onItemSelected(
            itemViewHolder: Presenter.ViewHolder?, item: Any?,
            rowViewHolder: RowPresenter.ViewHolder, row: Row
        ) {
            // Featured title/meta live on the card itself.
        }
    }

    private fun promptForTmdbKey() {
        if (keyPromptShown || view == null) return
        keyPromptShown = true
        AlertDialog.Builder(requireContext(), R.style.Theme_MovieMax_AlertDialog)
            .setTitle(R.string.tmdb_key_required_title)
            .setMessage(R.string.tmdb_key_required_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.tmdb_key_open_profile) { _, _ ->
                (activity as? MainActivity)?.openProfile()
            }
            .show()
    }

    private fun showRequestLoading() {
        (activity as? MainActivity)?.showLoadingShimmer(MainActivity.LoadingShimmer.HOME)
    }

    private fun hideRequestLoading() {
        (activity as? MainActivity)?.hideLoadingShimmer()
        view?.post {
            rowsSupportFragment?.verticalGridView?.requestFocus()
        }
    }

    companion object {
        private const val FRAGMENT_TAG = "MainFragment"
        private const val STATE_HAS_LOADED_ROWS = "state_has_loaded_rows"
        private val NUM_COLS = 15
    }
}
