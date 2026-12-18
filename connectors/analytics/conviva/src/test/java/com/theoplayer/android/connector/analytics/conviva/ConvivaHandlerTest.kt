package com.theoplayer.android.connector.analytics.conviva

import android.content.Context
import com.conviva.sdk.ConvivaAdAnalytics
import com.conviva.sdk.ConvivaAnalytics
import com.conviva.sdk.ConvivaSdkConstants
import com.conviva.sdk.ConvivaVideoAnalytics
import com.conviva.sdk.ConvivaSdkConstants.StreamType
import com.theoplayer.android.api.abr.Abr
import com.theoplayer.android.api.abr.AbrStrategyConfiguration
import com.theoplayer.android.api.abr.AbrStrategyType
import com.theoplayer.android.api.ads.Ad
import com.theoplayer.android.api.ads.AdBreak
import com.theoplayer.android.api.event.EventListener
import com.theoplayer.android.api.event.EventType
import com.theoplayer.android.api.event.ads.AdEvent
import com.theoplayer.android.api.event.ads.AdIntegrationKind
import com.theoplayer.android.api.event.player.CurrentSourceChangeEvent
import com.theoplayer.android.api.event.player.DurationChangeEvent
import com.theoplayer.android.api.event.player.LoadedMetadataEvent
import com.theoplayer.android.api.event.player.PlayEvent
import com.theoplayer.android.api.event.player.PlayerEvent
import com.theoplayer.android.api.event.player.PlayerEventTypes
import com.theoplayer.android.api.event.player.SourceChangeEvent
import com.theoplayer.android.api.event.player.TimeUpdateEvent
import com.theoplayer.android.api.event.track.tracklist.TrackListEvent
import com.theoplayer.android.api.network.Network
import com.theoplayer.android.api.player.Player
import com.theoplayer.android.api.player.ReadyState
import com.theoplayer.android.api.player.theolive.TheoLive
import com.theoplayer.android.api.player.track.mediatrack.MediaTrack
import com.theoplayer.android.api.player.track.mediatrack.MediaTrackList
import com.theoplayer.android.api.player.track.mediatrack.quality.AudioQuality
import com.theoplayer.android.api.player.track.mediatrack.quality.Quality
import com.theoplayer.android.api.player.track.mediatrack.quality.VideoQuality
import com.theoplayer.android.api.timerange.TimeRange
import com.theoplayer.android.api.timerange.TimeRanges
import com.theoplayer.android.api.ads.theoads.theoAds
import com.theoplayer.android.api.source.SourceDescription
import com.theoplayer.android.api.source.SourceType
import com.theoplayer.android.api.source.TypedSource
import com.theoplayer.android.api.source.addescription.AdDescription
import com.theoplayer.android.api.source.metadata.MetadataDescription
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.MockedStatic
import org.mockito.Mockito.atLeast
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

private const val CONTENT_DURATION = 596
private const val AD_DURATION = 10
private const val APP_STREAM_URL = "https://cdn.example.com/sanitized/master.m3u8"

private class FakeTrackList<Q : Quality>(private val items: List<MediaTrack<Q>>) :
    MediaTrackList<Q> {
    override fun length() = items.size
    override fun getItem(index: Int) = items[index]
    override fun iterator(): MutableIterator<MediaTrack<Q>> = items.toMutableList().iterator()
    override fun <T : TrackListEvent<*, *>> addEventListener(eventType: EventType<T>, eventListener: EventListener<in T>) {}
    override fun <T : TrackListEvent<*, *>> removeEventListener(eventType: EventType<T>, eventListener: EventListener<in T>) {}
}

class ConvivaHandlerTest {

    private val playerEvents = TestEventDispatcher<PlayerEvent<*>>()
    private val adEvents = TestEventDispatcher<AdEvent<*>>()
    private lateinit var ads: FakeAds
    private lateinit var player: Player
    private lateinit var videoAnalytics: ConvivaVideoAnalytics
    private lateinit var convivaStatic: MockedStatic<ConvivaAnalytics>
    private lateinit var theoAdsMock: MockedStatic<*>
    private var duration: Double = Double.NaN
    private var handler: ConvivaHandler? = null
    private var videoTracks: MediaTrackList<VideoQuality> = FakeTrackList(emptyList())
    private var audioTracks: MediaTrackList<AudioQuality> = FakeTrackList(emptyList())
    private var readyState: ReadyState = ReadyState.HAVE_NOTHING
    private var playerSource: SourceDescription? = null
    private var playerSrc: String? = "content.m3u8"

