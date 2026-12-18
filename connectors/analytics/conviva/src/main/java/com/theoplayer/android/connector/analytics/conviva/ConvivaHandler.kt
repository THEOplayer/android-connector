package com.theoplayer.android.connector.analytics.conviva

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.conviva.sdk.ConvivaAdAnalytics
import com.conviva.sdk.ConvivaAnalytics
import com.conviva.sdk.ConvivaExperienceAnalytics
import com.conviva.sdk.ConvivaSdkConstants
import com.conviva.sdk.ConvivaVideoAnalytics
import com.theoplayer.android.api.event.EventDispatcher
import com.theoplayer.android.api.event.EventListener
import com.theoplayer.android.api.event.ads.AdEvent
import com.theoplayer.android.api.event.player.*
import com.theoplayer.android.api.player.Player
import com.theoplayer.android.api.player.ReadyState
import com.theoplayer.android.api.source.SourceDescription
import com.theoplayer.android.connector.analytics.conviva.ads.AdReporter
import com.theoplayer.android.connector.analytics.conviva.live.LiveReporter
import com.theoplayer.android.connector.analytics.conviva.theolive.THEOliveReporter
import com.theoplayer.android.connector.analytics.conviva.utils.ErrorReportBuilder
import com.theoplayer.android.connector.analytics.conviva.utils.calculateAdType
import com.theoplayer.android.connector.analytics.conviva.utils.calculateBufferLength
import com.theoplayer.android.connector.analytics.conviva.utils.calculateConvivaOptions
import com.theoplayer.android.connector.analytics.conviva.utils.calculateEncodingType
import com.theoplayer.android.connector.analytics.conviva.utils.calculateStreamType
import com.theoplayer.android.connector.analytics.conviva.utils.collectPlaybackConfigMetadata
import com.theoplayer.android.connector.analytics.conviva.utils.collectPlayerInfo
import com.theoplayer.android.connector.analytics.conviva.utils.collectAdDescriptionMetadata
import com.theoplayer.android.connector.analytics.conviva.utils.supportsLiveMetrics
import kotlin.math.roundToInt

private const val TAG = "ConvivaHandler"

interface ConvivaHandlerBase {
    val contentAssetName: String

    fun maybeReportPlaybackRequested()
}

object CustomConstants {
    const val ENCODING_TYPE = "encoding_type"
}

/**
 * ConvivaHandler
 *
 * https://pulse.conviva.com/learning-center/content/sensor_developer_center/sensor_integration/android/android_stream_sensor.htm
 */
