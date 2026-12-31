package com.vgt.moviemax.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.fragment.app.FragmentActivity

/**
 * Shell with top nav. Home uses [MainFragment]; Movies/Shows use [CategoryBrowseFragment].
 */
class MainActivity : FragmentActivity(),
    CategoryBrowseFragment.Host,
    MyListFragment.Host,
    ProfileFragment.Host,
    SportsFragment.Host {

    private var mainFragment: MainFragment? = null
    private var moviesFragment: CategoryBrowseFragment? = null
    private var showsFragment: CategoryBrowseFragment? = null
    private var sportsFragment: SportsFragment? = null
    private var myListFragment: MyListFragment? = null
    private var profileFragment: ProfileFragment? = null
    private var activeCategoryFragment: CategoryBrowseFragment? = null
    private var activeTab: NavTab = NavTab.HOME
    private var navTabs: List<View> = emptyList()

    private enum class NavTab { HOME, SHOWS, MOVIES, SPORTS, MY_LIST, PROFILE }

    private lateinit var filterBar: View
    private lateinit var filterYear: TextView
    private lateinit var filterGenre: TextView
    private lateinit var filterCountry: TextView
    private lateinit var filterSummary: TextView
    private lateinit var requestLoadingOverlay: View
    private var shimmerHome: com.facebook.shimmer.ShimmerFrameLayout? = null
    private var shimmerCategory: com.facebook.shimmer.ShimmerFrameLayout? = null

    enum class LoadingShimmer { HOME, CATEGORY }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_MovieMax)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        filterBar = findViewById(R.id.category_filter_bar)
        filterYear = findViewById(R.id.filter_year)
        filterGenre = findViewById(R.id.filter_genre)
        filterCountry = findViewById(R.id.filter_country)
        filterSummary = findViewById(R.id.filter_active_summary)
        requestLoadingOverlay = findViewById(R.id.request_loading_overlay)
        shimmerHome = findViewById(R.id.shimmer_home)
        shimmerCategory = findViewById(R.id.shimmer_category)

        setupTopNavActions()
        setupFilterBar()

        if (savedInstanceState == null) {
            mainFragment = MainFragment()
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, mainFragment!!, TAG_HOME)
                .commitNow()
        } else {
            mainFragment = supportFragmentManager.findFragmentByTag(TAG_HOME) as? MainFragment
            moviesFragment = supportFragmentManager.findFragmentByTag(TAG_MOVIES) as? CategoryBrowseFragment
            showsFragment = supportFragmentManager.findFragmentByTag(TAG_SHOWS) as? CategoryBrowseFragment
            sportsFragment = supportFragmentManager.findFragmentByTag(TAG_SPORTS) as? SportsFragment
            myListFragment = supportFragmentManager.findFragmentByTag(TAG_MY_LIST) as? MyListFragment
            profileFragment = supportFragmentManager.findFragmentByTag(TAG_PROFILE) as? ProfileFragment
            activeCategoryFragment = listOfNotNull(moviesFragment, showsFragment)
                .firstOrNull { !it.isHidden }
            activeTab = when {
                myListFragment?.isHidden == false -> NavTab.MY_LIST
                profileFragment?.isHidden == false -> NavTab.PROFILE
                sportsFragment?.isHidden == false -> NavTab.SPORTS
                activeCategoryFragment === showsFragment -> NavTab.SHOWS
                activeCategoryFragment === moviesFragment -> NavTab.MOVIES
                else -> NavTab.HOME
            }
            applyDecorForActiveTab()
            selectNavTab(findViewById(selectedNavId()))
        }
    }

    override fun onResume() {
        super.onResume()
        applyDecorForActiveTab()
        when (activeTab) {
            NavTab.MOVIES, NavTab.SHOWS -> {
                activeCategoryFragment
                    ?.takeIf { it.isAdded && !it.isHidden }
                    ?.requestGridFocus()
            }
            NavTab.SPORTS -> {
                sportsFragment?.takeIf { it.isAdded && !it.isHidden }?.requestGridFocus()
            }
            NavTab.MY_LIST -> {
                myListFragment?.takeIf { it.isAdded && !it.isHidden }?.requestGridFocus()
            }
            else -> Unit
        }
    }

    fun isHomeTabActive(): Boolean = activeTab == NavTab.HOME

    fun selectedNavId(): Int = when (activeTab) {
        NavTab.HOME -> R.id.nav_home
        NavTab.SHOWS -> R.id.nav_shows
        NavTab.MOVIES -> R.id.nav_movies
        NavTab.SPORTS -> R.id.nav_sports
        NavTab.MY_LIST -> R.id.nav_my_list
        NavTab.PROFILE -> R.id.nav_profile
    }

    private fun applyDecorForActiveTab() {
        when (activeTab) {
            NavTab.HOME -> setBrowseDecorMode(BrowseDecorMode.HOME)
            NavTab.MOVIES, NavTab.SHOWS -> setBrowseDecorMode(BrowseDecorMode.CATEGORY)
            NavTab.SPORTS, NavTab.MY_LIST, NavTab.PROFILE -> setBrowseDecorMode(BrowseDecorMode.LIST)
        }
    }

    private fun ensureSportsFragment(): SportsFragment {
        sportsFragment?.let { return it }
        return SportsFragment().also { fragment ->
            sportsFragment = fragment
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, fragment, TAG_SPORTS)
                .hide(fragment)
                .commitNow()
        }
    }

    private fun ensureMyListFragment(): MyListFragment {
        myListFragment?.let { return it }
        return MyListFragment().also { fragment ->
            myListFragment = fragment
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, fragment, TAG_MY_LIST)
                .hide(fragment)
                .commitNow()
        }
    }

    private fun ensureProfileFragment(): ProfileFragment {
        profileFragment?.let { return it }
        return ProfileFragment().also { fragment ->
            profileFragment = fragment
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, fragment, TAG_PROFILE)
                .hide(fragment)
                .commitNow()
        }
    }

    private fun hideAllBrowseFragments(transaction: androidx.fragment.app.FragmentTransaction) {
        mainFragment?.let { transaction.hide(it) }
        moviesFragment?.let { transaction.hide(it) }
        showsFragment?.let { transaction.hide(it) }
        sportsFragment?.let { transaction.hide(it) }
        myListFragment?.let { transaction.hide(it) }
        profileFragment?.let { transaction.hide(it) }
    }

    override fun onMyListGridReady(fragment: MyListFragment) {
        if (activeTab == NavTab.MY_LIST) {
            bindMyListFocus()
        }
    }

    override fun onProfileReady(fragment: ProfileFragment) {
        if (activeTab == NavTab.PROFILE) {
            bindProfileFocus()
        }
    }

    override fun onSportsGridReady(fragment: SportsFragment) {
        if (activeTab == NavTab.SPORTS) {
            bindSportsFocus()
        }
    }

    private fun ensureMoviesFragment(): CategoryBrowseFragment {
        moviesFragment?.let { return it }
        return CategoryBrowseFragment.newInstance(
            CategoryBrowseFragment.CHANNEL_MOVIES,
            getString(R.string.nav_movies),
        ).also { fragment ->
            moviesFragment = fragment
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, fragment, TAG_MOVIES)
                .hide(fragment)
                .commitNow()
        }
    }

    private fun ensureShowsFragment(): CategoryBrowseFragment {
        showsFragment?.let { return it }
        return CategoryBrowseFragment.newInstance(
            CategoryBrowseFragment.CHANNEL_SHOWS,
            getString(R.string.nav_shows),
        ).also { fragment ->
            showsFragment = fragment
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, fragment, TAG_SHOWS)
                .hide(fragment)
                .commitNow()
        }
    }

    fun onHomeRowsReady(fragment: MainFragment) {
        mainFragment = fragment
        if (activeTab == NavTab.HOME) {
            bindHomeFocus()
        }
    }

    override fun onCategoryFiltersChanged(year: String?, genre: String?, country: String?) {
        filterYear.text = year?.let { getString(R.string.filter_year_value, it) }
            ?: getString(R.string.filter_year)
        filterGenre.text = genre?.let { getString(R.string.filter_genre_value, it) }
            ?: getString(R.string.filter_genre)
        filterCountry.text = country?.let { getString(R.string.filter_country_value, it) }
            ?: getString(R.string.filter_country)

        val active = listOfNotNull(
            year?.let { getString(R.string.filter_summary_year, it) },
            genre?.let { getString(R.string.filter_summary_genre, it) },
            country?.let { getString(R.string.filter_summary_country, it) },
        )
        filterSummary.text = active.joinToString("  •  ")
    }

    override fun onCategoryGridReady(fragment: CategoryBrowseFragment) {
        if (fragment === activeCategoryFragment) {
            bindCategoryFocus()
        }
    }

    override fun showCategoryLoadingShimmer() {
        showLoadingShimmer(LoadingShimmer.CATEGORY)
    }

    override fun hideCategoryLoadingShimmer() {
        hideLoadingShimmer()
    }

    override fun showSportsLoadingShimmer() {
        showLoadingShimmer(LoadingShimmer.CATEGORY)
    }

    override fun hideSportsLoadingShimmer() {
        hideLoadingShimmer()
    }

    override fun showMyListLoadingShimmer() {
        showLoadingShimmer(LoadingShimmer.CATEGORY)
    }

    override fun hideMyListLoadingShimmer() {
        hideLoadingShimmer()
    }

    private fun navItemIds(): List<Int> = listOf(
        R.id.nav_home,
        R.id.nav_shows,
        R.id.nav_movies,
        R.id.nav_sports,
        R.id.nav_my_list,
        R.id.nav_search,
        R.id.nav_profile,
    )

    private fun bindNavDownFocus(contentId: Int) {
        navItemIds().forEach { navId ->
            findViewById<View>(navId)?.nextFocusDownId = contentId
        }
    }

    private fun bindMyListFocus() {
        bindNavDownFocus(R.id.my_list_grid)
        findViewById<View>(R.id.my_list_grid)?.nextFocusUpId = R.id.nav_my_list
    }

    private fun bindSportsFocus() {
        bindNavDownFocus(R.id.sports_grid)
        findViewById<View>(R.id.sports_grid)?.nextFocusUpId = R.id.nav_sports
    }

    private fun bindProfileFocus() {
        val firstActionId = if (!TmdbBrowseClient.isConfigured()) {
            R.id.profile_tmdb_key_action
        } else {
            R.id.profile_primary_action
        }
        bindNavDownFocus(firstActionId)
        val primary = findViewById<View>(R.id.profile_primary_action)
        val tmdbAction = findViewById<View>(R.id.profile_tmdb_key_action)
        val grid = findViewById<View>(R.id.profile_continue_grid)
        primary?.nextFocusUpId = R.id.nav_profile
        primary?.nextFocusDownId = R.id.profile_tmdb_key_action
        tmdbAction?.nextFocusUpId = if (firstActionId == R.id.profile_tmdb_key_action) {
            R.id.nav_profile
        } else {
            R.id.profile_primary_action
        }
        tmdbAction?.nextFocusDownId = R.id.profile_continue_grid
        grid?.nextFocusUpId = R.id.profile_tmdb_key_action
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (SearchActivity.isAssistantKey(keyCode)) {
            startActivity(
                Intent(this, SearchActivity::class.java)
                    .putExtra(SearchActivity.EXTRA_START_VOICE, true),
            )
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (supportFragmentManager.findFragmentByTag(FILTER_PICKER_TAG) != null) {
            super.onBackPressed()
            return
        }
        if (activeTab != NavTab.HOME) {
            showHome()
        } else {
            super.onBackPressed()
        }
    }

    private fun setupFilterBar() {
        filterYear.setOnClickListener {
            activeCategoryFragment?.showFilterPicker(CategoryBrowseFragment.FilterType.YEAR)
        }
        filterGenre.setOnClickListener {
            activeCategoryFragment?.showFilterPicker(CategoryBrowseFragment.FilterType.GENRE)
        }
        filterCountry.setOnClickListener {
            activeCategoryFragment?.showFilterPicker(CategoryBrowseFragment.FilterType.COUNTRY)
        }
        listOf(filterYear, filterGenre, filterCountry).forEach { chip ->
            chip.nextFocusUpId = R.id.nav_movies
        }
    }

    private fun setupTopNavActions() {
        val home = findViewById<View>(R.id.nav_home)
        val shows = findViewById<View>(R.id.nav_shows)
        val movies = findViewById<View>(R.id.nav_movies)
        val sports = findViewById<View>(R.id.nav_sports)
        val myList = findViewById<View>(R.id.nav_my_list)
        val search = findViewById<View>(R.id.nav_search)
        val profile = findViewById<View>(R.id.nav_profile)

        navTabs = listOf(home, shows, movies, sports, myList, profile)
        selectNavTab(home)

        home.setOnClickListener { showHome() }
        shows.setOnClickListener { showCategory(ensureShowsFragment(), shows) }
        movies.setOnClickListener { showCategory(ensureMoviesFragment(), movies) }
        sports.setOnClickListener { showSports() }
        myList.setOnClickListener { showMyList() }
        search.setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }
        profile.setOnClickListener { showProfile() }
    }

    private fun showHome() {
        selectNavTab(findViewById(R.id.nav_home))
        activeCategoryFragment = null
        activeTab = NavTab.HOME
        setBrowseDecorMode(BrowseDecorMode.HOME)
        supportFragmentManager.beginTransaction().apply {
            hideAllBrowseFragments(this)
            mainFragment?.let { show(it) }
        }.commit()
        mainFragment?.scrollToRowTitle(ROW_FEATURED)
        bindHomeFocus()
        mainFragment?.requestRowsFocus()
    }

    private fun showSports() {
        selectNavTab(findViewById(R.id.nav_sports))
        activeCategoryFragment = null
        activeTab = NavTab.SPORTS
        val fragment = ensureSportsFragment()
        setBrowseDecorMode(BrowseDecorMode.LIST)
        supportFragmentManager.beginTransaction().apply {
            hideAllBrowseFragments(this)
            show(fragment)
        }.commit()
        bindSportsFocus()
        fragment.requestGridFocus()
    }

    private fun showMyList() {
        selectNavTab(findViewById(R.id.nav_my_list))
        activeCategoryFragment = null
        activeTab = NavTab.MY_LIST
        val fragment = ensureMyListFragment()
        setBrowseDecorMode(BrowseDecorMode.LIST)
        supportFragmentManager.beginTransaction().apply {
            hideAllBrowseFragments(this)
            show(fragment)
        }.commit()
        bindMyListFocus()
        fragment.requestGridFocus()
    }

    fun openProfile() {
        showProfile()
    }

    private fun showProfile() {
        selectNavTab(findViewById(R.id.nav_profile))
        activeCategoryFragment = null
        activeTab = NavTab.PROFILE
        val fragment = ensureProfileFragment()
        setBrowseDecorMode(BrowseDecorMode.LIST)
        supportFragmentManager.beginTransaction().apply {
            hideAllBrowseFragments(this)
            show(fragment)
        }.commit()
        bindProfileFocus()
        fragment.requestContentFocus()
    }

    private fun showCategory(fragment: CategoryBrowseFragment?, tab: View) {
        if (fragment == null) return
        selectNavTab(tab)
        activeCategoryFragment = fragment
        activeTab = when (fragment) {
            moviesFragment -> NavTab.MOVIES
            showsFragment -> NavTab.SHOWS
            else -> NavTab.HOME
        }
        setBrowseDecorMode(BrowseDecorMode.CATEGORY)
        supportFragmentManager.beginTransaction().apply {
            hideAllBrowseFragments(this)
            if (fragment === moviesFragment) showsFragment?.let { hide(it) }
            if (fragment === showsFragment) moviesFragment?.let { hide(it) }
            show(fragment)
        }.commit()
        bindCategoryFocus()
        fragment.requestGridFocus()
    }

    private enum class BrowseDecorMode { HOME, CATEGORY, LIST }

    private fun setBrowseDecorMode(mode: BrowseDecorMode) {
        filterBar.visibility = if (mode == BrowseDecorMode.CATEGORY) View.VISIBLE else View.GONE
    }

    private fun bindHomeFocus() {
        bindNavDownFocus(R.id.home_rows_grid)
        mainFragment?.configureRowsFocusUp(R.id.nav_home)
    }

    private fun bindCategoryFocus() {
        val navId = when (activeCategoryFragment) {
            moviesFragment -> R.id.nav_movies
            showsFragment -> R.id.nav_shows
            else -> R.id.nav_home
        }
        bindNavDownFocus(R.id.filter_year)
        listOf(filterYear, filterGenre, filterCountry).forEach { chip ->
            chip.isFocusable = true
            chip.isFocusableInTouchMode = true
            chip.nextFocusUpId = navId
            // Avoid parking focus on the grid container (no visible card ring).
            chip.nextFocusDownId = View.NO_ID
            chip.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    activeCategoryFragment?.focusGridFromFilters() == true
                } else {
                    false
                }
            }
        }
        filterYear.nextFocusRightId = R.id.filter_genre
        filterGenre.nextFocusLeftId = R.id.filter_year
        filterGenre.nextFocusRightId = R.id.filter_country
        filterCountry.nextFocusLeftId = R.id.filter_genre
        findViewById<View>(R.id.category_grid)?.nextFocusUpId = R.id.filter_year
    }

    fun focusCategoryFilters() {
        filterYear.requestFocus()
        activeCategoryFragment?.scrollGridToTop()
    }

    fun showLoadingShimmer(mode: LoadingShimmer) {
        val home = shimmerHome
        val category = shimmerCategory
        when (mode) {
            LoadingShimmer.HOME -> {
                category?.stopShimmer()
                category?.visibility = View.GONE
                home?.visibility = View.VISIBLE
                home?.startShimmer()
                // Block interaction while home rows load.
                requestLoadingOverlay.isClickable = true
                requestLoadingOverlay.isFocusable = true
                requestLoadingOverlay.setBackgroundResource(R.color.default_background)
            }
            LoadingShimmer.CATEGORY -> {
                home?.stopShimmer()
                home?.visibility = View.GONE
                category?.visibility = View.VISIBLE
                category?.startShimmer()
                // Keep Year/Genre/Country usable above the grid shimmer.
                requestLoadingOverlay.isClickable = false
                requestLoadingOverlay.isFocusable = false
                requestLoadingOverlay.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
        }
        requestLoadingOverlay.visibility = View.VISIBLE
        requestLoadingOverlay.bringToFront()
        findViewById<View>(R.id.home_top_nav)?.bringToFront()
        if (mode == LoadingShimmer.CATEGORY && filterBar.visibility == View.VISIBLE) {
            filterBar.bringToFront()
        }
    }

    fun hideLoadingShimmer() {
        shimmerHome?.stopShimmer()
        shimmerCategory?.stopShimmer()
        shimmerHome?.visibility = View.GONE
        shimmerCategory?.visibility = View.GONE
        requestLoadingOverlay.isClickable = true
        requestLoadingOverlay.isFocusable = true
        requestLoadingOverlay.setBackgroundResource(R.color.default_background)
        requestLoadingOverlay.visibility = View.GONE
    }

    private fun selectNavTab(selected: View) {
        navTabs.forEach { tab ->
            tab.isSelected = tab === selected
        }
    }

    companion object {
        private const val TAG_HOME = "home"
        private const val TAG_MOVIES = "movies"
        private const val TAG_SHOWS = "shows"
        private const val TAG_SPORTS = "sports"
        private const val TAG_MY_LIST = "my_list"
        private const val TAG_PROFILE = "profile"
        private const val FILTER_PICKER_TAG = "FilterPickerFragment"

        const val ROW_FEATURED = "Today's Top Picks for You"
    }
}
