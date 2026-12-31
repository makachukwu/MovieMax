package com.vgt.moviemax.tv

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.tvprovider.media.tv.PreviewChannel
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MovieMaxHomeChannelPublisher {
    private const val TAG = "MovieMaxHomeChannel"
    private const val PREFS_NAME = "moviemax_home_channel"
    private const val KEY_PICKS_CHANNEL_ID = "picks_channel_id"
    private const val KEY_LIVE_SPORTS_CHANNEL_ID = "live_sports_channel_id"
    private const val KEY_CONTINUE_WATCHING_CHANNEL_ID = "continue_watching_channel_id"
    private const val PICKS_CHANNEL_INTERNAL_ID = "moviemax_picks"
    private const val PICKS_CHANNEL_NAME = "MovieMax Picks"
    private const val PICKS_CHANNEL_DESCRIPTION = "Movies and shows trending on MovieMax"
    private const val LIVE_SPORTS_CHANNEL_INTERNAL_ID = "moviemax_live_sports"
    private const val LIVE_SPORTS_CHANNEL_NAME = "Live Sports"
    private const val LIVE_SPORTS_CHANNEL_DESCRIPTION = "Live matches streaming now"
    private const val CONTINUE_WATCHING_CHANNEL_INTERNAL_ID = "moviemax_continue_watching"
    private const val CONTINUE_WATCHING_CHANNEL_NAME = "Continue Watching"
    private const val CONTINUE_WATCHING_CHANNEL_DESCRIPTION = "Resume MovieMax movies and shows"
    private const val MAX_PROGRAMS = 24
    private const val MAX_LIVE_PROGRAMS = 100

    suspend fun publishFromHomeResponse(context: Context, homeResponse: HomeResponse) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val movies = extractMovies(homeResponse)
        if (movies.isEmpty()) return

        withContext(Dispatchers.IO) {
            try {
                val appContext = context.applicationContext
                val helper = PreviewChannelHelper(appContext)
                val channelId = findOrCreateChannel(
                    appContext,
                    helper,
                    KEY_PICKS_CHANNEL_ID,
                    PICKS_CHANNEL_INTERNAL_ID,
                    PICKS_CHANNEL_NAME,
                    PICKS_CHANNEL_DESCRIPTION
                )
                if (channelId <= 0L) return@withContext

                appContext.contentResolver.delete(
                    TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
                    null,
                    null
                )

                movies.forEachIndexed { index, movie ->
                    publishProgram(appContext, helper, channelId, movie, index)
                }
                Log.i(TAG, "Published ${movies.size} programs to channel $channelId")
            } catch (e: Exception) {
                Log.w(TAG, "Unable to publish Android TV home channel", e)
            }
        }
    }

    suspend fun publishLiveSports(context: Context, liveMatches: List<Movie>) {
        val publishableMatches = liveMatches
            .filter { it.isLiveStream && !it.videoUrl.isNullOrBlank() && !it.cardImageUrl.isNullOrBlank() }
            .take(MAX_LIVE_PROGRAMS)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || publishableMatches.isEmpty()) return

        withContext(Dispatchers.IO) {
            try {
                val appContext = context.applicationContext
                val helper = PreviewChannelHelper(appContext)
                val channelId = findOrCreateChannel(
                    appContext,
                    helper,
                    KEY_LIVE_SPORTS_CHANNEL_ID,
                    LIVE_SPORTS_CHANNEL_INTERNAL_ID,
                    LIVE_SPORTS_CHANNEL_NAME,
                    LIVE_SPORTS_CHANNEL_DESCRIPTION
                )
                if (channelId <= 0L) return@withContext

                appContext.contentResolver.delete(
                    TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
                    null,
                    null
                )

                publishableMatches.forEachIndexed { index, match ->
                    publishLiveProgram(appContext, helper, channelId, match, index)
                }
                Log.i(TAG, "Published ${publishableMatches.size} live programs to channel $channelId")
            } catch (e: Exception) {
                Log.w(TAG, "Unable to publish Android TV live sports channel", e)
            }
        }
    }

    suspend fun publishContinueWatching(context: Context, continueWatching: List<Movie>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val publishableItems = continueWatching
            .filter { (!it.subjectId.isNullOrBlank() || !it.detailPath.isNullOrBlank()) && !it.cardImageUrl.isNullOrBlank() }
            .take(MAX_PROGRAMS)
        if (publishableItems.isEmpty()) {
            clearContinueWatching(context)
            return
        }

        withContext(Dispatchers.IO) {
            try {
                val appContext = context.applicationContext
                val helper = PreviewChannelHelper(appContext)
                val channelId = findOrCreateChannel(
                    appContext,
                    helper,
                    KEY_CONTINUE_WATCHING_CHANNEL_ID,
                    CONTINUE_WATCHING_CHANNEL_INTERNAL_ID,
                    CONTINUE_WATCHING_CHANNEL_NAME,
                    CONTINUE_WATCHING_CHANNEL_DESCRIPTION
                )
                if (channelId <= 0L) return@withContext

                appContext.contentResolver.delete(
                    TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
                    null,
                    null
                )

                publishableItems.forEachIndexed { index, movie ->
                    publishContinueWatchingProgram(appContext, helper, channelId, movie, index)
                }
                Log.i(TAG, "Published ${publishableItems.size} continue watching programs to channel $channelId")
            } catch (e: Exception) {
                Log.w(TAG, "Unable to publish Android TV continue watching channel", e)
            }
        }
    }

    suspend fun clearContinueWatching(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        withContext(Dispatchers.IO) {
            try {
                val appContext = context.applicationContext
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val channelId = prefs.getLong(KEY_CONTINUE_WATCHING_CHANNEL_ID, -1L)
                if (channelId <= 0L) return@withContext
                appContext.contentResolver.delete(
                    TvContractCompat.buildPreviewProgramsUriForChannel(channelId),
                    null,
                    null
                )
            } catch (e: Exception) {
                Log.w(TAG, "Unable to clear Android TV continue watching channel", e)
            }
        }
    }

    private fun extractMovies(homeResponse: HomeResponse): List<Movie> {
        return homeResponse.operatingList
            ?.flatMap { item ->
                when (item.type) {
                    "BANNER" -> item.banner?.items
                        ?.map { HomeContentManager.mapBannerToMovie(it) }
                        .orEmpty()
                    "SUBJECTS_MOVIE", "APPOINTMENT_LIST" -> item.subjects
                        ?.map { HomeContentManager.mapToMovie(it) }
                        .orEmpty()
                    else -> emptyList()
                }
            }
            ?.filter { (!it.subjectId.isNullOrBlank() || !it.detailPath.isNullOrBlank()) && !it.cardImageUrl.isNullOrBlank() }
            ?.distinctBy { it.detailPath ?: it.subjectId ?: it.title }
            ?.take(MAX_PROGRAMS)
            .orEmpty()
    }

    private fun findOrCreateChannel(
        context: Context,
        helper: PreviewChannelHelper,
        prefsKey: String,
        internalProviderId: String,
        name: String,
        description: String
    ): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedChannelId = prefs.getLong(prefsKey, -1L)
        if (storedChannelId > 0L && helper.getPreviewChannel(storedChannelId) != null) {
            return storedChannelId
        }

        val existingChannel = helper.getAllChannels()
            .firstOrNull { it.internalProviderId == internalProviderId }
        if (existingChannel != null) {
            prefs.edit().putLong(prefsKey, existingChannel.id).apply()
            return existingChannel.id
        }

        val appIntent = Intent(context, MainActivity::class.java)
        val channelLogo = BitmapFactory.decodeResource(
            context.resources,
            R.drawable.tvicon
        )
        val channel = PreviewChannel.Builder()
            .setDisplayName(name)
            .setDescription(description)
            .setInternalProviderId(internalProviderId)
            .setAppLinkIntent(appIntent)
            .setLogo(channelLogo)
            .build()

        val channelId = helper.publishDefaultChannel(channel)
        prefs.edit().putLong(prefsKey, channelId).apply()
        return channelId
    }

    private fun publishProgram(
        context: Context,
        helper: PreviewChannelHelper,
        channelId: Long,
        movie: Movie,
        index: Int
    ) {
        val imageUri = movie.cardImageUrl
            ?.takeIf { it.isNotBlank() }
            ?.let(Uri::parse)
            ?: return

        val program = PreviewProgram.Builder()
            .setChannelId(channelId)
            .setType(TvContractCompat.PreviewPrograms.TYPE_MOVIE)
            .setTitle(movie.title.orEmpty())
            .setDescription(movie.description?.takeIf { it.isNotBlank() } ?: movie.studio.orEmpty())
            .setPosterArtUri(imageUri)
            .setIntentUri(Uri.parse(buildDetailsIntent(context, movie).toUri(Intent.URI_INTENT_SCHEME)))
            .setInternalProviderId(movie.detailPath ?: movie.subjectId ?: movie.id.toString())
            .setWeight(MAX_PROGRAMS - index)
            .apply {
                movie.durationSeconds
                    ?.takeIf { it > 0 }
                    ?.let { setDurationMillis((it * 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
                movie.releaseDate?.takeIf { it.isNotBlank() }?.let { setReleaseDate(it) }
                movie.studio?.takeIf { it.isNotBlank() }?.let { setGenre(it) }
                movie.rating?.takeIf { it > 0 }?.let { setReviewRating(it.toString()) }
            }
            .build()

        helper.publishPreviewProgram(program)
    }

    private fun publishLiveProgram(
        context: Context,
        helper: PreviewChannelHelper,
        channelId: Long,
        match: Movie,
        index: Int
    ) {
        val imageUri = match.cardImageUrl
            ?.takeIf { it.isNotBlank() }
            ?.let(Uri::parse)
            ?: return

        val program = PreviewProgram.Builder()
            .setChannelId(channelId)
            .setType(TvContractCompat.PreviewPrograms.TYPE_EVENT)
            .setTitle(match.title.orEmpty())
            .setDescription(match.description?.takeIf { it.isNotBlank() } ?: "Live Sports")
            .setPosterArtUri(imageUri)
            .setIntentUri(Uri.parse(buildPlaybackIntent(context, match).toUri(Intent.URI_INTENT_SCHEME)))
            .setInternalProviderId("live_${match.id}")
            .setWeight(MAX_LIVE_PROGRAMS - index)
            .apply {
                match.studio?.takeIf { it.isNotBlank() }?.let { setGenre(it) }
            }
            .build()

        helper.publishPreviewProgram(program)
    }

    private fun publishContinueWatchingProgram(
        context: Context,
        helper: PreviewChannelHelper,
        channelId: Long,
        movie: Movie,
        index: Int
    ) {
        val imageUri = movie.cardImageUrl
            ?.takeIf { it.isNotBlank() }
            ?.let(Uri::parse)
            ?: return

        val progressText = buildProgressText(movie)
        val program = PreviewProgram.Builder()
            .setChannelId(channelId)
            .setType(TvContractCompat.PreviewPrograms.TYPE_MOVIE)
            .setTitle(movie.title.orEmpty())
            .setDescription(progressText.ifBlank {
                movie.description?.takeIf { it.isNotBlank() } ?: movie.studio.orEmpty()
            })
            .setPosterArtUri(imageUri)
            .setIntentUri(Uri.parse(buildDetailsIntent(context, movie).toUri(Intent.URI_INTENT_SCHEME)))
            .setInternalProviderId("continue_${movie.subjectId ?: movie.detailPath ?: movie.id}_${movie.currentSeason}_${movie.currentEpisode}")
            .setWeight(MAX_PROGRAMS - index)
            .apply {
                movie.watchDurationSeconds
                    .takeIf { it > 0 }
                    ?.let { setDurationMillis((it * 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
            }
            .build()

        helper.publishPreviewProgram(program)
    }

    fun buildDetailsIntent(context: Context, movie: Movie): Intent {
        val uriBuilder = Uri.Builder()
            .scheme("moviemax")
            .authority("details")
        uriBuilder.appendIfPresent("title", movie.title)
        uriBuilder.appendIfPresent("description", movie.description)
        uriBuilder.appendIfPresent("cardImageUrl", movie.cardImageUrl)
        uriBuilder.appendIfPresent("backgroundImageUrl", movie.backgroundImageUrl)
        uriBuilder.appendIfPresent("studio", movie.studio)
        uriBuilder.appendIfPresent("detailPath", movie.detailPath)
        uriBuilder.appendIfPresent("releaseDate", movie.releaseDate)
        uriBuilder.appendIfPresent("durationSeconds", movie.durationSeconds?.toString())
        uriBuilder.appendIfPresent("rating", movie.rating?.toString())
        uriBuilder.appendIfPresent("countryName", movie.countryName)
        uriBuilder.appendIfPresent("subjectId", movie.subjectId)
        uriBuilder.appendIfPresent("subjectType", movie.subjectType?.toString())
        uriBuilder.appendIfPresent("currentSeason", movie.currentSeason.takeIf { it > 0 }?.toString())
        uriBuilder.appendIfPresent("currentEpisode", movie.currentEpisode.takeIf { it > 0 }?.toString())
        uriBuilder.appendIfPresent("watchProgressSeconds", movie.watchProgressSeconds.takeIf { it > 0 }?.toString())
        uriBuilder.appendIfPresent("watchDurationSeconds", movie.watchDurationSeconds.takeIf { it > 0 }?.toString())

        return Intent(context, DetailsActivity::class.java)
            .setData(uriBuilder.build())
            .putExtra(DetailsActivity.MOVIE, movie)
    }

    fun buildPlaybackIntent(context: Context, movie: Movie): Intent {
        val uriBuilder = Uri.Builder()
            .scheme("moviemax")
            .authority("playback")
        uriBuilder.appendIfPresent("title", movie.title)
        uriBuilder.appendIfPresent("description", movie.description)
        uriBuilder.appendIfPresent("cardImageUrl", movie.cardImageUrl)
        uriBuilder.appendIfPresent("backgroundImageUrl", movie.backgroundImageUrl)
        uriBuilder.appendIfPresent("studio", movie.studio)
        uriBuilder.appendIfPresent("videoUrl", movie.videoUrl)
        uriBuilder.appendIfPresent("referer", movie.streamHeaders?.get("Referer"))
        uriBuilder.appendIfPresent("origin", movie.streamHeaders?.get("Origin"))
        uriBuilder.appendIfPresent("userAgent", movie.streamHeaders?.get("User-Agent"))
        uriBuilder.appendQueryParameter("isLiveStream", movie.isLiveStream.toString())

        return Intent(context, PlaybackActivity::class.java)
            .setData(uriBuilder.build())
            .putExtra(DetailsActivity.MOVIE, movie)
    }

    private fun Uri.Builder.appendIfPresent(key: String, value: String?) {
        if (!value.isNullOrBlank()) appendQueryParameter(key, value)
    }

    private fun buildProgressText(movie: Movie): String {
        val progressMinutes = movie.watchProgressSeconds / 60
        val durationMinutes = movie.watchDurationSeconds / 60
        val episodeText = if ((movie.subjectType ?: 1) != 1 && movie.currentEpisode > 0) {
            "S${movie.currentSeason} E${movie.currentEpisode}  |  "
        } else {
            ""
        }
        return when {
            progressMinutes <= 0 -> ""
            durationMinutes > 0 -> "$episodeText${progressMinutes}m / ${durationMinutes}m"
            else -> "$episodeText${progressMinutes}m"
        }
    }
}