    private fun adBreak(kind: AdIntegrationKind, timeOffset: Int = 0): AdBreak = mock {
        on { this.timeOffset } doReturn timeOffset
        on { integration } doReturn kind
        on { this.ads } doReturn emptyList<Ad>()
    }

    @Before
    fun setUp() {
        ads = FakeAds(adEvents)
        videoAnalytics = mock()
        val typedSource = mock<TypedSource> {
            on { src } doReturn "content.m3u8"
        }
        val source = mock<SourceDescription> {
            on { this.sources } doReturn listOf(typedSource)
            on { this.ads } doReturn emptyList<AdDescription>()
            on { metadata } doReturn MetadataDescription(mutableMapOf("title" to "Content"))
        }
        playerSource = source
        val abrStrategy = mock<AbrStrategyConfiguration> {
            on { type } doReturn AbrStrategyType.BANDWIDTH
            on { metadata } doReturn null
        }
        val abr = mock<Abr> {
            on { targetBuffer } doReturn 20
            on { this.abrStrategy } doReturn abrStrategy
        }
        val network = mock<Network>()
        val theoLive = mock<TheoLive>()
        player = mock {
            on { this.ads } doReturn ads
            on { this.network } doReturn network
            on { this.theoLive } doReturn theoLive
            on { this.abr } doReturn abr

        }
        whenever(player.source).thenAnswer { playerSource }
        whenever(player.src).thenAnswer { playerSrc }
        whenever(player.duration).thenAnswer { duration }
        whenever(player.videoTracks).thenAnswer { videoTracks }
        whenever(player.audioTracks).thenAnswer { audioTracks }
        whenever(player.readyState).thenAnswer { readyState }
        val buffered = mock<TimeRanges> {
            on { iterator() } doReturn mutableListOf<TimeRange>().iterator()
        }
        whenever(player.buffered).thenReturn(buffered)
        whenever(player.addEventListener(any<EventType<PlayerEvent<*>>>(), any())).thenAnswer {
            playerEvents.addEventListener(
                it.getArgument<EventType<PlayerEvent<*>>>(0),
                it.getArgument<EventListener<in PlayerEvent<*>>>(1)
            )
            null
        }
        whenever(player.removeEventListener(any<EventType<PlayerEvent<*>>>(), any())).thenAnswer {
            playerEvents.removeEventListener(
                it.getArgument<EventType<PlayerEvent<*>>>(0),
                it.getArgument<EventListener<in PlayerEvent<*>>>(1)
            )
            null
        }
        theoAdsMock = mockStatic(Class.forName("com.theoplayer.android.api.ads.theoads.TheoAdsIntegrationKt"))
        theoAdsMock.`when`<Any?> { player.theoAds }.thenThrow(IllegalStateException())
        convivaStatic = mockStatic(ConvivaAnalytics::class.java)
        convivaStatic.`when`<ConvivaVideoAnalytics> { ConvivaAnalytics.buildVideoAnalytics(any()) }
            .thenReturn(videoAnalytics)
        convivaStatic.`when`<ConvivaAdAnalytics> { ConvivaAnalytics.buildAdAnalytics(any(), any()) }
            .thenReturn(mock())
    }

    @After
    fun tearDown() {
        handler?.destroy()
        handler = null
        convivaStatic.close()
        theoAdsMock.close()
    }

    private fun createHandler(convivaMetadata: Map<String, Any> = emptyMap()) {
        handler = ConvivaHandler(
            mock<Context>(),
            player,
            convivaMetadata,
            ConvivaConfiguration("test", true, null),
            null
        )
    }

    private fun contentInfoCalls(): List<Map<String, Any>> {
        val captor = argumentCaptor<Map<String, Any>>()
        verify(videoAnalytics, atLeast(0)).setContentInfo(captor.capture())
        return captor.allValues
    }

    private fun callsWithDuration(): List<Map<String, Any>> =
        contentInfoCalls().filter { it.containsKey(ConvivaSdkConstants.DURATION) }

    private fun streamUrlCalls(): List<Any> =
        contentInfoCalls().mapNotNull { it[ConvivaSdkConstants.STREAM_URL] }

    private fun play(d: Double = Double.NaN) {
        duration = d
        playerEvents.dispatchEvent(PlayerEventTypes.PLAY, mock<PlayEvent>())
    }

    private fun durationchange(d: Double) {
        duration = d
        playerEvents.dispatchEvent(PlayerEventTypes.DURATIONCHANGE, mock<DurationChangeEvent>())
    }

