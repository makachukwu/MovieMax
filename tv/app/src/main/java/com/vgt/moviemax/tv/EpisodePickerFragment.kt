package com.vgt.moviemax.tv

import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Netflix-style season list (left) + episode list (right), like The Crown episode browser.
 */
class EpisodePickerFragment : Fragment() {

    interface Host {
        fun onEpisodePicked(season: Int, episode: Int)
        fun onTrailerPicked()
        fun onEpisodePickerClosed()
        fun onEpisodeMetadataUpdated(movie: Movie) {}
    }

    private var movie: Movie? = null
    private var resumeSeason: Int = 0
    private var resumeEpisode: Int = 0
    private var selectedSeason: MovieSeason? = null
    private var seasonList: RecyclerView? = null
    private var episodeList: RecyclerView? = null
    private var seasonHeader: TextView? = null
    private var seasonMeta: TextView? = null
    private val seasonAdapter = SeasonAdapter()
    private val episodeAdapter = EpisodeAdapter()
    private var enrichJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        movie = arguments?.getSerializable(ARG_MOVIE) as? Movie
        resumeSeason = arguments?.getInt(ARG_RESUME_SEASON) ?: 0
        resumeEpisode = arguments?.getInt(ARG_RESUME_EPISODE) ?: 0
        selectedSeason = movie?.seasons?.firstOrNull { it.season == resumeSeason }
            ?: movie?.seasons?.firstOrNull()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? = inflater.inflate(R.layout.fragment_episode_picker, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val show = movie ?: run {
            closePicker()
            return
        }

        view.findViewById<TextView>(R.id.episode_picker_title)?.text = show.displayTitle()
        ImageRequests.bindTitleLogo(
            this,
            show.logoUrl,
            view.findViewById(R.id.episode_picker_logo),
            view.findViewById(R.id.episode_picker_title),
        )
        seasonHeader = view.findViewById(R.id.episode_picker_season_header)
        seasonMeta = view.findViewById(R.id.episode_picker_season_meta)

        seasonList = view.findViewById<RecyclerView>(R.id.episode_picker_seasons)?.also { list ->
            list.layoutManager = LinearLayoutManager(requireContext())
            list.adapter = seasonAdapter
            list.configureForTvDpadScroll(prefetchRows = 6)
        }
        episodeList = view.findViewById<RecyclerView>(R.id.episode_picker_episodes)?.also { list ->
            list.layoutManager = LinearLayoutManager(requireContext())
            list.adapter = episodeAdapter
            list.configureForTvDpadScroll(prefetchRows = 8)
        }

        bindSeasons(show)
        bindEpisodes(show, selectedSeason ?: show.seasons.firstOrNull() ?: return)

        seasonList?.post {
            seasonList?.requestFocus()
            val index = show.seasons.indexOfFirst { it.season == selectedSeason?.season }
                .takeIf { it >= 0 } ?: 0
            seasonList?.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
        }
    }

    private fun bindSeasons(show: Movie) {
        val items = show.seasons.map { season ->
            SeasonRowItem(season, season.season == selectedSeason?.season)
        }.toMutableList()
        if (!show.trailerUrl.isNullOrBlank()) {
            items.add(SeasonRowItem.trailers())
        }
        seasonAdapter.submit(items)
    }

    private fun bindEpisodes(show: Movie, season: MovieSeason) {
        selectedSeason = season
        seasonHeader?.text = getString(R.string.detail_season_format, season.season)
        seasonMeta?.text = if (season.episodeCount == 1) {
            getString(R.string.detail_episode_count_single)
        } else {
            getString(R.string.detail_episode_count_format, season.episodeCount)
        }

        submitEpisodeRows(show, season)

        seasonAdapter.updateSelection(season.season)
        episodeList?.post {
            val resumeIndex = (resumeEpisode - 1).coerceAtLeast(0)
                .takeIf { season.season == resumeSeason && resumeEpisode > 0 } ?: 0
            val target = resumeIndex.coerceAtMost((season.episodeCount - 1).coerceAtLeast(0))
            episodeList?.scrollToPosition(target)
        }

        maybeEnrichSeason(show, season)
    }

