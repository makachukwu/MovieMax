package com.vgt.moviemax.tv

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder
import androidx.annotation.OptIn
import androidx.leanback.R
import androidx.leanback.media.PlaybackBaseControlGlue
import androidx.leanback.media.PlaybackGlueHost
import androidx.leanback.media.PlayerAdapter
import androidx.leanback.media.SurfaceHolderGlueHost
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

@OptIn(UnstableApi::class)
class HeaderMediaPlayerAdapter(private val context: Context) : PlayerAdapter() {
    private val handler = Handler(Looper.getMainLooper())
    private val trackSelector = DefaultTrackSelector(
        context,
        AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs= */ 2_000,
            /* maxDurationForQualityDecreaseMs= */ 15_000,
            /* minDurationToRetainAfterDiscardMs= */ 15_000,
            /* bandwidthFraction= */ 1.0f,
        ),
    )
    private var playerConfiguredForLive = false
    private lateinit var player: ExoPlayer

    private var surfaceHolderGlueHost: SurfaceHolderGlueHost? = null
    private var initialized = false
    private var mediaSourceUri: Uri? = null
    private var mediaHeaders: Map<String, String>? = null
    private var isLiveStream = false
    private var isHlsSource = false
    private var playOnPrepared = false
    private var subtitleTracks: List<MovieCaption> = emptyList()
    private var pendingSubtitleLanguage: String? = null
    private var pendingSubtitleLabel: String? = null
    private var pendingPreferNonForced = true
    private var textTracksDisabled = false
    private var timedTextListener: ((String?) -> Unit)? = null
    private var bufferingStateListener: ((Boolean) -> Unit)? = null
    private var playbackErrorListener: (() -> Unit)? = null
    private var playbackCompletedListener: (() -> Unit)? = null
    private var playbackStalledListener: (() -> Unit)? = null
    private var queuedNextStartedListener: (() -> Unit)? = null
    private var audioTracksChangedListener: (() -> Unit)? = null
    private var hasQueuedNext = false
    private var hasDisplay = false
    private var currentSurfaceHolder: SurfaceHolder? = null
    private var bufferingStart = false
    private var expectedDurationMs: Long = 0L
    private var observedDurationMs: Long = 0L
    private var lastKnownPositionMs: Long = 0L
    private var lastLiveSnapAtMs: Long = 0L
    /** HLS resume applied after first READY — seeking before segments load hangs CJ on TV. */
    private var pendingResumeMs: Long = 0L
    private var liveBufferingStartedAtMs: Long = 0L
    private var ignoreNextLiveRebuffer: Boolean = false

    private val progressRunnable = object : Runnable {
        override fun run() {
            lastKnownPositionMs = player.currentPosition.coerceAtLeast(0L)
            updateObservedDuration()
            callback?.onCurrentPositionChanged(this@HeaderMediaPlayerAdapter)
            callback?.onBufferedPositionChanged(this@HeaderMediaPlayerAdapter)
            logBufferHealth()
            handler.postDelayed(this, PROGRESS_UPDATE_INTERVAL_MS)
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val wasInitialized = initialized
            val wasBuffering = bufferingStart
            bufferingStart = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                initialized = true
            }
            if (playbackState == Player.STATE_READY && pendingResumeMs > 0L) {
                val target = pendingResumeMs
                pendingResumeMs = 0L
                Log.d(TAG, "Applying deferred HLS resume at ${target}ms")
                player.seekTo(target)
            }
            Log.d(
                TAG,
                "state=${playbackState.nameForLog()} playing=${player.isPlaying} " +
                    "bufferedMs=${player.bufferedPosition - player.currentPosition} initialized=$initialized"
            )

            notifyBufferingStartEnd()
            if (isLiveStream && playbackState == Player.STATE_BUFFERING && wasInitialized) {
                liveBufferingStartedAtMs = SystemClock.elapsedRealtime()
            }
            if (isLiveStream &&
                wasInitialized &&
                wasBuffering &&
                playbackState == Player.STATE_READY &&
                player.playWhenReady
            ) {
                val stalledForMs = if (liveBufferingStartedAtMs > 0L) {
                    SystemClock.elapsedRealtime() - liveBufferingStartedAtMs
                } else {
                    0L
                }
                liveBufferingStartedAtMs = 0L
                if (ignoreNextLiveRebuffer) {
                    ignoreNextLiveRebuffer = false
                } else if (stalledForMs >= LIVE_STALL_SNAP_MS) {
                    snapLiveToEdge("stall ${stalledForMs}ms")
                }
            }
            if (initialized != wasInitialized && (surfaceHolderGlueHost == null || hasDisplay)) {
                callback?.onPreparedStateChanged(this@HeaderMediaPlayerAdapter)
            }
            if (playbackState == Player.STATE_ENDED) {
                callback?.onPlayStateChanged(this@HeaderMediaPlayerAdapter)
                if (hasQueuedNext && player.mediaItemCount > 1) {
                    // Playlist still has a queued episode — ExoPlayer advances via media transition.
                    return
                }
                if (isActuallyFinished()) {
                    callback?.onPlayCompleted(this@HeaderMediaPlayerAdapter)
                    playbackCompletedListener?.invoke()
                } else {
                    Log.w(
                        TAG,
                        "Ignoring premature ENDED at ${player.currentPosition}ms / ${player.duration}ms " +
                            "expected=${expectedDurationMs}ms"
                    )
                    if (!resumeFromCurrentPosition()) {
                        playbackStalledListener?.invoke()
                    }
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
            ) {
                return
            }
            if (player.currentMediaItemIndex <= 0 || !hasQueuedNext) return

            // Drop the finished item so the queued episode becomes index 0.
            while (player.currentMediaItemIndex > 0 && player.mediaItemCount > 1) {
                player.removeMediaItem(0)
            }
            hasQueuedNext = player.mediaItemCount > 1
            mediaSourceUri = mediaItem?.localConfiguration?.uri
            observedDurationMs = 0L
            expectedDurationMs = 0L
            lastKnownPositionMs = 0L
            initialized = true
            callback?.onPlayStateChanged(this@HeaderMediaPlayerAdapter)
            callback?.onCurrentPositionChanged(this@HeaderMediaPlayerAdapter)
            queuedNextStartedListener?.invoke()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            callback?.onCurrentPositionChanged(this@HeaderMediaPlayerAdapter)
            callback?.onBufferedPositionChanged(this@HeaderMediaPlayerAdapter)
            if (isPlaying && isLiveStream) {
                bufferingStart = false
                notifyBufferingStartEnd()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            callback?.onPlayStateChanged(this@HeaderMediaPlayerAdapter)
            callback?.onCurrentPositionChanged(this@HeaderMediaPlayerAdapter)
            callback?.onBufferedPositionChanged(this@HeaderMediaPlayerAdapter)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            callback?.onCurrentPositionChanged(this@HeaderMediaPlayerAdapter)
            callback?.onBufferedPositionChanged(this@HeaderMediaPlayerAdapter)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            callback?.onVideoSizeChanged(
                this@HeaderMediaPlayerAdapter,
                videoSize.width,
                videoSize.height
            )
        }

        override fun onCues(cueGroup: CueGroup) {
            dispatchCues(cueGroup.cues)
        }

        @Deprecated("Deprecated in Java")
        override fun onCues(cues: MutableList<Cue>) {
            dispatchCues(cues)
        }

        override fun onTracksChanged(tracks: Tracks) {
            applyPendingSubtitleSelection()
            audioTracksChangedListener?.invoke()
        }

        override fun onPlayerError(error: PlaybackException) {
            bufferingStart = false
            notifyBufferingStartEnd()
            if (isLiveStream && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                Log.w(TAG, "Behind live window — jumping to live edge")
                lastLiveSnapAtMs = SystemClock.elapsedRealtime()
                ignoreNextLiveRebuffer = true
                liveBufferingStartedAtMs = 0L
                player.seekToDefaultPosition()
                player.prepare()
                player.play()
                return
            }
            Log.e(
                TAG,
                "onPlayerError code=${error.errorCode} name=${error.errorCodeName} " +
                    "msg=${error.message} cause=${error.cause?.javaClass?.simpleName}: ${error.cause?.message}",
                error
            )
            callback?.onError(
                this@HeaderMediaPlayerAdapter,
                error.errorCode,
                error.localizedMessage ?: context.getString(R.string.lb_media_player_error)
            )
            playbackErrorListener?.invoke()
        }
    }

    init {
        player = buildPlayer(forLive = false)
        playerConfiguredForLive = false
    }

    private fun buildPlayer(forLive: Boolean): ExoPlayer {
        val loadControl = if (forLive) {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    LIVE_MIN_BUFFER_MS,
                    LIVE_MAX_BUFFER_MS,
                    LIVE_BUFFER_FOR_PLAYBACK_MS,
                    LIVE_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        } else {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    MIN_BUFFER_MS,
                    MAX_BUFFER_MS,
                    BUFFER_FOR_PLAYBACK_MS,
                    BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                )
                .setBackBuffer(BACK_BUFFER_MS, true)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        }
        return ExoPlayer.Builder(context)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .build()
            .also { exo ->
                exo.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                exo.addListener(listener)
            }
    }

    private fun ensurePlayerMode(forLive: Boolean) {
        if (::player.isInitialized && playerConfiguredForLive == forLive) return
        val holder = currentSurfaceHolder
        if (::player.isInitialized) {
            player.removeListener(listener)
            player.release()
        }
        player = buildPlayer(forLive)
        playerConfiguredForLive = forLive
        if (holder != null) {
            setDisplay(holder)
        }
    }

    fun setDataSource(
        uri: Uri,
        headers: Map<String, String>? = null,
        startPositionMs: Long = 0L,
        playWhenPrepared: Boolean = false,
        isLiveStream: Boolean = false,
        isHlsSource: Boolean = isHlsUri(uri),
        subtitles: List<MovieCaption> = emptyList(),
    ): Boolean {
        if (mediaSourceUri == uri &&
            mediaHeaders == headers &&
            this.isLiveStream == isLiveStream &&
            this.isHlsSource == isHlsSource &&
            subtitleTracks == subtitles
        ) {
            return false
        }
        mediaSourceUri = uri
        mediaHeaders = headers
        this.isLiveStream = isLiveStream
        this.isHlsSource = isHlsSource
        subtitleTracks = subtitles
        observedDurationMs = 0L
        lastLiveSnapAtMs = 0L
        liveBufferingStartedAtMs = 0L
        ignoreNextLiveRebuffer = false
        hasQueuedNext = false
        playOnPrepared = playWhenPrepared
        ensurePlayerMode(forLive = isLiveStream)
        applyTrackSelectionPolicy()
        // Deep HLS seeks before the first segment loads hang on some CDNs (CJ on Mi TV).
        val prepareFromMs = if (isHlsSource && startPositionMs > 5_000L) {
            pendingResumeMs = startPositionMs
            0L
        } else {
            pendingResumeMs = 0L
            startPositionMs.coerceAtLeast(0L)
        }
        prepareMediaForPlaying(uri, headers.orEmpty(), prepareFromMs)
        return true
    }

    fun setPreferredSubtitleLanguage(language: String?) {
        pendingSubtitleLabel = null
        pendingPreferNonForced = true
        if (language.isNullOrBlank()) {
            pendingSubtitleLanguage = null
            textTracksDisabled = true
            trackSelector.setParameters(
                trackSelector.buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT),
            )
            return
        }
        pendingSubtitleLanguage = language
        textTracksDisabled = false
        applyPendingSubtitleSelection()
    }

    fun selectSubtitleTrack(language: String, label: String?, preferNonForced: Boolean = true) {
        pendingSubtitleLanguage = language
        pendingSubtitleLabel = label
        pendingPreferNonForced = preferNonForced
        textTracksDisabled = false
        applyPendingSubtitleSelection()
    }

    fun currentCueText(): String? {
        if (!::player.isInitialized) return null
        return cueText(player.currentCues.cues)
    }

    private fun dispatchCues(cues: List<Cue>) {
        timedTextListener?.invoke(cueText(cues))
    }

    private fun cueText(cues: List<Cue>): String? {
        val text = cues.joinToString("\n") { cue ->
            cue.text?.toString().orEmpty().trim()
        }.trim()
        return text.ifBlank { null }
    }

    private fun applyPendingSubtitleSelection() {
        if (textTracksDisabled) {
            trackSelector.setParameters(
                trackSelector.buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT),
            )
            return
        }
        val language = pendingSubtitleLanguage ?: return
        val label = pendingSubtitleLabel
        val mapped = trackSelector.currentMappedTrackInfo
        if (mapped == null) {
            trackSelector.setParameters(
                preferredTextParameters(language)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false),
            )
            return
        }

        data class SubtitleCandidate(
            val group: androidx.media3.common.TrackGroup,
            val trackIndex: Int,
            val forced: Boolean,
            val exactLabel: Boolean,
        )

        val candidates = mutableListOf<SubtitleCandidate>()
        for (rendererIndex in 0 until mapped.rendererCount) {
            if (mapped.getRendererType(rendererIndex) != C.TRACK_TYPE_TEXT) continue
            val trackGroups = mapped.getTrackGroups(rendererIndex)
            for (groupIndex in 0 until trackGroups.length) {
                val group = trackGroups[groupIndex]
                for (trackIndex in 0 until group.length) {
                    val format = group.getFormat(trackIndex)
                    if (!subtitleTrackMatches(format, language, label)) continue
                    candidates.add(
                        SubtitleCandidate(
                            group = group,
                            trackIndex = trackIndex,
                            forced = isForcedSubtitleFormat(format),
                            exactLabel = !label.isNullOrBlank() &&
                                format.label.equals(label, ignoreCase = true),
                        ),
                    )
                }
            }
        }

        if (candidates.isEmpty()) {
            trackSelector.setParameters(
                preferredTextParameters(language)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT),
            )
            return
        }

        val chosen = candidates.minWithOrNull(
            compareBy<SubtitleCandidate> { if (pendingPreferNonForced && it.forced) 1 else 0 }
                .thenBy { if (it.exactLabel) 0 else 1 },
        ) ?: return

        trackSelector.setParameters(
            preferredTextParameters(language)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .addOverride(TrackSelectionOverride(chosen.group, chosen.trackIndex)),
        )
    }

    private fun preferredTextParameters(language: String): DefaultTrackSelector.Parameters.Builder {
        return trackSelector.buildUponParameters()
            .setPreferredTextLanguage(language)
            .setSelectUndeterminedTextLanguage(true)
            .setIgnoredTextSelectionFlags(0)
    }

    private fun subtitleTrackMatches(
        format: androidx.media3.common.Format,
        language: String,
        label: String?,
    ): Boolean {
        val formatLanguage = format.language.orEmpty()
        val formatLabel = format.label.orEmpty()
        if (!label.isNullOrBlank()) {
            if (formatLabel.equals(label, ignoreCase = true)) return true
            if (formatLabel.contains(label, ignoreCase = true) ||
                (formatLabel.isNotBlank() && label.contains(formatLabel, ignoreCase = true))
            ) {
                return true
            }
        }
        if (languagesMatch(formatLanguage, language) ||
            languagesMatch(formatLabel, language) ||
            (!label.isNullOrBlank() && languagesMatch(formatLanguage, label))
        ) {
            return true
        }
        return isEnglishName(language) && (isEnglishName(formatLanguage) || isEnglishName(formatLabel))
    }

    private fun languagesMatch(left: String, right: String): Boolean {
        if (left.isBlank() || right.isBlank()) return false
        if (left.equals(right, ignoreCase = true)) return true
        return normalizeLanguage(left) == normalizeLanguage(right)
    }

    private fun normalizeLanguage(value: String): String {
        val lower = value.trim().lowercase()
        if (isEnglishName(lower)) return "en"
        return lower.take(3)
    }

    private fun isEnglishName(value: String): Boolean {
        val lower = value.trim().lowercase()
        return lower == "en" ||
            lower == "eng" ||
            lower == "english" ||
            lower.startsWith("en-") ||
            lower.startsWith("en_") ||
            lower.contains("english")
    }

    private fun isForcedSubtitleFormat(format: androidx.media3.common.Format): Boolean {
        val language = format.language.orEmpty()
        val label = format.label.orEmpty()
        return language.startsWith("forced", ignoreCase = true) ||
            label.contains("forced", ignoreCase = true)
    }

    fun setMaxVideoHeight(height: Int?) {
        val builder = trackSelector.buildUponParameters()
            .setAllowVideoMixedMimeTypeAdaptiveness(true)
        if (height == null || height <= 0) {
            builder.clearVideoSizeConstraints()
                .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
                .setForceHighestSupportedBitrate(isHlsSource)
                .setExceedVideoConstraintsIfNecessary(true)
                .setAllowMultipleAdaptiveSelections(true)
        } else {
            // Prefer the locked rung. For 4K, still allow ExoPlayer to exceed/drop if the
            // decoder rejects HEVC/2160 (common on some Android TV chips).
            builder.clearVideoSizeConstraints()
                .setMaxVideoSize(Int.MAX_VALUE, height)
                .setForceHighestSupportedBitrate(true)
                .setExceedVideoConstraintsIfNecessary(true)
                .setAllowMultipleAdaptiveSelections(height >= 2160)
        }
        trackSelector.setParameters(builder)
    }

    fun setSubtitleSource(url: String?) {
        if (url.isNullOrBlank()) {
            timedTextListener?.invoke(null)
        }
    }

    fun setTimedTextListener(listener: ((String?) -> Unit)?) {
        timedTextListener = listener
    }

    fun setBufferingStateListener(listener: ((Boolean) -> Unit)?) {
        bufferingStateListener = listener
    }

    fun setPlaybackErrorListener(listener: (() -> Unit)?) {
        playbackErrorListener = listener
    }

    fun setPlaybackCompletedListener(listener: (() -> Unit)?) {
        playbackCompletedListener = listener
    }

    fun setPlaybackStalledListener(listener: (() -> Unit)?) {
        playbackStalledListener = listener
    }

    fun setQueuedNextStartedListener(listener: (() -> Unit)?) {
        queuedNextStartedListener = listener
    }

    fun setAudioTracksChangedListener(listener: (() -> Unit)?) {
        audioTracksChangedListener = listener
    }

    fun getAudioTracks(): List<PlayerAudioTrack> {
        if (!::player.isInitialized) return emptyList()
        val mapped = trackSelector.currentMappedTrackInfo ?: return emptyList()
        val result = mutableListOf<PlayerAudioTrack>()
        for (rendererIndex in 0 until mapped.rendererCount) {
            if (mapped.getRendererType(rendererIndex) != C.TRACK_TYPE_AUDIO) continue
            val trackGroups = mapped.getTrackGroups(rendererIndex)
            for (groupIndex in 0 until trackGroups.length) {
                val group = trackGroups[groupIndex]
                for (trackIndex in 0 until group.length) {
                    val format = group.getFormat(trackIndex)
                    val language = format.language.orEmpty()
                    val label = format.label?.takeIf { it.isNotBlank() }
                        ?: language.ifBlank { "Audio" }
                    val selected = player.currentTracks.groups.any { trackGroup ->
                        trackGroup.type == C.TRACK_TYPE_AUDIO &&
                            trackGroup.isTrackSelected(trackIndex) &&
                            trackGroup.mediaTrackGroup == group
                    }
                    result.add(
                        PlayerAudioTrack(
                            language = language,
                            label = label,
                            selected = selected,
                        )
                    )
                }
            }
        }
        return result.distinctBy { "${it.language}|${it.label}" }
    }

    fun selectAudioTrack(language: String, label: String?) {
        val mapped = trackSelector.currentMappedTrackInfo
        if (mapped != null) {
            for (rendererIndex in 0 until mapped.rendererCount) {
                if (mapped.getRendererType(rendererIndex) != C.TRACK_TYPE_AUDIO) continue
                val trackGroups = mapped.getTrackGroups(rendererIndex)
                for (groupIndex in 0 until trackGroups.length) {
                    val group = trackGroups[groupIndex]
                    for (trackIndex in 0 until group.length) {
                        val format = group.getFormat(trackIndex)
                        val languageMatch = language.isBlank() ||
                            format.language.equals(language, ignoreCase = true)
                        val labelMatch = label.isNullOrBlank() ||
                            format.label.equals(label, ignoreCase = true) ||
                            format.label.equals(language, ignoreCase = true)
                        if (languageMatch && labelMatch) {
                            trackSelector.setParameters(
                                trackSelector.buildUponParameters()
                                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                                    .addOverride(TrackSelectionOverride(group, trackIndex)),
                            )
                            return
                        }
                    }
                }
            }
        }
        trackSelector.setParameters(
            trackSelector.buildUponParameters()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .setPreferredAudioLanguage(language),
        )
    }

    /**
     * Queue the next episode behind the current item so ExoPlayer can buffer it
     * before the current episode ends. Returns false if already queued.
     */
    fun queueNextDataSource(
        uri: Uri,
        headers: Map<String, String>? = null,
        isHlsSource: Boolean = isHlsUri(uri),
    ): Boolean {
        if (hasQueuedNext) {
            clearQueuedNext()
        }
        val normalizedHeaders = normalizeStreamHeaders(headers.orEmpty())
        val itemBuilder = MediaItem.Builder().setUri(uri)
        if (isHlsSource || isHlsUri(uri)) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        val mediaSource = createMediaSourceFactory(normalizedHeaders)
            .createMediaSource(itemBuilder.build())
        player.addMediaSource(mediaSource)
        hasQueuedNext = true
        Log.d(TAG, "Queued next episode ${uri.host.orEmpty()} hls=$isHlsSource")
        return true
    }

    fun hasQueuedNext(): Boolean = hasQueuedNext

    fun clearQueuedNext() {
        while (player.mediaItemCount > 1) {
            player.removeMediaItem(player.mediaItemCount - 1)
        }
        hasQueuedNext = false
    }

    fun setExpectedDurationMs(durationMs: Long) {
        expectedDurationMs = durationMs.coerceAtLeast(0L)
    }

    fun isNearNaturalEnd(): Boolean = isActuallyFinished()

    fun reset() {
        changeToUninitialized()
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        changeToUninitialized()
        hasDisplay = false
        handler.removeCallbacks(progressRunnable)
        if (::player.isInitialized) {
            player.removeListener(listener)
            player.release()
        }
    }

    override fun onAttachedToHost(host: PlaybackGlueHost) {
        if (host is SurfaceHolderGlueHost) {
            surfaceHolderGlueHost = host
            host.setSurfaceHolderCallback(VideoPlayerSurfaceHolderCallback())
        }
    }

    override fun onDetachedFromHost() {
        surfaceHolderGlueHost?.setSurfaceHolderCallback(null)
        surfaceHolderGlueHost = null
        release()
    }

    override fun setProgressUpdatingEnabled(enable: Boolean) {
        handler.removeCallbacks(progressRunnable)
        if (enable) {
            handler.postDelayed(progressRunnable, PROGRESS_UPDATE_INTERVAL_MS)
        }
    }

    override fun isPlaying(): Boolean {
        return player.playWhenReady && player.playbackState != Player.STATE_ENDED
    }

    override fun getDuration(): Long {
        if (isLiveStream) return -1L
        val duration = player.duration
        return if (duration == C.TIME_UNSET) -1L else duration
    }

    override fun getCurrentPosition(): Long = player.currentPosition

    override fun play() {
        if (player.isPlaying) return
        player.play()
        callback?.onPlayStateChanged(this)
        callback?.onCurrentPositionChanged(this)
        callback?.onBufferedPositionChanged(this)
    }

    override fun pause() {
        if (!player.isPlaying) return
        player.pause()
        callback?.onPlayStateChanged(this)
        callback?.onCurrentPositionChanged(this)
        callback?.onBufferedPositionChanged(this)
    }

    override fun seekTo(positionInMs: Long) {
        if (isLiveStream) return
        val durationMs = duration
        val targetPosition = if (durationMs > 0) {
            positionInMs.coerceIn(0, durationMs)
        } else {
            positionInMs.coerceAtLeast(0)
        }
        player.seekTo(targetPosition)
        callback?.onCurrentPositionChanged(this)
        callback?.onBufferedPositionChanged(this)
    }

    override fun fastForward() {
        if (!isLiveStream) seekTo(currentPosition + SEEK_STEP_MS)
    }

    override fun rewind() {
        if (!isLiveStream) seekTo(currentPosition - SEEK_STEP_MS)
    }

    override fun getSupportedActions(): Long {
        return if (isLiveStream) {
            PlaybackBaseControlGlue.ACTION_PLAY_PAUSE.toLong()
        } else {
            (
                PlaybackBaseControlGlue.ACTION_PLAY_PAUSE or
                    PlaybackBaseControlGlue.ACTION_FAST_FORWARD or
                    PlaybackBaseControlGlue.ACTION_REWIND
                ).toLong()
        }
    }

    override fun getBufferedPosition(): Long {
        if (isLiveStream) return 0L
        val bufferedPosition = player.bufferedPosition
        return if (bufferedPosition == C.TIME_UNSET) 0L else bufferedPosition
    }

    override fun isPrepared(): Boolean {
        return initialized && (surfaceHolderGlueHost == null || hasDisplay)
    }

    private fun prepareMediaForPlaying(
        uri: Uri,
        headers: Map<String, String>,
        startPositionMs: Long
    ) {
        changeToUninitialized()
        bufferingStart = true
        notifyBufferingStartEnd()

        val normalizedHeaders = normalizeStreamHeaders(headers)
        val mediaSource = createMediaSourceFactory(normalizedHeaders)
            .createMediaSource(buildMediaItem(uri, isLiveStream, subtitleTracks))
        Log.d(
            TAG,
            "Preparing ${uri.host.orEmpty()} hls=$isHlsSource live=$isLiveStream subs=${subtitleTracks.size} " +
                "header keys: ${normalizedHeaders.keys.joinToString()}"
        )
        player.setMediaSource(mediaSource, startPositionMs)
        player.playWhenReady = playOnPrepared
        player.prepare()
        callback?.onPlayStateChanged(this)
    }

    private fun applyTrackSelectionPolicy() {
        val builder = trackSelector.buildUponParameters()
            .clearVideoSizeConstraints()
            .setAllowVideoMixedMimeTypeAdaptiveness(true)
        if (isLiveStream) {
            builder.setForceHighestSupportedBitrate(false)
                .setMaxVideoSize(1280, 720)
                .setAllowMultipleAdaptiveSelections(true)
                .setExceedVideoConstraintsIfNecessary(true)
        } else {
            // Match phone WatchScreen defaults for VOD HLS.
            builder.setForceHighestSupportedBitrate(isHlsSource)
                .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
                .setAllowMultipleAdaptiveSelections(true)
                .setExceedVideoConstraintsIfNecessary(true)
        }
        trackSelector.setParameters(builder)
    }

    private fun buildMediaItem(
        uri: Uri,
        liveStream: Boolean,
        subtitles: List<MovieCaption>,
    ): MediaItem {
        val itemBuilder = MediaItem.Builder().setUri(uri)
        val treatAsHls = isHlsSource || isHlsUri(uri)
        if (treatAsHls) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        if (liveStream && treatAsHls) {
            itemBuilder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(LIVE_TARGET_OFFSET_MS)
                    .setMinOffsetMs(LIVE_MIN_OFFSET_MS)
                    .setMaxOffsetMs(LIVE_MAX_OFFSET_MS)
                    .setMinPlaybackSpeed(LIVE_MIN_PLAYBACK_SPEED)
                    .setMaxPlaybackSpeed(LIVE_MAX_PLAYBACK_SPEED)
                    .build()
            )
        }
        val subtitleConfigurations = subtitles.mapNotNull { caption ->
            if (caption.url.isBlank()) return@mapNotNull null
            val mimeType = when {
                caption.url.contains(".vtt", ignoreCase = true) -> MimeTypes.TEXT_VTT
                caption.url.contains("m3u8", ignoreCase = true) ||
                    caption.url.contains("mpegurl", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(caption.url))
                .setMimeType(mimeType)
                .setLanguage(caption.language)
                .setLabel(caption.languageName)
                .build()
        }
        if (subtitleConfigurations.isNotEmpty()) {
            itemBuilder.setSubtitleConfigurations(subtitleConfigurations)
        }
        return itemBuilder.build()
    }

    private fun createMediaSourceFactory(headers: Map<String, String>): MediaSource.Factory {
        val userAgent = headers.getHeaderValue("User-Agent")
        // Same pattern as MovieMaxAndroid WatchScreen: send CDN headers on every request.
        val requestHeaders = headers
            .filterKeys { !it.equals("User-Agent", ignoreCase = true) }
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setDefaultRequestProperties(requestHeaders)

        if (!userAgent.isNullOrBlank()) {
            httpDataSourceFactory.setUserAgent(userAgent)
        }

        val dataSourceFactory = DefaultDataSource.Factory(context, httpDataSourceFactory)
        return DefaultMediaSourceFactory(dataSourceFactory)
    }

    /**
     * Keep headers from the stream source (/files is host-aware).
     * Apps can set Origin/Referer; do not invent defaults.
     */
    private fun normalizeStreamHeaders(headers: Map<String, String>): Map<String, String> {
        val normalized = linkedMapOf<String, String>()
        headers.forEach { (key, value) ->
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) {
                normalized[key] = trimmed
            }
        }
        if (normalized.keys.none { it.equals("Accept", ignoreCase = true) }) {
            normalized["Accept"] = "*/*"
        }
        return normalized
    }

    private fun isActuallyFinished(): Boolean {
        if (isLiveStream) return false

        val positionMs = player.currentPosition.coerceAtLeast(0L)
        if (positionMs < MIN_PLAYED_BEFORE_FINISH_MS) return false

        val playerDurationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: return false

        val remainingMs = playerDurationMs - positionMs
        val reachedPlayerEnd = remainingMs <= FINISH_THRESHOLD_MS ||
            positionMs.toFloat() / playerDurationMs >= FINISH_RATIO_THRESHOLD

        // Trust the file/episode end even when API metadata lists a longer show runtime.
        if (reachedPlayerEnd) return true

        val expectedMs = effectiveExpectedDurationMs()
        if (expectedMs > 0L && positionMs + FINISH_THRESHOLD_MS < expectedMs) {
            return false
        }
        return false
    }

    private fun effectiveExpectedDurationMs(): Long {
        return maxOf(expectedDurationMs, observedDurationMs)
    }

    private fun updateObservedDuration() {
        val durationMs = player.duration
        if (durationMs != C.TIME_UNSET && durationMs > observedDurationMs) {
            observedDurationMs = durationMs
        }
    }

    private fun resumeFromCurrentPosition(): Boolean {
        if (isLiveStream) return false
        val uri = mediaSourceUri ?: return false
        val resumeMs = lastKnownPositionMs.coerceAtLeast(0L)
        if (resumeMs <= 0L) return false

        playOnPrepared = true
        prepareMediaForPlaying(uri, mediaHeaders.orEmpty(), resumeMs)
        return true
    }

    fun reopenCurrentSource(positionMs: Long, uri: Uri? = null, headers: Map<String, String>? = null): Boolean {
        val targetUri = uri ?: mediaSourceUri ?: return false
        val targetHeaders = headers ?: mediaHeaders.orEmpty()
        val resumeMs = if (isLiveStream) 0L else positionMs.coerceAtLeast(0L)
        if (uri != null) {
            mediaSourceUri = uri
            mediaHeaders = headers
            isHlsSource = isHlsUri(uri)
            observedDurationMs = 0L
        }
        playOnPrepared = true
        prepareMediaForPlaying(targetUri, targetHeaders, resumeMs)
        return true
    }

    private fun isHlsUri(uri: Uri): Boolean {
        val raw = uri.toString()
        val decoded = try {
            URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            raw
        }.lowercase()
        return decoded.contains(".m3u8") ||
            decoded.contains("mpegurl") ||
            decoded.contains("application/x-mpegurl") ||
            decoded.contains("application/vnd.apple.mpegurl")
    }

    private fun Map<String, String>.getHeaderValue(name: String): String? {
        return entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun snapLiveToEdge(reason: String) {
        if (!isLiveStream || !::player.isInitialized) return
        if (!player.playWhenReady) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastLiveSnapAtMs < LIVE_SNAP_COOLDOWN_MS) return
        lastLiveSnapAtMs = now
        ignoreNextLiveRebuffer = true
        Log.i(TAG, "Live snap to edge reason=$reason offsetMs=${player.currentLiveOffset}")
        player.seekToDefaultPosition()
    }

    private fun logBufferHealth() {
        if (!player.isPlaying) return
        val bufferedMs = player.bufferedPosition - player.currentPosition
        if (bufferedMs < LOW_BUFFER_LOG_THRESHOLD_MS) {
            Log.d(TAG, "lowBuffer bufferedMs=$bufferedMs positionMs=${player.currentPosition}")
        }
    }

    private fun Int.nameForLog(): String {
        return when (this) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> toString()
        }
    }

    private fun changeToUninitialized() {
        if (initialized) {
            initialized = false
            notifyBufferingStartEnd()
            if (hasDisplay) {
                callback?.onPreparedStateChanged(this)
            }
        }
    }

    private fun notifyBufferingStartEnd() {
        val isBuffering = bufferingStart || !initialized
        bufferingStateListener?.invoke(isBuffering)
    }

    private fun setDisplay(surfaceHolder: SurfaceHolder?) {
        val hadDisplay = hasDisplay
        currentSurfaceHolder = surfaceHolder
        hasDisplay = surfaceHolder != null

        if (surfaceHolder == null) {
            player.clearVideoSurface()
        } else {
            player.setVideoSurfaceHolder(surfaceHolder)
        }
        if (initialized && hadDisplay != hasDisplay) {
            callback?.onPreparedStateChanged(this)
        }
    }

    private inner class VideoPlayerSurfaceHolderCallback : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            setDisplay(holder)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            setDisplay(null)
        }
    }

    companion object {
        private const val TAG = "HeaderMediaPlayerAdapter"
        private const val PROGRESS_UPDATE_INTERVAL_MS = 250L
        private const val SEEK_STEP_MS = 30_000L
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MIN_BUFFER_MS = 5_000
        private const val MAX_BUFFER_MS = 50_000
        private const val BUFFER_FOR_PLAYBACK_MS = 1_200
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_000
        private const val BACK_BUFFER_MS = 20_000
        private const val LIVE_MIN_BUFFER_MS = 6_000
        private const val LIVE_MAX_BUFFER_MS = 25_000
        private const val LIVE_BUFFER_FOR_PLAYBACK_MS = 1_500
        private const val LIVE_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_500
        private const val LIVE_TARGET_OFFSET_MS = 2_500L
        private const val LIVE_MIN_OFFSET_MS = 1_000L
        private const val LIVE_MAX_OFFSET_MS = 5_000L
        private const val LIVE_STALL_SNAP_MS = 1_800L
        private const val LIVE_SNAP_COOLDOWN_MS = 12_000L
        private const val LIVE_MIN_PLAYBACK_SPEED = 0.97f
        private const val LIVE_MAX_PLAYBACK_SPEED = 1.05f
        private const val LOW_BUFFER_LOG_THRESHOLD_MS = 10_000L
        private const val FINISH_THRESHOLD_MS = 30_000L
        private const val FINISH_RATIO_THRESHOLD = 0.95f
        private const val MIN_PLAYED_BEFORE_FINISH_MS = 60_000L
    }
}

data class PlayerAudioTrack(
    val language: String,
    val label: String,
    val selected: Boolean = false,
)