    private fun timeupdate() {
        playerEvents.dispatchEvent(PlayerEventTypes.TIMEUPDATE, mock<TimeUpdateEvent>())
    }

    private fun sourcechange(source: SourceDescription? = playerSource) {
        playerEvents.dispatchEvent(PlayerEventTypes.SOURCECHANGE, mock<SourceChangeEvent> {
            on { this.source } doReturn source
        })
    }

    private fun currentsourcechange(currentSource: TypedSource?) {
        playerEvents.dispatchEvent(PlayerEventTypes.CURRENTSOURCECHANGE, mock<CurrentSourceChangeEvent> {
            on { this.currentSource } doReturn currentSource
        })
    }

    private fun loadedmetadata() {
        readyState = ReadyState.HAVE_ENOUGH_DATA
        playerEvents.dispatchEvent(PlayerEventTypes.LOADEDMETADATA, mock<LoadedMetadataEvent>())
    }

    private fun typedSource(src: String, type: SourceType? = null): TypedSource = mock {
        on { this.src } doReturn src
        on { this.type } doReturn type
    }

    private fun source(vararg sources: TypedSource): SourceDescription = mock {
        on { this.sources } doReturn sources.toList()
        on { ads } doReturn emptyList<AdDescription>()
        on { metadata } doReturn MetadataDescription(mutableMapOf())
    }

    // The source setter synchronously resets `readyState`; SOURCECHANGE is dispatched later.
    private fun setSource(source: SourceDescription?) {
        playerSource = source
        playerSrc = source?.sources?.firstOrNull()?.src
        readyState = ReadyState.HAVE_NOTHING
    }

    private fun videoQuality(bandwidth: Long, frameRate: Double = 0.0): VideoQuality = mock {
        on { this.bandwidth } doReturn bandwidth
        on { this.frameRate } doReturn frameRate
    }

    private fun audioQuality(bandwidth: Long): AudioQuality = mock {
        on { this.bandwidth } doReturn bandwidth
    }

    private fun <Q : Quality> track(enabled: Boolean, quality: Q?): MediaTrack<Q> = mock {
        on { isEnabled } doReturn enabled
        on { activeQuality } doReturn quality
    }

    @Test
    fun playWhileAdRouted_reportsMetadataBeforePlaybackRequested() {
        createHandler()
        ads.playing = true
        play()
        inOrder(videoAnalytics).apply {
            verify(videoAnalytics).setContentInfo(any())
            verify(videoAnalytics).reportPlaybackRequested(any())
        }
        assertTrue(contentInfoCalls().isNotEmpty())
        assertEquals(
            "Content",
            contentInfoCalls().last()[ConvivaSdkConstants.ASSET_NAME]
        )
        assertTrue(callsWithDuration().isEmpty())

        durationchange(AD_DURATION.toDouble())
        timeupdate()
        durationchange(Double.NaN)
        assertTrue(callsWithDuration().isEmpty())

        ads.playing = false
        ads.breakInProgress = null
        durationchange(CONTENT_DURATION.toDouble())
        assertEquals(
            CONTENT_DURATION,
            contentInfoCalls().last()[ConvivaSdkConstants.DURATION]
        )
        assertTrue(callsWithDuration().none { it[ConvivaSdkConstants.DURATION] == AD_DURATION })
        timeupdate()
        assertEquals(1, callsWithDuration().size)
    }