class ConvivaHandler(
    appContext: Context,
    private val player: Player,
    private val convivaMetadata: ConvivaMetadata,
    convivaConfig: ConvivaConfiguration,
    adEventsExtension: EventDispatcher<AdEvent<*>>?
) : ConvivaExperienceAnalytics.ICallback, ConvivaHandlerBase {
    private lateinit var lifecycleObserver: LifecycleObserver
    private val mainHandler = Handler(Looper.getMainLooper())
    private var customMetadata: ConvivaMetadata = mapOf()
    private var appMetadata: ConvivaMetadata = mapOf()
    private var upcomingSourceMetadata: ConvivaMetadata = mapOf()
    private var upcomingAppMetadata: ConvivaMetadata = mapOf()
    private var upcomingSource: SourceDescription? = null
    // The connector can be attached after the source was already set; adopt the load already in
    // flight so its metadata is not mistaken for pending.
    private var currentSource: SourceDescription? = player.source
    private var hasDataSinceSourceChange: Boolean = player.readyState >= ReadyState.HAVE_METADATA

    // Attached while the adopted load's own SOURCECHANGE is still queued: that event must not
    // reset the metadata bags that were already written for it.
    private var awaitingInitialSourceChange: Boolean =
        player.source != null && player.readyState == ReadyState.HAVE_NOTHING

    private var convivaVideoAnalytics: ConvivaVideoAnalytics
    private var convivaAdAnalytics: ConvivaAdAnalytics

    private var adReporter: AdReporter? = null

    private var theoliveReporter: THEOliveReporter? = null

    private var liveReporter: LiveReporter? = null

    private var playbackRequested: Boolean = false

    private var contentMetadataPending: Boolean = false

    private var destroyed: Boolean = false

    private val onPlay: EventListener<PlayEvent>
    private val onPlaying: EventListener<PlayingEvent>
    private val onPause: EventListener<PauseEvent>
    private val onWaiting: EventListener<WaitingEvent>
    private val onSeeking: EventListener<SeekingEvent>
    private val onSeeked: EventListener<SeekedEvent>
    private val onError: EventListener<ErrorEvent>
    private val onSegmentNotFound: EventListener<SegmentNotFoundEvent>
    private val onCurrentSourceChange: EventListener<CurrentSourceChangeEvent>
    private val onSourceChange: EventListener<SourceChangeEvent>
    private val onLoadedMetadata: EventListener<LoadedMetadataEvent>
    private val onEnded: EventListener<EndedEvent>
    private val onDurationChange: EventListener<DurationChangeEvent>
    private val onTimeUpdate: EventListener<TimeUpdateEvent>
    private val errorReportBuilder = ErrorReportBuilder()

    init {
        ConvivaSdkLifecycle.acquire(
            appContext,
            convivaConfig.customerKey,
            calculateConvivaOptions(convivaConfig)
        )

        // This object will be used throughout the entire application lifecycle to report video related events.
        convivaVideoAnalytics = ConvivaAnalytics.buildVideoAnalytics(appContext).apply {
            setPlayerInfo(collectPlayerInfo())
            setCallback(this@ConvivaHandler)
        }

        // This object will be used throughout the entire application lifecycle to report ad related events.
        convivaAdAnalytics = ConvivaAnalytics.buildAdAnalytics(appContext, convivaVideoAnalytics)

        adReporter = AdReporter(
            player,
            convivaVideoAnalytics,
            convivaAdAnalytics,
            this,
            adEventsExtension,
            )

        theoliveReporter = THEOliveReporter(player, convivaVideoAnalytics)

        onPlay = EventListener<PlayEvent> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onPlay")
            }
            maybeReportPlaybackRequested()
        }

        onPlaying = EventListener<PlayingEvent> {
            reportPlaying()
        }

        onPause = EventListener<PauseEvent> {
            reportPause()
        }

        onWaiting = EventListener<WaitingEvent> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onWaiting")
            }
            convivaVideoAnalytics.reportPlaybackMetric(
                ConvivaSdkConstants.PLAYBACK.PLAYER_STATE,
                ConvivaSdkConstants.PlayerState.BUFFERING
            )
        }

        onSeeking = EventListener<SeekingEvent> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onSeeking")
            }
            convivaVideoAnalytics.reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.SEEK_STARTED)
        }

        onSeeked = EventListener<SeekedEvent> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onSeeked")
            }
            convivaVideoAnalytics.reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.SEEK_ENDED)
        }

        onError = EventListener<ErrorEvent> { event ->
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onError: ${event.errorObject.message}")
            }

            val error = event.errorObject
            // Report error details in a separate event, which should be passed a flat <String, String> map.
            convivaVideoAnalytics.reportPlaybackEvent("ErrorDetailsEvent", errorReportBuilder.apply {
                withPlayerBuffer(player)
                withErrorDetails(event.errorObject)
            }.build())

            // Report error and cleanup immediately.
            // The contentInfo provides metadata for the failed video.
            reportPlaybackFailed(error.message ?: "Fatal error occurred")
        }

        onSegmentNotFound = EventListener<SegmentNotFoundEvent> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onSegmentNotFound")
            }
            // Report the error but keep the session open.
            // (e.g., in case of player internal re-try or fallback logic):
            convivaVideoAnalytics.reportPlaybackError(
                "A Video Playback Failure has occurred: Segment not found",
                ConvivaSdkConstants.ErrorSeverity.WARNING
            )
        }

        onSourceChange = EventListener<SourceChangeEvent> { event ->
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onSourceChange")
            }
            maybeReportPlaybackEnded()
            if (event.source !== player.source) {
                // A newer source was assigned before this event was dispatched; its own
                // SOURCECHANGE will follow and promote the metadata staged for it.
                return@EventListener
            }
            val adoptedLoad = awaitingInitialSourceChange
            awaitingInitialSourceChange = false
            if (adoptedLoad && event.source === currentSource) {
                customMetadata = mapOf("playbackPipeline" to "media3") + customMetadata
                return@EventListener
            }
            currentSource = event.source
            hasDataSinceSourceChange = false
            // Move the metadata held back for the new load into the current one, unless a newer
            // source was assigned in between and superseded it. On `source = null` there is no new
            // load to promote to: drop the staged bags along with the current app metadata.
            val promoted = event.source != null && upcomingSource === event.source
            customMetadata = mapOf("playbackPipeline" to "media3") +
                (if (promoted) upcomingSourceMetadata else mapOf())
            appMetadata = if (promoted) upcomingAppMetadata else mapOf()
            upcomingSource = null
            upcomingSourceMetadata = mapOf()
            upcomingAppMetadata = mapOf()
        }

        onCurrentSourceChange = EventListener<CurrentSourceChangeEvent> { event ->
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onCurrentSourceChange ${event.currentSource?.src}")
            }
            // Do not override `encoding_type` value if already set by the customer.
            val configuredEncodingType = appMetadataForCurrentLoad()[CustomConstants.ENCODING_TYPE] ?:
            convivaMetadata[CustomConstants.ENCODING_TYPE]
            val encodingType = configuredEncodingType ?: calculateEncodingType(event.currentSource)
            encodingType?.let {
                updateContentInfo(mutableMapOf(CustomConstants.ENCODING_TYPE to encodingType))
            }
        }

        onLoadedMetadata = EventListener<LoadedMetadataEvent> {
            hasDataSinceSourceChange = true
            awaitingInitialSourceChange = false
        }

        onEnded = EventListener<EndedEvent> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onEnded")
            }
            convivaVideoAnalytics.reportPlaybackMetric(
                ConvivaSdkConstants.PLAYBACK.PLAYER_STATE,
                ConvivaSdkConstants.PlayerState.STOPPED
            )
            maybeReportPlaybackEnded()
        }

        onDurationChange = EventListener<DurationChangeEvent> {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "onDurationChange")
            }
            reportMetadata()
        }

        onTimeUpdate = EventListener<TimeUpdateEvent> {
            // Ad integrations dispatch playing/durationchange/adbreakend while the ad still
            // owns playback and `duration`; a content timeupdate with no client-side ad
            // active is the first safe signal to report the pending content metadata.
            if (contentMetadataPending && playbackRequested && !isClientSideAdActive()) {
                reportMetadata()
            }
        }

        // Listen for player events
        addEventListeners()
    }

    fun stopAndStartNewSession(metadata: ConvivaMetadata) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "stopAndStartNewSession")
        }

        // End current session if one had already started
        maybeReportPlaybackEnded()

        // If play-out was paused, the new session will start once play-out resumes.
        if (!player.isPaused) {
            // Start new session
            maybeReportPlaybackRequested()
        }

        // Pass new metadata
        setContentInfo(metadata)

        // Report current playback state
        convivaVideoAnalytics.reportPlaybackMetric(
            ConvivaSdkConstants.PLAYBACK.PLAYER_STATE,
            getPlayerState()
        )
    }

    private fun getPlayerState(): ConvivaSdkConstants.PlayerState {
        return when {
            player.isEnded -> ConvivaSdkConstants.PlayerState.STOPPED
            player.isPaused -> ConvivaSdkConstants.PlayerState.PAUSED
            player.readyState >= ReadyState.HAVE_FUTURE_DATA -> ConvivaSdkConstants.PlayerState.PLAYING
            else -> ConvivaSdkConstants.PlayerState.BUFFERING
        }
    }

    fun setContentInfo(metadata: ConvivaMetadata) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "setContentInfo")
        }
        val pending = isSourceChangePending()
        if (pending) {
            resetUpcomingMetadataIfSuperseded()
            upcomingAppMetadata = upcomingAppMetadata + metadata
        } else {
            appMetadata = appMetadata + metadata
        }
        updateContentInfo(metadata, pending)
    }

    private fun updateContentInfo(metadata: ConvivaMetadata, pending: Boolean = isSourceChangePending()) {
        if (pending) {
            // `sourcechange` is only dispatched after the source setter returns, so it arrives too
            // late to mark the boundary: metadata written in between already belongs to the
            // upcoming load. Hold it back instead of sending it to the still open session of the
            // previous load.
            resetUpcomingMetadataIfSuperseded()
            upcomingSourceMetadata = upcomingSourceMetadata + metadata
            return
        }
        customMetadata = customMetadata + metadata
        convivaVideoAnalytics.setContentInfo(customMetadata)
    }

    private fun isSourceChangePending(): Boolean {
        // Right after the setter `player.source` already returns the newly assigned source
        // (measured on 11.17.1); its `readyState` reset to HAVE_NOTHING also catches a same-object
        // re-assignment once the load had data (there is no EMPTIED event on Android).
        return player.source !== currentSource ||
                (player.readyState == ReadyState.HAVE_NOTHING && hasDataSinceSourceChange)
    }

    private fun resetUpcomingMetadataIfSuperseded() {
        // A newer source assigned before `sourcechange` supersedes metadata held for an earlier one.
        if (player.source !== upcomingSource) {
            upcomingSource = player.source
            upcomingSourceMetadata = mapOf()
            upcomingAppMetadata = mapOf()
        }
    }

    private fun appMetadataForCurrentLoad(): ConvivaMetadata {
        if (!isSourceChangePending()) {
            return appMetadata
        }
        return if (upcomingSource === player.source) upcomingAppMetadata else mapOf()
    }

    fun setAdInfo(metadata: ConvivaMetadata) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "setAdInfo")
        }
        convivaAdAnalytics.setAdInfo(metadata)
    }

    private fun reportPlaying() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "onPlaying")
        }
        convivaVideoAnalytics.reportPlaybackMetric(
            ConvivaSdkConstants.PLAYBACK.PLAYER_STATE,
            ConvivaSdkConstants.PlayerState.PLAYING
        )
    }

    private fun reportPause() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "onPause")
        }
        convivaVideoAnalytics.reportPlaybackMetric(
            ConvivaSdkConstants.PLAYBACK.PLAYER_STATE,
            ConvivaSdkConstants.PlayerState.PAUSED
        )
    }

    fun reportPlaybackFailed(errorMessage: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "reportPlaybackFailed: $errorMessage")
        }

        // Report error and cleanup immediately.
        // The contentInfo provides metadata for the failed video.
        if (player.duration.isNaN() || (isClientSideAdActive() && !hasKnownContentDuration())) {
            convivaVideoAnalytics.reportPlaybackFailed(errorMessage, mapOf<String, Any>(ConvivaSdkConstants.DURATION to -1))
        } else {
            convivaVideoAnalytics.reportPlaybackFailed(errorMessage)
        }
    }

    fun reportPlaybackEvent(eventType: String, eventDetail: Map<String, Any>?) {
        this.convivaVideoAnalytics.reportPlaybackEvent(eventType, eventDetail)
    }

    private fun addEventListeners() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "addEventListeners")
        }
        player.addEventListener(PlayerEventTypes.PLAY, onPlay)
        player.addEventListener(PlayerEventTypes.PLAYING, onPlaying)
        player.addEventListener(PlayerEventTypes.PAUSE, onPause)
        player.addEventListener(PlayerEventTypes.WAITING, onWaiting)
        player.addEventListener(PlayerEventTypes.SEEKING, onSeeking)
        player.addEventListener(PlayerEventTypes.SEEKED, onSeeked)
        player.addEventListener(PlayerEventTypes.ERROR, onError)
        player.addEventListener(PlayerEventTypes.SEGMENTNOTFOUND, onSegmentNotFound)
        player.addEventListener(PlayerEventTypes.SOURCECHANGE, onSourceChange)
        player.addEventListener(PlayerEventTypes.CURRENTSOURCECHANGE, onCurrentSourceChange)
        player.addEventListener(PlayerEventTypes.LOADEDMETADATA, onLoadedMetadata)
        player.addEventListener(PlayerEventTypes.ENDED, onEnded)
        player.addEventListener(PlayerEventTypes.DURATIONCHANGE, onDurationChange)
        player.addEventListener(PlayerEventTypes.TIMEUPDATE, onTimeUpdate)

        // Observe app switches between background and foreground
        lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "reportAppBackgrounded")
                    }
                    ConvivaAnalytics.reportAppBackgrounded()
                }
                Lifecycle.Event.ON_START -> {
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "reportAppForegrounded")
                    }
                    ConvivaAnalytics.reportAppForegrounded()
                }
                Lifecycle.Event.ON_DESTROY -> destroy()
                else -> {/*ignore*/
                }
            }
        }
        mainHandler.post {
            ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
        }

        player.network.addHTTPInterceptor(errorReportBuilder)
    }

    private fun removeEventListeners() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "removeEventListeners")
        }
        player.removeEventListener(PlayerEventTypes.PLAY, onPlay)
        player.removeEventListener(PlayerEventTypes.PLAYING, onPlaying)
        player.removeEventListener(PlayerEventTypes.PAUSE, onPause)
        player.removeEventListener(PlayerEventTypes.WAITING, onWaiting)
        player.removeEventListener(PlayerEventTypes.SEEKING, onSeeking)
        player.removeEventListener(PlayerEventTypes.SEEKED, onSeeked)
        player.removeEventListener(PlayerEventTypes.ERROR, onError)
        player.removeEventListener(PlayerEventTypes.SEGMENTNOTFOUND, onSegmentNotFound)
        player.removeEventListener(PlayerEventTypes.SOURCECHANGE, onSourceChange)
        player.removeEventListener(PlayerEventTypes.CURRENTSOURCECHANGE, onCurrentSourceChange)
        player.removeEventListener(PlayerEventTypes.LOADEDMETADATA, onLoadedMetadata)
        player.removeEventListener(PlayerEventTypes.ENDED, onEnded)
        player.removeEventListener(PlayerEventTypes.DURATIONCHANGE, onDurationChange)
        player.removeEventListener(PlayerEventTypes.TIMEUPDATE, onTimeUpdate)

        mainHandler.post {
            ProcessLifecycleOwner.get().lifecycle.removeObserver(lifecycleObserver)
        }

        player.network.removeHTTPInterceptor(errorReportBuilder)
    }

    // Update API will be called by Conviva SDK at regular intervals to compute playback
    // metrics. This update callback will be called at the frequency of 1sec
    override fun update() {
        mainHandler.post {
            // The player should be accessed from the main thread only.
            onUpdate()
        }
    }

    @VisibleForTesting
    internal fun onUpdate() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "convivaCallback.update() ${(1e3 * player.currentTime).toLong()}")
        }

        // Report currentTime; Long (ms)
        convivaVideoAnalytics.reportPlaybackMetric(
            ConvivaSdkConstants.PLAYBACK.PLAY_HEAD_TIME,
            (1e3 * player.currentTime).toLong()
        )
        // Report current buffer length of the player: Long (ms)
        convivaVideoAnalytics.reportPlaybackMetric(
            ConvivaSdkConstants.PLAYBACK.BUFFER_LENGTH,
            calculateBufferLength(player)
        )
        // Report current media resolution
        convivaVideoAnalytics.reportPlaybackMetric(
            ConvivaSdkConstants.PLAYBACK.RESOLUTION,
            player.videoWidth,
            player.videoHeight
        )
        // With an enabled video track only its quality counts; the audio quality is used only
        // when no video track is enabled (audio-only stream or disabled video track).
        val videoTrack = player.videoTracks.firstOrNull { it.isEnabled }
        val quality = videoTrack?.activeQuality
            ?: if (videoTrack == null) player.audioTracks.firstOrNull { it.isEnabled }?.activeQuality else null
        quality?.let {
            // Report current bitrate value; Int (kbps)
            convivaVideoAnalytics.reportPlaybackMetric(
                ConvivaSdkConstants.PLAYBACK.BITRATE,
                (it.bandwidth / 1000.0).roundToInt()
            )
        }
        videoTrack?.activeQuality?.let {
            // Report current framerate; Int
            convivaVideoAnalytics.reportPlaybackMetric(
                ConvivaSdkConstants.PLAYBACK.RENDERED_FRAMERATE,
                it.frameRate.toInt()
            )
        }
        liveReporter?.update(SystemClock.elapsedRealtime())
    }

    override fun update(str: String?) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "convivaCallback.update(str)")
        }
    }

    /**
     * reportPlaybackRequested() if
     * - User clicks play button
     * - Video starts in autoplay mode
     * - User replays video again
     * - A new video starts in playlist
     */
    override fun maybeReportPlaybackRequested() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "maybeReportPlaybackRequested: $playbackRequested")
        }
        if (!playbackRequested) {
            playbackRequested = true

            // In most cases it's required to set content metadata before the player reports
            // "play" for the first time, to accurately attribute metadata to the video asset.
            reportMetadata()

            // The session starts with the constructor metadata passed here; content info set just
            // before (e.g. the asset name) is applied right after and shows as an asset update in
            // the session timeline. Web behaves the same.
            convivaVideoAnalytics.reportPlaybackRequested(convivaMetadata)

            if (supportsLiveMetrics) {
                liveReporter = LiveReporter(player, convivaVideoAnalytics)
            }
        }
    }

    /**
     * reportPlaybackEnded() if
     * - User stops the video
     * - User starts another video
     * - Video ends
     * - Video item ends in playlist
     */
    private fun maybeReportPlaybackEnded() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "maybeReportPlaybackEnded: $playbackRequested")
        }
        if (playbackRequested) {
            adReporter?.reset()
            liveReporter?.destroy()
            liveReporter = null
            convivaVideoAnalytics.reportPlaybackEnded()
            playbackRequested = false
        }
    }

    override val contentAssetName: String
        get() {
            return customMetadata[ConvivaSdkConstants.ASSET_NAME] as? String
                ?: convivaMetadata[ConvivaSdkConstants.ASSET_NAME] as? String
                ?: player.source?.metadata?.get<String>("title")
                ?: "NA"
        }

    /**
     * Report extra metadata extracted from the player, next to the custom metadata provided by the
     * customer.
     */
    private fun reportMetadata() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "reportMetadata")
        }
        if (isSourceChangePending()) {
            // e.g. a DURATIONCHANGE of the previous load dispatched while the change is pending:
            // reporting now would stage the old load's metadata for the new source.
            return
        }
        val playerName = customMetadata[ConvivaSdkConstants.PLAYER_NAME]
            ?: convivaMetadata[ConvivaSdkConstants.PLAYER_NAME] ?: "THEOplayer"
        val streamUrl = customMetadata[ConvivaSdkConstants.STREAM_URL]
            ?: convivaMetadata[ConvivaSdkConstants.STREAM_URL] ?: player.src ?: ""
        updateContentInfo(
            buildMap {
                put(ConvivaSdkConstants.STREAM_URL, streamUrl)
                put(ConvivaSdkConstants.ASSET_NAME, contentAssetName)
                put(ConvivaSdkConstants.PLAYER_NAME, playerName)
                putAll(collectPlaybackConfigMetadata(player))
                putAll(collectAdDescriptionMetadata(player))

                // Do not override the `isLive` value if already set by the consumer, as the value
                // is read-only for a given session.
                // Note: also allow "Conviva.streamType" as metadata key, which is used on other platforms.
                val metadataInfo: Map<String, Any>? = convivaVideoAnalytics.metadataInfo
                val configuredStreamType = metadataInfo?.get(ConvivaSdkConstants.IS_LIVE)
                    ?: metadataInfo?.get("Conviva.streamType")
                if (isClientSideAdActive()) {
                    // While a client-side ad is routed, `player.duration` is the ad's;
                    // defer the content metadata until content playback resumes.
                    contentMetadataPending = true
                    configuredStreamType?.let {
                        put(ConvivaSdkConstants.IS_LIVE, it)
                    }
                } else {
                    contentMetadataPending = false
                    // Only pass `isLive` property if pre-configured, or if we have a valid duration
                    val isLive = configuredStreamType ?: calculateStreamType(player)
                    isLive?.let {
                        put(ConvivaSdkConstants.IS_LIVE, it)
                    }

                    // Only pass a finite duration value, never NaN or Infinite.
                    player.duration.takeIf { it.isFinite() }?.let { duration ->
                        // Report duration; Int (seconds)
                        put(ConvivaSdkConstants.DURATION, duration.toInt())
                    }
                }
            }
        )
    }

    // Without a break, `isPlaying` means the ad player is already routed and owns `duration`;
    // server-side breaks (including custom server-side integrations) keep the stream's duration.
    private fun isClientSideAdActive(): Boolean {
        val ads = player.ads
        if (!ads.isPlaying) {
            return false
        }
        val adBreak = ads.currentAdBreak ?: return true
        return calculateAdType(adBreak) != ConvivaSdkConstants.AdType.SERVER_SIDE
    }

    private fun hasKnownContentDuration(): Boolean {
        return customMetadata.containsKey(ConvivaSdkConstants.DURATION) ||
            convivaVideoAnalytics.metadataInfo?.containsKey(ConvivaSdkConstants.DURATION) == true ||
            convivaMetadata.containsKey(ConvivaSdkConstants.DURATION)
    }

    /**
     * On application exit, or when the Conviva object is destroyed.
     */
    fun destroy() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "destroy")
        }
        if (destroyed) {
            return
        }
        destroyed = true
        maybeReportPlaybackEnded()
        removeEventListeners()

        theoliveReporter?.destroy()
        adReporter?.destroy()
        customMetadata = mapOf()
        appMetadata = mapOf()
        upcomingSourceMetadata = mapOf()
        upcomingAppMetadata = mapOf()
        upcomingSource = null
        currentSource = null
        hasDataSinceSourceChange = false
        convivaAdAnalytics.release()
        convivaVideoAnalytics.release()
        ConvivaSdkLifecycle.release()
    }
}