    private fun submitEpisodeRows(show: Movie, season: MovieSeason) {
        val fallbackThumb = show.backgroundImageUrl ?: show.cardImageUrl
        val episodes = (1..season.episodeCount).map { episode ->
            val info = season.episode(episode)
            EpisodeRowItem(
                season = season.season,
                episode = episode,
                title = info?.name,
                thumbUrl = info?.stillUrl ?: fallbackThumb,
                description = info?.overview ?: show.description,
                isResumeTarget = season.season == resumeSeason && episode == resumeEpisode,
            )
        }
        episodeAdapter.submit(episodes)
    }

    private fun maybeEnrichSeason(show: Movie, season: MovieSeason) {
        val needsMeta = season.episodes.none {
            !it.name.isNullOrBlank() || !it.stillUrl.isNullOrBlank() || !it.overview.isNullOrBlank()
        }
        if (!needsMeta) return
        enrichJob?.cancel()
        enrichJob = viewLifecycleOwner.lifecycleScope.launch {
            val enriched = HomeContentManager.enrichSeasonEpisodes(show, season.season)
            if (!isAdded || selectedSeason?.season != season.season) return@launch
            movie = enriched
            (parentFragment as? Host)?.onEpisodeMetadataUpdated(enriched)
            val updatedSeason = enriched.seasons.firstOrNull { it.season == season.season } ?: return@launch
            selectedSeason = updatedSeason
            bindSeasons(enriched)
            submitEpisodeRows(enriched, updatedSeason)
        }
    }

    private fun onSeasonClicked(item: SeasonRowItem) {
        if (item.isTrailers) {
            (parentFragment as? Host)?.onTrailerPicked()
            return
        }
        val season = item.season ?: return
        val show = movie ?: return
        bindEpisodes(show, season)
        episodeList?.post {
            episodeList?.requestFocus()
            episodeList?.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
    }

    private fun onEpisodeClicked(item: EpisodeRowItem) {
        (parentFragment as? Host)?.onEpisodePicked(item.season, item.episode)
    }

    private fun closePicker() {
        (parentFragment as? Host)?.onEpisodePickerClosed()
    }

    private fun focusSelectedSeasonRow() {
        val list = seasonList ?: return
        val index = seasonAdapter.indexOfSelectedSeason(selectedSeason?.season)
        list.scrollToPosition(index)
        list.post {
            list.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
        }
    }

    private fun focusEpisodeRow(preferredIndex: Int = 0) {
        val list = episodeList ?: return
        val index = preferredIndex.coerceIn(0, (episodeAdapter.itemCount - 1).coerceAtLeast(0))
        list.scrollToPosition(index)
        list.post {
            list.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
        }
    }

    private fun bindEpisodeRowKeys(view: View, row: EpisodeRowItem) {
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setOnClickListener { onEpisodeClicked(row) }
        view.setOnKeyListener { _, keyCode, event ->
            when {
                event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> {
                    focusSelectedSeasonRow()
                    true
                }
                event.action == KeyEvent.ACTION_UP &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) -> {
                    onEpisodeClicked(row)
                    true
                }
                else -> false
            }
        }
    }