    @Test
    fun timeupdateAfterBreak_reportsContentDurationOnce() {
        createHandler()
        play()
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.GOOGLE_IMA)
        durationchange(AD_DURATION.toDouble())
        durationchange(CONTENT_DURATION.toDouble())
        ads.playing = false
        ads.breakInProgress = null
        timeupdate()
        assertEquals(
            CONTENT_DURATION,
            contentInfoCalls().last()[ConvivaSdkConstants.DURATION]
        )
        timeupdate()
        assertEquals(1, callsWithDuration().size)
    }

    @Test
    fun durationchangeAfterBreak_reportsDeferredContentDuration() {
        createHandler()
        play()
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.GOOGLE_IMA)
        durationchange(AD_DURATION.toDouble())
        ads.playing = false
        ads.breakInProgress = null
        duration = Double.NaN
        timeupdate()
        assertTrue(callsWithDuration().isEmpty())
        durationchange(CONTENT_DURATION.toDouble())
        assertEquals(
            CONTENT_DURATION,
            contentInfoCalls().last()[ConvivaSdkConstants.DURATION]
        )
    }

    @Test
    fun midrollBreak_keepsKnownContentDuration() {
        createHandler()
        play(CONTENT_DURATION.toDouble())
        durationchange(CONTENT_DURATION.toDouble())
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.GOOGLE_IMA, 300)
        durationchange(AD_DURATION.toDouble())
        assertTrue(callsWithDuration().none { it[ConvivaSdkConstants.DURATION] == AD_DURATION })

        // The VMAP midroll case: the content durationchange can arrive while the ad still owns
        // playback; it must not re-report yet.
        durationchange(CONTENT_DURATION.toDouble())
        ads.playing = false
        ads.breakInProgress = null
        val callsBeforeTimeupdate = contentInfoCalls().size
        timeupdate()
        assertEquals(
            CONTENT_DURATION,
            contentInfoCalls().last()[ConvivaSdkConstants.DURATION]
        )
        assertEquals(callsBeforeTimeupdate + 1, contentInfoCalls().size)
    }

    @Test
    fun customBreak_isTreatedAsServerSide_reportsDurationImmediately() {
        createHandler()
        play()
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.CUSTOM)
        durationchange(CONTENT_DURATION.toDouble())
        assertEquals(
            CONTENT_DURATION,
            contentInfoCalls().last()[ConvivaSdkConstants.DURATION]
        )
    }

    @Test
    fun googleDaiBreak_reportsStreamDurationImmediately() {
        createHandler()
        play()
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.GOOGLE_DAI)
        durationchange(CONTENT_DURATION.toDouble())
        assertEquals(
            CONTENT_DURATION,
            contentInfoCalls().last()[ConvivaSdkConstants.DURATION]
        )
    }

    @Test
    fun prerollOverLive_reportsLiveAfterBreak() {
        createHandler()
        play()
        ads.playing = true
        durationchange(AD_DURATION.toDouble())
        assertTrue(contentInfoCalls().none { it[ConvivaSdkConstants.IS_LIVE] == StreamType.VOD })
        ads.playing = false
        durationchange(Double.POSITIVE_INFINITY)
        assertEquals(StreamType.LIVE, contentInfoCalls().last()[ConvivaSdkConstants.IS_LIVE])
        assertTrue(callsWithDuration().isEmpty())
    }

    @Test
    fun configuredIsLive_reportsWhileAdRouted() {
        whenever(videoAnalytics.metadataInfo).thenReturn(mapOf(ConvivaSdkConstants.IS_LIVE to StreamType.LIVE))
        createHandler()
        play()
        ads.playing = true
        durationchange(AD_DURATION.toDouble())
        assertEquals(StreamType.LIVE, contentInfoCalls().last()[ConvivaSdkConstants.IS_LIVE])
        assertTrue(callsWithDuration().isEmpty())
    }

    @Test
    fun durationchangeWithoutAds_reportsDuration() {
        createHandler()
        play()
        durationchange(CONTENT_DURATION.toDouble())
        assertEquals(
            CONTENT_DURATION,
            contentInfoCalls().last()[ConvivaSdkConstants.DURATION]
        )
    }

    @Test
    fun playbackFailedDuringPreroll_reportsMinusOneContentLength() {
        createHandler()
        play()
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.GOOGLE_IMA)
        durationchange(AD_DURATION.toDouble())
        handler!!.reportPlaybackFailed("error")
        verify(videoAnalytics).reportPlaybackFailed(
            eq("error"),
            eq(mapOf<String, Any>(ConvivaSdkConstants.DURATION to -1))
        )
    }

    @Test
    fun playbackFailedDuringMidroll_keepsKnownContentDuration() {
        createHandler()
        play(CONTENT_DURATION.toDouble())
        durationchange(CONTENT_DURATION.toDouble())
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.GOOGLE_IMA, 300)
        durationchange(AD_DURATION.toDouble())
        handler!!.reportPlaybackFailed("error")
        verify(videoAnalytics).reportPlaybackFailed("error")
        verify(videoAnalytics, never()).reportPlaybackFailed(eq("error"), any())
    }

    @Test
    fun playbackFailedWithNanDuration_reportsMinusOne() {
        createHandler()
        play(CONTENT_DURATION.toDouble())
        durationchange(CONTENT_DURATION.toDouble())
        duration = Double.NaN
        handler!!.reportPlaybackFailed("error")
        verify(videoAnalytics).reportPlaybackFailed(
            eq("error"),
            eq(mapOf<String, Any>(ConvivaSdkConstants.DURATION to -1))
        )
    }

    @Test
    fun playbackFailedDuringContent_reportsNoDurationOverride() {
        createHandler()
        play(CONTENT_DURATION.toDouble())
        durationchange(CONTENT_DURATION.toDouble())
        handler!!.reportPlaybackFailed("error")
        verify(videoAnalytics).reportPlaybackFailed("error")
        verify(videoAnalytics, never()).reportPlaybackFailed(eq("error"), any())
    }

    @Test
    fun playbackFailedDuringPreroll_withConfiguredDuration_reportsNoOverride() {
        createHandler(mapOf(ConvivaSdkConstants.DURATION to CONTENT_DURATION))
        play()
        ads.playing = true
        ads.breakInProgress = adBreak(AdIntegrationKind.GOOGLE_IMA)
        durationchange(AD_DURATION.toDouble())
        handler!!.reportPlaybackFailed("error")
        verify(videoAnalytics).reportPlaybackFailed("error")
        verify(videoAnalytics, never()).reportPlaybackFailed(eq("error"), any())
    }

    @Test
    fun timeupdateBeforePlay_doesNotReport() {
        createHandler()
        ads.playing = true
        durationchange(AD_DURATION.toDouble())
        ads.playing = false
        duration = CONTENT_DURATION.toDouble()
        timeupdate()
        assertTrue(callsWithDuration().isEmpty())
        verify(videoAnalytics, never()).reportPlaybackRequested(any())
    }

    @Test
    fun streamUrlSetInSourceChangeListener_isReported() {
        createHandler()
        player.addEventListener(PlayerEventTypes.SOURCECHANGE) {
            handler!!.setContentInfo(mapOf(ConvivaSdkConstants.STREAM_URL to APP_STREAM_URL))
        }
        sourcechange()
        play()
        durationchange(CONTENT_DURATION.toDouble())
        val urls = streamUrlCalls()
        assertTrue(urls.isNotEmpty())
        assertTrue(urls.all { it == APP_STREAM_URL })
    }

    @Test
    fun streamUrlFromConstructorMetadata_isReported() {
        createHandler(mapOf(ConvivaSdkConstants.STREAM_URL to APP_STREAM_URL))
        play()
        durationchange(CONTENT_DURATION.toDouble())
        val urls = streamUrlCalls()
        assertTrue(urls.isNotEmpty())
        assertTrue(urls.all { it == APP_STREAM_URL })
    }

    @Test
    fun noStreamUrlMetadata_reportsPlayerSrc() {
        createHandler()
        play()
        durationchange(CONTENT_DURATION.toDouble())
        val urls = streamUrlCalls()
        assertTrue(urls.isNotEmpty())
        assertTrue(urls.all { it == "content.m3u8" })
    }

    @Test
    fun assetNameFromConstructorMetadata_isReported() {
        createHandler(mapOf(ConvivaSdkConstants.ASSET_NAME to "CtorAsset"))
        play()
        assertEquals("CtorAsset", contentInfoCalls().last()[ConvivaSdkConstants.ASSET_NAME])
    }

    @Test
    fun assetNameFromSetContentInfo_winsOverConstructor() {
        createHandler(mapOf(ConvivaSdkConstants.ASSET_NAME to "CtorAsset"))
        handler!!.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "AppAsset"))
        play()
        assertEquals("AppAsset", contentInfoCalls().last()[ConvivaSdkConstants.ASSET_NAME])
    }

    @Test
    fun audioOnlyStream_reportsAudioBitrateNoFramerate() {
        createHandler()
        audioTracks = FakeTrackList(listOf(track(true, audioQuality(139139))))
        readyState = ReadyState.HAVE_ENOUGH_DATA
        handler!!.onUpdate()
        verify(videoAnalytics).reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.BITRATE, 139)
        verify(videoAnalytics, never()).reportPlaybackMetric(eq(ConvivaSdkConstants.PLAYBACK.RENDERED_FRAMERATE), any())
    }

    @Test
    fun disabledVideoTrack_fallsBackToAudioThenBack() {
        createHandler()
        val video = track(false, videoQuality(3134488, 30.0))
        videoTracks = FakeTrackList(listOf(video))
        audioTracks = FakeTrackList(listOf(track(true, audioQuality(67071))))
        readyState = ReadyState.HAVE_ENOUGH_DATA
        handler!!.onUpdate()
        verify(videoAnalytics).reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.BITRATE, 67)
        verify(videoAnalytics, never()).reportPlaybackMetric(eq(ConvivaSdkConstants.PLAYBACK.RENDERED_FRAMERATE), any())

        whenever(video.isEnabled).thenReturn(true)
        handler!!.onUpdate()
        verify(videoAnalytics).reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.BITRATE, 3134)
        verify(videoAnalytics).reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.RENDERED_FRAMERATE, 30)
    }

    @Test
    fun videoBitrate_isRoundedToKbps() {
        createHandler()
        videoTracks = FakeTrackList(listOf(track(true, videoQuality(14931538, 25.0))))
        readyState = ReadyState.HAVE_ENOUGH_DATA
        handler!!.onUpdate()
        verify(videoAnalytics).reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.BITRATE, 14932)
    }

    @Test
    fun enabledVideoTrackWithoutQuality_reportsNoBitrate() {
        createHandler()
        videoTracks = FakeTrackList(listOf(track<VideoQuality>(true, null)))
        audioTracks = FakeTrackList(listOf(track(true, audioQuality(139139))))
        readyState = ReadyState.HAVE_ENOUGH_DATA
        handler!!.onUpdate()
        verify(videoAnalytics, never()).reportPlaybackMetric(eq(ConvivaSdkConstants.PLAYBACK.BITRATE), any())
    }

    @Test
    fun metadataRightAfterSetter_isReportedForNewSession() {
        createHandler()
        sourcechange()
        play()
        val sourceB = source(typedSource("b.m3u8"))
        setSource(sourceB)
        handler!!.setContentInfo(mapOf("appKey" to "b"))
        // The change is still pending: nothing may reach the previous session.
        assertTrue(contentInfoCalls().none { it.containsKey("appKey") })

        sourcechange(sourceB)
        play()
        durationchange(CONTENT_DURATION.toDouble())
        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).reportPlaybackEnded()
        order.verify(videoAnalytics).setContentInfo(argThat { containsKey("appKey") })
        order.verify(videoAnalytics).reportPlaybackRequested(any())
    }

    @Test
    fun metadataInEarlierSourceChangeListener_isReportedForNewSession() {
        // The app listener is registered before the connector, so it runs first.
        player.addEventListener(PlayerEventTypes.SOURCECHANGE) {
            handler!!.setContentInfo(mapOf("appKey" to "b"))
        }
        createHandler()
        sourcechange()
        play()
        val sourceB = source(typedSource("b.m3u8"))
        setSource(sourceB)
        sourcechange(sourceB)
        play()
        durationchange(CONTENT_DURATION.toDouble())
        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).reportPlaybackEnded()
        order.verify(videoAnalytics).setContentInfo(argThat { containsKey("appKey") })
        order.verify(videoAnalytics).reportPlaybackRequested(any())
    }

    @Test
    fun metadataInLaterSourceChangeListener_isReportedForNewSession() {
        createHandler()
        player.addEventListener(PlayerEventTypes.SOURCECHANGE) {
            handler!!.setContentInfo(mapOf("appKey" to "b"))
        }
        sourcechange()
        play()
        val sourceB = source(typedSource("b.m3u8"))
        setSource(sourceB)
        sourcechange(sourceB)
        play()
        durationchange(CONTENT_DURATION.toDouble())
        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).reportPlaybackEnded()
        order.verify(videoAnalytics).setContentInfo(argThat { containsKey("appKey") })
        order.verify(videoAnalytics).reportPlaybackRequested(any())
    }

    @Test
    fun metadataReportedWhilePending_isNotCarriedToNewSession() {
        createHandler()
        play()
        handler!!.setContentInfo(
            mapOf(
                ConvivaSdkConstants.ASSET_NAME to "AssetA",
                ConvivaSdkConstants.STREAM_URL to "a.m3u8"
            )
        )
        val sourceB = source(typedSource("b.mpd", SourceType.DASH))
        setSource(sourceB)
        // A DURATIONCHANGE of the previous load can be dispatched while the change is pending;
        // the metadata it reports belongs to the old session and must not be staged for B.
        durationchange(CONTENT_DURATION.toDouble())

        sourcechange(sourceB)
        clearInvocations(videoAnalytics)
        play()
        assertTrue(contentInfoCalls().isNotEmpty())
        assertTrue(contentInfoCalls().none { it[ConvivaSdkConstants.ASSET_NAME] == "AssetA" })
        assertTrue(contentInfoCalls().none { it[ConvivaSdkConstants.STREAM_URL] == "a.m3u8" })
    }

    // The connector can be attached while the first source's SOURCECHANGE is still queued.
    @Test
    fun handlerCreatedWhileInitialSourceChangePending_keepsMetadata() {
        createHandler()
        handler!!.setContentInfo(mapOf("appKey" to "v"))
        currentsourcechange(typedSource("content.m3u8", SourceType.HLS))
        sourcechange()
        // The adopted load's SOURCECHANGE must not wipe the bags written for it.
        clearInvocations(videoAnalytics)
        play()
        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).setContentInfo(argThat { this["appKey"] == "v" })
        order.verify(videoAnalytics).reportPlaybackRequested(any())
    }

    @Test
    fun handlerCreatedWhileInitialSourceChangePending_supersededSourceDropsIt() {
        createHandler()
        handler!!.setContentInfo(mapOf("appKey" to "x"))
        val sourceY = source(typedSource("y.m3u8", SourceType.HLS))
        setSource(sourceY)
        // The adopted source's queued event arrives after Y was already assigned and is skipped.
        sourcechange(playerSource)
        currentsourcechange(sourceY.sources[0])
        sourcechange(sourceY)
        clearInvocations(videoAnalytics)
        play()
        assertTrue(contentInfoCalls().none { it.containsKey("appKey") })
    }

    // A then B assigned in one task before the connector is attached: both SOURCECHANGEs are
    // still queued, and the stale A event must not consume the flag protecting B's bags.
    @Test
    fun handlerCreatedWithTwoQueuedSourceChanges_keepsMetadata() {
        val sourceA = source(typedSource("a.m3u8", SourceType.HLS))
        val sourceB = source(typedSource("b.m3u8", SourceType.HLS))
        setSource(sourceA)
        setSource(sourceB)
        createHandler()
        handler!!.setContentInfo(mapOf("appKey" to "v"))

        currentsourcechange(sourceA.sources[0])
        sourcechange(sourceA)
        currentsourcechange(sourceB.sources[0])
        sourcechange(sourceB)
        clearInvocations(videoAnalytics)
        play()
        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).setContentInfo(argThat { this["appKey"] == "v" })
        order.verify(videoAnalytics).reportPlaybackRequested(any())
    }

    @Test
    fun metadataOfPreviousSource_isNotCarriedOver() {
        createHandler(mapOf(ConvivaSdkConstants.ASSET_NAME to "CtorAsset"))
        sourcechange()
        play()
        handler!!.setContentInfo(mapOf("staleKey" to "staleValue"))

        val sourceB = source(typedSource("b.m3u8"))
        setSource(sourceB)
        sourcechange(sourceB)
        play()
        clearInvocations(videoAnalytics)
        durationchange(CONTENT_DURATION.toDouble())
        val calls = contentInfoCalls()
        assertTrue(calls.none { it.containsKey("staleKey") })
        assertEquals("media3", calls.last()["playbackPipeline"])
        assertEquals("CtorAsset", calls.last()[ConvivaSdkConstants.ASSET_NAME])
    }

    @Test
    fun sameSourceReassignedAfterData_startsNewLoad() {
        createHandler()
        sourcechange()
        play()
        loadedmetadata()
        handler!!.setContentInfo(mapOf("staleKey" to "staleValue"))

        // Re-assigning the same object resets `readyState` synchronously.
        readyState = ReadyState.HAVE_NOTHING
        handler!!.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "Reloaded"))
        assertTrue(contentInfoCalls().none { it[ConvivaSdkConstants.ASSET_NAME] == "Reloaded" })

        sourcechange()
        clearInvocations(videoAnalytics)
        play()
        verify(videoAnalytics).setContentInfo(argThat { this[ConvivaSdkConstants.ASSET_NAME] == "Reloaded" })
        assertTrue(contentInfoCalls().none { it.containsKey("staleKey") })
    }

    @Test
    fun sameSourceReassignedBeforeData_isNotDetected() {
        createHandler()
        sourcechange()
        play()
        // Known limit: re-assigning the same object before LOADEDMETADATA cannot be detected,
        // `readyState` is already HAVE_NOTHING and there is no EMPTIED event on Android. The
        // write is not held back and reaches the still open session of the previous load.
        readyState = ReadyState.HAVE_NOTHING
        handler!!.setContentInfo(mapOf("appKey" to "b"))
        verify(videoAnalytics).setContentInfo(argThat { this["appKey"] == "b" })
    }

    @Test
    fun metadataSetAfterSupersededSource_isKept() {
        createHandler()
        sourcechange()
        play()
        // A then B in one main-thread task: two queued SOURCECHANGE events follow, the first
        // carrying the already superseded source A.
        val sourceA = source(typedSource("a.m3u8", SourceType.HLS))
        val sourceB = source(typedSource("b.mpd", SourceType.DASH))
        setSource(sourceA)
        setSource(sourceB)
        handler!!.setContentInfo(mapOf("appKey" to "b"))
        assertTrue(contentInfoCalls().none { it.containsKey("appKey") })

        currentsourcechange(sourceA.sources[0])
        sourcechange(sourceA)
        currentsourcechange(sourceB.sources[0])
        sourcechange(sourceB)
        play()
        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).reportPlaybackEnded()
        order.verify(videoAnalytics).setContentInfo(argThat { containsKey("appKey") })
        order.verify(videoAnalytics).reportPlaybackRequested(any())
        // The stale CURRENTSOURCECHANGE for A staged "HLS", the one for B overwrote it.
        assertTrue(contentInfoCalls().any { it[CustomConstants.ENCODING_TYPE] == "DASH" })
        assertTrue(contentInfoCalls().none { it[CustomConstants.ENCODING_TYPE] == "HLS" })
    }

    @Test
    fun sourceSetToNull_clearsMetadata() {
        createHandler()
        sourcechange()
        play()
        handler!!.setContentInfo(mapOf("staleKey" to "staleValue"))

        setSource(null)
        handler!!.setContentInfo(mapOf("orphan" to "x"))
        assertTrue(contentInfoCalls().none { it.containsKey("orphan") })
        sourcechange(null)

        // The null SOURCECHANGE itself clears the bags; a later write reaches the SDK without
        // resurfacing the staged `orphan` key.
        clearInvocations(videoAnalytics)
        handler!!.setContentInfo(mapOf("afterNull" to "x"))
        assertTrue(contentInfoCalls().any { it.containsKey("afterNull") })
        assertTrue(contentInfoCalls().none { it.containsKey("orphan") })

        val sourceC = source(typedSource("c.m3u8"))
        setSource(sourceC)
        sourcechange(sourceC)
        clearInvocations(videoAnalytics)
        play()
        assertTrue(contentInfoCalls().none { it.containsKey("orphan") })
        assertTrue(contentInfoCalls().none { it.containsKey("staleKey") })
    }

    // The connector can be attached after the source was already set; no SOURCECHANGE follows.
    @Test
    fun handlerCreatedAfterSourceWasSet_reportsMetadata() {
        createHandler(mapOf(ConvivaSdkConstants.ASSET_NAME to "CtorAsset"))
        play()
        handler!!.setContentInfo(mapOf("appKey" to "v"))
        durationchange(CONTENT_DURATION.toDouble())
        val calls = contentInfoCalls()
        assertTrue(calls.isNotEmpty())
        assertEquals("CtorAsset", calls.last()[ConvivaSdkConstants.ASSET_NAME])
        assertEquals("content.m3u8", calls.last()[ConvivaSdkConstants.STREAM_URL])
        assertTrue(calls.any { it["appKey"] == "v" })
    }

    @Test
    fun handlerCreatedAfterSourceWasSet_sameSourceReassigned_stagesMetadata() {
        readyState = ReadyState.HAVE_ENOUGH_DATA
        createHandler()
        // Re-assigning the same object resets `readyState` synchronously.
        setSource(playerSource)
        handler!!.setContentInfo(mapOf("appKey" to "b"))
        assertTrue(contentInfoCalls().none { it.containsKey("appKey") })

        sourcechange()
        play()
        verify(videoAnalytics).setContentInfo(argThat { this["appKey"] == "b" })
    }

    @Test
    fun appConfiguredEncodingType_isNotOverridden() {
        createHandler()
        sourcechange()
        play()
        val sourceB = source(typedSource("b.mpd", SourceType.DASH))
        setSource(sourceB)
        handler!!.setContentInfo(mapOf(CustomConstants.ENCODING_TYPE to "custom"))
        currentsourcechange(sourceB.sources[0])
        sourcechange(sourceB)
        play()
        assertTrue(contentInfoCalls().any { it[CustomConstants.ENCODING_TYPE] == "custom" })
        assertTrue(contentInfoCalls().none { it[CustomConstants.ENCODING_TYPE] == "DASH" })
    }

    @Test
    fun stopAndStartNewSession_keepsMetadataForSameLoad() {
        createHandler()
        sourcechange()
        play()
        handler!!.stopAndStartNewSession(mapOf(ConvivaSdkConstants.ASSET_NAME to "New program"))
        verify(videoAnalytics).setContentInfo(argThat { this[ConvivaSdkConstants.ASSET_NAME] == "New program" })
    }
}
