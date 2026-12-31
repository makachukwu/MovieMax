package com.vgt.moviemax.tv

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityOptionsCompat
import androidx.fragment.app.Fragment
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.Presenter
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Netflix-style detail page with hero backdrop, play/continue/restart, More Episodes, and More Like This.
 */
class VideoDetailsFragment : Fragment(), EpisodePickerFragment.Host {

    private var currentMovie: Movie? = null
    private var latestHistory: Movie? = null
    private var isLoadingMovie = false
    private var isLoadingTrailer = false
    private var isInMyList = false
    private val relatedItems = mutableListOf<Movie>()
    private var relatedGridAdapter: RelatedGridAdapter? = null

    private var backdropView: ImageView? = null
    private var playButton: View? = null
    private var playLabel: TextView? = null
    private var restartButton: View? = null
    private var secondaryActions: View? = null
    private var trailerButton: View? = null
    private var moreEpisodesButton: View? = null
    private var moreLikeThisButton: View? = null
    private var relatedPanel: View? = null
    private var relatedGrid: RecyclerView? = null
    private var overlayContainer: View? = null
    private var detailContentColumn: View? = null
    private var hasPlayedEnterStagger = false
    private var isRefreshingDetails = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentMovie = requireActivity().intent.getSerializableExtra(DetailsActivity.MOVIE) as? Movie
        if (currentMovie == null) {
            requireActivity().finish()
        } else {
            latestHistory = currentMovie?.takeIf { it.watchProgressSeconds > 0 }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? = inflater.inflate(R.layout.fragment_video_details, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        backdropView = view.findViewById(R.id.detail_backdrop)
        playButton = view.findViewById(R.id.detail_play_button)
        playLabel = view.findViewById(R.id.detail_play_label)
        restartButton = view.findViewById(R.id.detail_restart_button)
        secondaryActions = view.findViewById(R.id.detail_secondary_actions)
        trailerButton = view.findViewById(R.id.detail_trailer_button)
        moreEpisodesButton = view.findViewById(R.id.detail_menu_more_episodes)
        moreLikeThisButton = view.findViewById(R.id.detail_menu_more_like_this)
        relatedPanel = view.findViewById(R.id.detail_related_panel)
        relatedGrid = view.findViewById(R.id.detail_related_grid)
        overlayContainer = view.findViewById(R.id.detail_overlay_container)
        detailContentColumn = view.findViewById(R.id.detail_content_column)

        playButton?.setOnClickListener { currentMovie?.let { playMovie(it, fromStart = false) } }
        restartButton?.setOnClickListener { currentMovie?.let { playMovie(it, fromStart = true) } }
        trailerButton?.setOnClickListener { currentMovie?.let(::playTrailer) }
        moreEpisodesButton?.setOnClickListener { openEpisodePicker() }
        moreLikeThisButton?.setOnClickListener { showRelatedPanel() }
        view.findViewById<View>(R.id.detail_menu_my_list)?.setOnClickListener {
            currentMovie?.let(::toggleMyList)
        }

        setupRelatedGrid(relatedGrid)
        currentMovie?.let { movie ->
            val cached = HomeContentManager.peekCachedDetails(movie)
            if (cached != null) {
                currentMovie = cached
                bindMovie(cached)
            } else {
                bindMovie(movie, awaitingLogo = shouldAwaitLogo(movie))
            }
            loadDetails(movie)
        }
        playButton?.requestFocus()
    }

    private fun shouldAwaitLogo(movie: Movie): Boolean {
        if (!ImageRequests.displayLogoUrl(movie.logoUrl).isNullOrBlank()) return false
        return movie.tmdbId != null ||
            movie.subjectId?.startsWith("tmdb:", ignoreCase = true) == true
    }

    private fun maybePlayEnterStagger() {
        if (hasPlayedEnterStagger || view == null) return
        playEnterStagger()
    }

    private fun setupRelatedGrid(grid: RecyclerView?) {
        if (grid == null) return
        val columns = resources.getInteger(R.integer.detail_related_columns)
        grid.layoutManager = GridLayoutManager(requireContext(), columns)
        relatedGridAdapter = RelatedGridAdapter().also { grid.adapter = it }
        grid.isFocusable = true
    }

    private fun bindTvActivation(view: View, onActivate: () -> Unit) {
        view.setOnClickListener { onActivate() }
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_UP &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                onActivate()
                true
            } else {
                false
            }
        }
    }

    private fun loadDetails(movie: Movie) {
        val cachedDetails = HomeContentManager.peekCachedDetails(movie)
        if (cachedDetails != null) {
            currentMovie = cachedDetails
            bindMovie(cachedDetails)
            HomeContentManager.peekCachedMoreLikeThis(cachedDetails)?.let(::applyRelatedItems)
        }

        // Detail hero is already bound from the browse card — refresh in the background
        // without covering the page in a splash-style overlay.
        // Details / history / My List run in parallel so the page isn't blocked on serial awaits.
        if (cachedDetails == null) {
            setRefreshingVisual(true)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val appContext = requireContext().applicationContext
                coroutineScope {
                    val detailsDeferred = async { HomeContentManager.fetchDetails(movie) }
                    val historyDeferred = async {
                        LocalContentStore.fetchLatestHistory(appContext, movie)
                    }
                    val myListDeferred = async {
                        LocalContentStore.isInMyList(appContext, movie)
                    }

                    val detailedMovie = detailsDeferred.await() ?: return@coroutineScope
                    currentMovie = detailedMovie
                    bindMovie(detailedMovie)
                    loadMoreLikeThis(detailedMovie)

                    latestHistory = historyDeferred.await()
                    isInMyList = myListDeferred.await()
                    if (view != null && currentMovie?.subjectId == detailedMovie.subjectId) {
                        playLabel?.text = playActionLabel(detailedMovie)
                        updateRestartVisibility(detailedMovie)
                        bindMetaRow(detailedMovie)
                        bindFocusChain(
                            isSeries = detailedMovie.isSeries,
                            hasTrailer = !detailedMovie.trailerUrl.isNullOrBlank(),
                            hasRestart = hasContinueProgress(detailedMovie),
                        )
                    }
                }
            } catch (_: Exception) {
                // Keep the already-bound browse metadata on failure.
            } finally {
                setRefreshingVisual(false)
                finalizeTitleIfNeeded()
            }
        }
    }

    private fun finalizeTitleIfNeeded() {
        val movie = currentMovie ?: return
        if (view == null) return
        val titleView = view?.findViewById<TextView>(R.id.detail_title)
        val logoView = view?.findViewById<ImageView>(R.id.detail_logo)
        val titleHidden = titleView?.visibility != View.VISIBLE
        val logoVisible = logoView?.visibility == View.VISIBLE
        if (titleHidden && !logoVisible) {
            bindLogo(movie)
        } else {
            maybePlayEnterStagger()
        }
    }

    private fun playEnterStagger() {
        if (hasPlayedEnterStagger) return
        hasPlayedEnterStagger = true
        val root = view ?: return
        val staggerIds = listOf(
            R.id.detail_series_badge,
            R.id.detail_logo,
            R.id.detail_title,
            R.id.detail_meta_row,
            R.id.detail_rating_line,
            R.id.detail_description,
            R.id.detail_cast,
            R.id.detail_genres,
            R.id.detail_play_button,
            R.id.detail_secondary_actions,
            R.id.detail_menu_more_like_this,
            R.id.detail_menu_my_list,
        )
        val interpolator = DecelerateInterpolator()
        staggerIds.forEachIndexed { index, id ->
            val target = root.findViewById<View>(id) ?: return@forEachIndexed
            if (target.visibility != View.VISIBLE) return@forEachIndexed
            target.alpha = 0f
            target.translationY = 18f
            target.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(40L * index)
                .setDuration(280L)
                .setInterpolator(interpolator)
                .start()
        }
    }

    private fun setRefreshingVisual(refreshing: Boolean) {
        isRefreshingDetails = refreshing
        val column = detailContentColumn ?: return
        column.animate().cancel()
        column.animate()
            .alpha(if (refreshing) 0.82f else 1f)
            .setDuration(180L)
            .start()
    }

    private fun applyRelatedItems(items: List<Movie>) {
        relatedItems.clear()
        relatedItems.addAll(items)
        relatedGridAdapter?.notifyDataSetChanged()
    }

    private fun bindMovie(movie: Movie, awaitingLogo: Boolean = false) {
        view ?: return
        loadBackdrop(movie)
        view?.findViewById<TextView>(R.id.detail_title)?.text = movie.displayTitle()
        if (awaitingLogo) {
            view?.findViewById<TextView>(R.id.detail_title)?.visibility = View.GONE
            view?.findViewById<ImageView>(R.id.detail_logo)?.visibility = View.INVISIBLE
        } else {
            bindLogo(movie)
        }
        val plot = listOfNotNull(
            movie.tagline?.trim()?.takeIf { it.isNotEmpty() },
            movie.description?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString("\n\n")
        view?.findViewById<TextView>(R.id.detail_description)?.text = plot

        val seriesBadge = view?.findViewById<TextView>(R.id.detail_series_badge)
        val seasonsText = view?.findViewById<TextView>(R.id.detail_seasons)
        if (movie.isSeries) {
            seriesBadge?.visibility = View.VISIBLE
            seasonsText?.visibility = View.VISIBLE
            val totalEps = movie.seasons.sumOf { it.episodeCount }.takeIf { it > 0 }
            seasonsText?.text = when {
                totalEps == 1 -> getString(R.string.detail_seasons_chip_single)
                totalEps != null -> getString(R.string.detail_seasons_chip_format, totalEps)
                else -> getString(R.string.detail_seasons_format, movie.seasonCount)
            }
        } else {
            seriesBadge?.visibility = View.GONE
            seasonsText?.visibility = View.GONE
        }

        bindMetaRow(movie)
        bindCastAndGenres(movie)
        playLabel?.text = playActionLabel(movie)
        val hasTrailer = !movie.trailerUrl.isNullOrBlank()
        val hasRestart = hasContinueProgress(movie)
        updateRestartVisibility(movie)
        updateSecondaryActions(isSeries = movie.isSeries, hasTrailer = hasTrailer)
        view?.findViewById<TextView>(R.id.detail_my_list_label)?.text =
            if (isInMyList) getString(R.string.detail_remove_my_list)
            else getString(R.string.detail_add_my_list)
        bindFocusChain(movie.isSeries, hasTrailer, hasRestart)
    }

    private fun bindMetaRow(movie: Movie) {
        val matchView = view?.findViewById<TextView>(R.id.detail_match)
        val yearView = view?.findViewById<TextView>(R.id.detail_year)
        val ratingLine = view?.findViewById<TextView>(R.id.detail_rating_line)

        val rating = movie.rating
        if (rating != null && rating > 0) {
            val matchPercent = (rating * 10).toInt().coerceIn(1, 99)
            matchView?.text = getString(R.string.detail_match_format, matchPercent)
            matchView?.visibility = View.VISIBLE
            ratingLine?.text = getString(R.string.detail_imdb_format, rating)
        } else {
            matchView?.visibility = View.GONE
            ratingLine?.text = movie.countryName.orEmpty()
        }

        yearView?.text = movie.releaseDate?.take(4).orEmpty()
        yearView?.visibility = if (yearView?.text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun bindCastAndGenres(movie: Movie) {
        val castView = view?.findViewById<TextView>(R.id.detail_cast)
        val genresView = view?.findViewById<TextView>(R.id.detail_genres)
        val cast = movie.castNames.take(5).joinToString(", ")
        val genres = when {
            movie.genres.isNotEmpty() -> movie.genres.joinToString(", ")
            !movie.studio.isNullOrBlank() -> movie.studio
            else -> ""
        }
        if (cast.isNotBlank()) {
            castView?.text = getString(R.string.detail_cast_format, cast)
            castView?.visibility = View.VISIBLE
        } else {
            castView?.visibility = View.GONE
        }
        if (!genres.isNullOrBlank()) {
            genresView?.text = getString(R.string.detail_genres_format, genres)
            genresView?.visibility = View.VISIBLE
        } else {
            genresView?.visibility = View.GONE
        }
    }

    private fun bindFocusChain(isSeries: Boolean, hasTrailer: Boolean, hasRestart: Boolean) {
        val afterPrimary = when {
            hasTrailer -> R.id.detail_trailer_button
            isSeries -> R.id.detail_menu_more_episodes
            else -> R.id.detail_menu_more_like_this
        }
        playButton?.nextFocusDownId = afterPrimary
        playButton?.nextFocusRightId =
            if (hasRestart) R.id.detail_restart_button else View.NO_ID

        if (hasRestart) {
            restartButton?.nextFocusLeftId = R.id.detail_play_button
            restartButton?.nextFocusUpId = R.id.detail_play_button
            restartButton?.nextFocusDownId = afterPrimary
        }

        if (hasTrailer) {
            trailerButton?.nextFocusUpId = R.id.detail_play_button
            trailerButton?.nextFocusRightId =
                if (isSeries) R.id.detail_menu_more_episodes else View.NO_ID
            trailerButton?.nextFocusDownId = R.id.detail_menu_more_like_this
        }
        if (isSeries) {
            moreEpisodesButton?.nextFocusLeftId =
                if (hasTrailer) R.id.detail_trailer_button else View.NO_ID
            moreEpisodesButton?.nextFocusUpId = R.id.detail_play_button
            moreEpisodesButton?.nextFocusDownId = R.id.detail_menu_more_like_this
            (moreEpisodesButton?.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { params ->
                params.marginStart = if (hasTrailer) {
                    (10 * resources.displayMetrics.density).toInt()
                } else {
                    0
                }
                moreEpisodesButton?.layoutParams = params
            }
        }

        val beforeLikeThis = when {
            isSeries -> R.id.detail_menu_more_episodes
            hasTrailer -> R.id.detail_trailer_button
            else -> R.id.detail_play_button
        }
        moreLikeThisButton?.nextFocusUpId = beforeLikeThis
        moreLikeThisButton?.nextFocusRightId = R.id.detail_menu_my_list
        view?.findViewById<View>(R.id.detail_menu_my_list)?.nextFocusLeftId =
            R.id.detail_menu_more_like_this
        view?.findViewById<View>(R.id.detail_menu_my_list)?.nextFocusUpId = beforeLikeThis
    }

    private fun updateSecondaryActions(isSeries: Boolean, hasTrailer: Boolean) {
        trailerButton?.visibility = if (hasTrailer) View.VISIBLE else View.GONE
        moreEpisodesButton?.visibility = if (isSeries) View.VISIBLE else View.GONE
        secondaryActions?.visibility =
            if (hasTrailer || isSeries) View.VISIBLE else View.GONE
    }

    private fun hasContinueProgress(movie: Movie): Boolean {
        val history = latestHistory?.takeIf { it.subjectId == movie.subjectId && it.isResumable }
            ?: movie.takeIf { it.isResumable }
        return history != null
    }

    private fun updateRestartVisibility(movie: Movie) {
        restartButton?.visibility =
            if (hasContinueProgress(movie)) View.VISIBLE else View.GONE
    }

    private fun loadBackdrop(movie: Movie) {
        val target = backdropView ?: return
        loadBackdropAt(ImageRequests.backdropCandidates(movie), 0, target)
    }

    private fun bindLogo(movie: Movie) {
        ImageRequests.bindTitleLogo(
            this,
            movie.logoUrl,
            view?.findViewById(R.id.detail_logo),
            view?.findViewById(R.id.detail_title),
            onResolved = { maybePlayEnterStagger() },
        )
    }

    private fun loadBackdropAt(urls: List<String>, index: Int, target: ImageView) {
        if (!isAdded) return
        if (index >= urls.size) {
            target.setImageResource(R.drawable.default_background)
            return
        }
        val model = ImageRequests.glideModel(urls[index]) ?: run {
            loadBackdropAt(urls, index + 1, target)
            return
        }
        Glide.with(this)
            .load(model)
            .centerCrop()
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .listener(object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    targetView: Target<Drawable>,
                    isFirstResource: Boolean,
                ): Boolean {
                    loadBackdropAt(urls, index + 1, target)
                    return true
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    targetView: Target<Drawable>,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean = false
            })
            .into(target)
    }

    private fun playActionLabel(movie: Movie): String {
        val history = latestHistory?.takeIf { it.subjectId == movie.subjectId && it.isResumable }
            ?: movie.takeIf { it.isResumable }
        if (movie.isSeries) {
            if (history != null) {
                val season = history.currentSeason.takeIf { it > 0 } ?: 1
                val episode = history.currentEpisode.takeIf { it > 0 } ?: 1
                return getString(R.string.detail_continue_season_episode, season, episode)
            }
            val firstSeason = movie.seasons.firstOrNull()?.season ?: movie.firstSeason ?: 1
            return getString(R.string.detail_play_season_episode, firstSeason, 1)
        }
        return if (history != null) {
            getString(R.string.detail_continue)
        } else {
            getString(R.string.play_movie)
        }
    }

    private fun resolvePlayTarget(movie: Movie): Pair<Int, Int>? {
        if (!movie.isSeries) return null
        val history = latestHistory?.takeIf { it.subjectId == movie.subjectId && it.isResumable }
        val season = history?.currentSeason?.takeIf { it > 0 }
            ?: movie.seasons.firstOrNull()?.season
            ?: movie.firstSeason
            ?: 1
        val episode = history?.currentEpisode?.takeIf { it > 0 } ?: 1
        return season to episode
    }

    private fun openEpisodePicker() {
        val movie = currentMovie ?: return
        if (!movie.isSeries) return
        val (season, episode) = resolvePlayTarget(movie) ?: (1 to 1)
        val picker = EpisodePickerFragment.newInstance(movie, season, episode)
        childFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.fade_in, R.anim.fade_out)
            .replace(R.id.detail_overlay_container, picker)
            .commit()
        overlayContainer?.apply {
            alpha = 0f
            visibility = View.VISIBLE
            animate().alpha(1f).setDuration(220L).start()
        }
    }

    fun handleBackPress(): Boolean {
        if (relatedPanel?.visibility == View.VISIBLE) {
            closeRelatedPanel()
            return true
        }
        if (overlayContainer?.visibility != View.VISIBLE) return false
        closeEpisodePicker()
        return true
    }

    private fun closeEpisodePicker() {
        childFragmentManager.findFragmentById(R.id.detail_overlay_container)?.let { fragment ->
            childFragmentManager.beginTransaction()
                .setCustomAnimations(0, R.anim.fade_out)
                .remove(fragment)
                .commit()
        }
        overlayContainer?.animate()
            ?.alpha(0f)
            ?.setDuration(180L)
            ?.withEndAction {
                overlayContainer?.visibility = View.GONE
                overlayContainer?.alpha = 1f
            }
            ?.start()
        moreEpisodesButton?.requestFocus()
    }

    private fun showRelatedPanel() {
        if (relatedItems.isEmpty()) {
            return
        }
        relatedPanel?.apply {
            alpha = 0f
            translationX = 40f
            visibility = View.VISIBLE
            animate().alpha(1f).translationX(0f).setDuration(240L).start()
        }
        moreLikeThisButton?.nextFocusRightId = R.id.detail_related_grid
        relatedGrid?.post {
            relatedGrid?.requestFocus()
            relatedGrid?.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
    }

    private fun closeRelatedPanel() {
        relatedPanel?.animate()
            ?.alpha(0f)
            ?.translationX(40f)
            ?.setDuration(180L)
            ?.withEndAction {
                relatedPanel?.visibility = View.GONE
                relatedPanel?.alpha = 1f
                relatedPanel?.translationX = 0f
            }
            ?.start()
        moreLikeThisButton?.nextFocusRightId = View.NO_ID
        moreLikeThisButton?.requestFocus()
    }

    override fun onEpisodePicked(season: Int, episode: Int) {
        closeEpisodePicker()
        currentMovie?.let { playEpisode(it, season, episode, fromStart = true) }
    }

    override fun onEpisodeMetadataUpdated(movie: Movie) {
        if (currentMovie?.subjectId != null &&
            currentMovie?.subjectId != movie.subjectId
        ) {
            return
        }
        currentMovie = movie
    }

    override fun onTrailerPicked() {
        closeEpisodePicker()
        currentMovie?.let(::playTrailer)
    }

    override fun onEpisodePickerClosed() {
        closeEpisodePicker()
    }

    private fun openRelatedDetail(related: Movie, cardView: View?) {
        val imageView = cardView?.findViewById(R.id.shelf_card_cover)
            ?: findCardImageView(cardView)?.mainImageView
        val intent = Intent(requireContext(), DetailsActivity::class.java)
        intent.putExtra(DetailsActivity.MOVIE, related)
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

    private fun loadMoreLikeThis(movie: Movie) {
        viewLifecycleOwner.lifecycleScope.launch {
            val items = HomeContentManager.fetchMoreLikeThis(movie)
            if (currentMovie?.subjectId != movie.subjectId &&
                currentMovie?.detailPath != movie.detailPath
            ) {
                return@launch
            }
            applyRelatedItems(items)
        }
    }

    private fun playMovie(movie: Movie, fromStart: Boolean = false) {
        if (movie.isSeries) {
            val (season, episode) = resolvePlayTarget(movie) ?: (1 to 1)
            playEpisode(movie, season, episode, fromStart = fromStart)
            return
        }

        if (!movie.videoUrl.isNullOrBlank()) {
            startPlayback(movie.forPlayback(fromStart = fromStart))
            return
        }

        if (isLoadingMovie) {
            return
        }

        isLoadingMovie = true
        setPlayBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val detailedMovie = if (movie.subjectType == null || movie.firstSeason == null) {
                    HomeContentManager.fetchDetails(movie) ?: movie
                } else {
                    movie
                }
                currentMovie = detailedMovie
                val playableMovie = HomeContentManager.fetchPlayableMovie(requireContext(), detailedMovie)
                if (playableMovie == null || playableMovie.videoUrl.isNullOrBlank()) {
                    handlePlayableFailure(playableMovie, "Video unavailable")
                    return@launch
                }
                currentMovie = playableMovie
                startPlayback(playableMovie.forPlayback(fromStart = fromStart))
            } finally {
                isLoadingMovie = false
                setPlayBusy(false)
            }
        }
    }

    private fun playEpisode(movie: Movie, season: Int, episode: Int, fromStart: Boolean = false) {
        if (isLoadingMovie) {
            return
        }

        isLoadingMovie = true
        setPlayBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val detailedMovie = if (movie.seasons.isEmpty()) {
                    HomeContentManager.fetchDetails(movie) ?: movie
                } else {
                    movie
                }
                val episodeCount = detailedMovie.seasons
                    .firstOrNull { it.season == season }
                    ?.episodeCount

                val playableMovie = HomeContentManager.fetchPlayableMovie(
                    requireContext(),
                    detailedMovie.copy(
                        videoUrl = null,
                        currentSeason = season,
                        currentEpisode = episode,
                        currentSeasonEpisodeCount = episodeCount,
                        videoSources = arrayListOf(),
                        captions = arrayListOf()
                    )
                )

                if (playableMovie == null || playableMovie.videoUrl.isNullOrBlank()) {
                    handlePlayableFailure(playableMovie, "Episode unavailable")
                    return@launch
                }

                currentMovie = playableMovie
                startPlayback(playableMovie.forPlayback(fromStart = fromStart, season = season, episode = episode))
            } finally {
                isLoadingMovie = false
                setPlayBusy(false)
            }
        }
    }

    private fun toggleMyList(movie: Movie) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val success = if (isInMyList) {
                    LocalContentStore.removeFromMyList(requireContext(), movie)
                } else {
                    LocalContentStore.addToMyList(requireContext(), movie)
                }
                if (success) {
                    isInMyList = !isInMyList
                    bindMovie(currentMovie ?: movie)
                } else {
                    Toast.makeText(requireContext(), "My List update failed", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                Toast.makeText(requireContext(), "My List update failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun playTrailer(movie: Movie) {
        val trailerUrl = movie.trailerUrl
        if (!trailerUrl.isNullOrBlank()) {
            startTrailerPlayback(movie, trailerUrl)
            return
        }

        if (isLoadingTrailer) {
            return
        }

        isLoadingTrailer = true
        setPlayBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val detailedMovie = HomeContentManager.fetchDetails(movie)
                if (detailedMovie == null) {
                    Toast.makeText(requireContext(), "Trailer unavailable", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                currentMovie = detailedMovie
                bindMovie(detailedMovie)
                loadMoreLikeThis(detailedMovie)
                val loadedTrailerUrl = detailedMovie.trailerUrl
                if (loadedTrailerUrl.isNullOrBlank()) {
                    Toast.makeText(requireContext(), "Trailer unavailable", Toast.LENGTH_SHORT).show()
                } else {
                    startTrailerPlayback(detailedMovie, loadedTrailerUrl)
                }
            } finally {
                isLoadingTrailer = false
                setPlayBusy(false)
            }
        }
    }

    private fun startTrailerPlayback(movie: Movie, trailerUrl: String) {
        if (TrailerUrls.isYouTube(trailerUrl)) {
            val intent = Intent(requireContext(), TrailerActivity::class.java)
            intent.putExtra(TrailerActivity.EXTRA_URL, trailerUrl)
            intent.putExtra(TrailerActivity.EXTRA_TITLE, movie.displayTitle())
            startActivity(intent)
            return
        }
        startPlayback(
            movie.copy(
                videoUrl = trailerUrl,
                streamHeaders = null,
                videoSources = arrayListOf(),
                captions = arrayListOf()
            )
        )
    }

    private fun startPlayback(movie: Movie) {
        val intent = Intent(requireContext(), PlaybackActivity::class.java)
        intent.putExtra(DetailsActivity.MOVIE, movie)
        startActivity(intent)
    }

    private fun Movie.forPlayback(
        fromStart: Boolean,
        season: Int? = null,
        episode: Int? = null,
    ): Movie {
        if (fromStart) {
            return copy(watchProgressSeconds = 0, watchDurationSeconds = 0, lastWatchedAt = null)
        }
        return withLatestResume(season, episode)
    }

    private fun Movie.withLatestResume(season: Int? = null, episode: Int? = null): Movie {
        val history = latestHistory?.takeIf { it.subjectId == subjectId && it.isResumable }
            ?: takeIf { isResumable }
            ?: return this
        val sameEpisode = (subjectType ?: 1) == 1 ||
            (history.currentSeason == (season ?: currentSeason) &&
                history.currentEpisode == (episode ?: currentEpisode))
        if (!sameEpisode) return this
        return copy(
            watchProgressSeconds = history.watchProgressSeconds,
            watchDurationSeconds = history.watchDurationSeconds,
            lastWatchedAt = history.lastWatchedAt
        )
    }

    private fun setPlayBusy(busy: Boolean) {
        playButton?.isEnabled = !busy
        playButton?.alpha = if (busy) 0.7f else 1f
        restartButton?.isEnabled = !busy
        restartButton?.alpha = if (busy) 0.7f else 1f
        trailerButton?.isEnabled = !busy
        trailerButton?.alpha = if (busy) 0.7f else 1f
        if (busy) {
            playLabel?.text = getString(R.string.loading_video)
        } else {
            currentMovie?.let {
                playLabel?.text = playActionLabel(it)
                updateRestartVisibility(it)
            }
        }
    }

    private fun handlePlayableFailure(playableMovie: Movie?, unavailableMessage: String) {
        Toast.makeText(requireContext(), unavailableMessage, Toast.LENGTH_SHORT).show()
    }

    private fun findCardImageView(view: View?): ImageCardView? {
        if (view == null) return null
        if (view is ImageCardView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findCardImageView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private inner class RelatedGridAdapter : RecyclerView.Adapter<RelatedGridAdapter.RelatedViewHolder>() {
        private val cardPresenter = ShelfCardPresenter()

        override fun getItemCount(): Int = relatedItems.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RelatedViewHolder {
            val presenterHolder = cardPresenter.onCreateViewHolder(parent)
            return RelatedViewHolder(presenterHolder)
        }

        override fun onBindViewHolder(holder: RelatedViewHolder, position: Int) {
            val movie = relatedItems[position]
            cardPresenter.onBindViewHolder(holder.presenterHolder, movie)
            bindTvActivation(holder.presenterHolder.view) {
                openRelatedDetail(movie, holder.presenterHolder.view)
            }
        }

        override fun onViewRecycled(holder: RelatedViewHolder) {
            cardPresenter.onUnbindViewHolder(holder.presenterHolder)
        }

        inner class RelatedViewHolder(val presenterHolder: Presenter.ViewHolder) :
            RecyclerView.ViewHolder(presenterHolder.view)
    }
}