    private fun bindSeasonRowKeys(view: View, row: SeasonRowItem) {
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setOnClickListener { onSeasonClicked(row) }
        view.setOnKeyListener { _, keyCode, event ->
            when {
                event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val resumeIndex = (resumeEpisode - 1).coerceAtLeast(0)
                        .takeIf { row.season?.season == resumeSeason && resumeEpisode > 0 } ?: 0
                    focusEpisodeRow(resumeIndex)
                    true
                }
                event.action == KeyEvent.ACTION_UP &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) -> {
                    onSeasonClicked(row)
                    true
                }
                else -> false
            }
        }
    }

    private inner class SeasonAdapter : RecyclerView.Adapter<SeasonAdapter.SeasonViewHolder>() {
        private val items = mutableListOf<SeasonRowItem>()

        fun submit(rows: List<SeasonRowItem>) {
            items.clear()
            items.addAll(rows)
            notifyDataSetChanged()
        }

        fun updateSelection(activeSeason: Int) {
            for (index in items.indices) {
                val item = items[index]
                if (item.isTrailers) continue
                val season = item.season ?: continue
                val selected = season.season == activeSeason
                if (item.isSelected == selected) continue
                items[index] = item.copy(isSelected = selected)
                notifyItemChanged(index)
            }
        }

        fun indexOfSelectedSeason(seasonNumber: Int?): Int {
            if (seasonNumber == null) return 0
            return items.indexOfFirst { !it.isTrailers && it.season?.season == seasonNumber }
                .takeIf { it >= 0 } ?: 0
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SeasonViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_season_picker_row, parent, false)
            return SeasonViewHolder(view)
        }

        override fun onBindViewHolder(holder: SeasonViewHolder, position: Int) {
            holder.bind(items[position])
        }

        inner class SeasonViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            private val title = view.findViewById<TextView>(R.id.season_row_title)
            private val count = view.findViewById<TextView>(R.id.season_row_count)

            fun bind(row: SeasonRowItem) {
                itemView.isSelected = row.isSelected
                title.text = if (row.isTrailers) {
                    getString(R.string.detail_trailers_more)
                } else {
                    getString(R.string.detail_season_format, row.season?.season ?: 0)
                }
                count.text = when {
                    row.isTrailers -> ""
                    row.season?.episodeCount == 1 -> getString(R.string.detail_episode_count_single)
                    else -> getString(R.string.detail_episode_count_format, row.season?.episodeCount ?: 0)
                }
                bindSeasonRowKeys(itemView, row)
            }
        }
    }

    private inner class EpisodeAdapter : RecyclerView.Adapter<EpisodeAdapter.EpisodeViewHolder>() {
        private val items = mutableListOf<EpisodeRowItem>()

        fun submit(rows: List<EpisodeRowItem>) {
            items.clear()
            items.addAll(rows)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EpisodeViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_episode_picker_row, parent, false)
            view.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                v.animate()
                    .scaleX(if (hasFocus) 1.02f else 1f)
                    .scaleY(if (hasFocus) 1.02f else 1f)
                    .setDuration(140L)
                    .start()
            }
            return EpisodeViewHolder(view)
        }

        override fun onBindViewHolder(holder: EpisodeViewHolder, position: Int) {
            holder.bind(items[position])
        }

        inner class EpisodeViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            private val badge = view.findViewById<TextView>(R.id.episode_row_badge)
            private val title = view.findViewById<TextView>(R.id.episode_row_title)
            private val description = view.findViewById<TextView>(R.id.episode_row_description)
            private val thumb = view.findViewById<ImageView>(R.id.episode_row_thumb)

            fun bind(row: EpisodeRowItem) {
                itemView.isSelected = row.isResumeTarget
                badge.text = getString(R.string.detail_episode_badge_format, row.season, row.episode)
                title.text = row.title?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.detail_episode_title_format, row.episode)
                description.text = row.description?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.detail_episode_title_format, row.episode)
                Glide.with(itemView)
                    .load(ImageRequests.glideModel(row.thumbUrl) ?: row.thumbUrl)
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .placeholder(R.drawable.movie)
                    .error(R.drawable.movie)
                    .into(thumb)
                bindEpisodeRowKeys(itemView, row)
            }
        }
    }

    private data class SeasonRowItem(
        val season: MovieSeason?,
        val isSelected: Boolean,
        val isTrailers: Boolean = false,
    ) {
        companion object {
            fun trailers() = SeasonRowItem(season = null, isSelected = false, isTrailers = true)
        }
    }

    private data class EpisodeRowItem(
        val season: Int,
        val episode: Int,
        val title: String?,
        val thumbUrl: String?,
        val description: String?,
        val isResumeTarget: Boolean,
    )

    companion object {
        private const val ARG_MOVIE = "movie"
        private const val ARG_RESUME_SEASON = "resume_season"
        private const val ARG_RESUME_EPISODE = "resume_episode"

        fun newInstance(movie: Movie, resumeSeason: Int, resumeEpisode: Int): EpisodePickerFragment {
            return EpisodePickerFragment().apply {
                arguments = Bundle().apply {
                    putSerializable(ARG_MOVIE, movie)
                    putInt(ARG_RESUME_SEASON, resumeSeason)
                    putInt(ARG_RESUME_EPISODE, resumeEpisode)
                }
            }
        }
    }
}
