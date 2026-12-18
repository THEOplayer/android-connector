package com.theoplayer.android.connector.analytics.conviva.live

import com.conviva.sdk.ConvivaSdkConstants
import com.conviva.sdk.ConvivaVideoAnalytics
import com.theoplayer.android.api.ads.AdBreak
import com.theoplayer.android.api.ads.Ads
import com.theoplayer.android.api.event.EventListener
import com.theoplayer.android.api.event.EventType
import com.theoplayer.android.api.event.ads.AdBreakEndEvent
import com.theoplayer.android.api.event.ads.AdEvent
import com.theoplayer.android.api.event.ads.AdIntegrationKind
import com.theoplayer.android.api.event.ads.AdsEventTypes
import com.theoplayer.android.api.event.player.PauseEvent
import com.theoplayer.android.api.event.player.PlayerEvent
import com.theoplayer.android.api.event.player.PlayerEventTypes
import com.theoplayer.android.api.event.player.PlayingEvent
import com.theoplayer.android.api.event.player.SeekedEvent
import com.theoplayer.android.api.latency.LatencyManager
import com.theoplayer.android.api.player.Player
import com.theoplayer.android.api.player.ReadyState
import com.theoplayer.android.api.timerange.TimeRanges
import com.theoplayer.android.connector.analytics.conviva.TestEventDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import java.util.Date

class LiveReporterTest {
    private val playerEvents = TestEventDispatcher<PlayerEvent<*>>()
    private val adEvents = TestEventDispatcher<AdEvent<*>>()
    private var duration = Double.POSITIVE_INFINITY
    private var currentTime = 100.0
    private var paused = false
    private var readyState = ReadyState.HAVE_ENOUGH_DATA
    private var seekableEnd: Double? = 104.0
    private var programDateTime: Date? = null
    private var currentLatency: Double? = null
    private var currentAdBreak: AdBreak? = null

    private lateinit var player: Player
    private lateinit var videoAnalytics: ConvivaVideoAnalytics
    private var reporter: LiveReporter? = null

    @Before
    fun setUp() {
        val seekable: TimeRanges = mock {
            on { length() } doAnswer { if (seekableEnd == null) 0 else 1 }
            on { getEnd(0) } doAnswer { seekableEnd ?: 0.0 }
        }
        val latencyManager: LatencyManager = mock {
            on { this.currentLatency } doAnswer { currentLatency }
        }
        val ads: Ads = mock {
            on { this.currentAdBreak } doAnswer { currentAdBreak }
            on { addEventListener(any<EventType<AdEvent<*>>>(), any<EventListener<AdEvent<*>>>()) } doAnswer {
                adEvents.addEventListener(it.getArgument<EventType<AdEvent<*>>>(0), it.getArgument(1))
            }
            on { removeEventListener(any<EventType<AdEvent<*>>>(), any<EventListener<AdEvent<*>>>()) } doAnswer {
                adEvents.removeEventListener(it.getArgument<EventType<AdEvent<*>>>(0), it.getArgument(1))
            }
        }
        player = mock {
            on { this.duration } doAnswer { duration }
            on { this.currentTime } doAnswer { currentTime }
            on { isPaused } doAnswer { paused }
            on { this.readyState } doAnswer { readyState }
            on { this.seekable } doReturn seekable
            on { currentProgramDateTime } doAnswer { programDateTime }
            on { this.latencyManager } doReturn latencyManager
            on { this.ads } doReturn ads
            on { addEventListener(any<EventType<PlayerEvent<*>>>(), any<EventListener<PlayerEvent<*>>>()) } doAnswer {
                playerEvents.addEventListener(it.getArgument<EventType<PlayerEvent<*>>>(0), it.getArgument(1))
            }
            on { removeEventListener(any<EventType<PlayerEvent<*>>>(), any<EventListener<PlayerEvent<*>>>()) } doAnswer {
                playerEvents.removeEventListener(it.getArgument<EventType<PlayerEvent<*>>>(0), it.getArgument(1))
            }
        }
        videoAnalytics = mock()
    }

    @After
    fun tearDown() {
        reporter?.destroy()
    }

    private fun createReporter() {
        reporter = LiveReporter(player, videoAnalytics)
    }

    private inline fun <reified E : PlayerEvent<*>> fire(type: EventType<E>) {
        playerEvents.dispatchEvent(type, mock<E>())
    }

    private fun reports(key: String): List<Any> {
        val keys = argumentCaptor<String>()
        val values = argumentCaptor<Any>()
        runCatching { verify(videoAnalytics, atLeast(0)).reportPlaybackMetric(keys.capture(), values.capture()) }
        return keys.allValues.zip(values.allValues).filter { it.first == key }.map { it.second }
    }

    private fun liveEdgeReports() = reports(ConvivaSdkConstants.PLAYBACK.IS_AT_LIVE_EDGE)

    private fun latencyReports() = reports(ConvivaSdkConstants.PLAYBACK.LIVE_LATENCY)

    @Test
    fun reportsThePositionAtSessionStart() {
        createReporter()
        assertEquals(listOf(true), liveEdgeReports())
    }

    @Test
    fun waitsForPlaybackBeforeTheFirstReport() {
        readyState = ReadyState.HAVE_NOTHING
        currentTime = 0.0
        createReporter()
        assertEquals(emptyList<Any>(), liveEdgeReports())

        readyState = ReadyState.HAVE_ENOUGH_DATA
        currentTime = 103.0
        fire<PlayingEvent>(PlayerEventTypes.PLAYING)
        assertEquals(listOf(true), liveEdgeReports())
    }

    @Test
    fun reportsFalseOnPauseAndStaysFalseDuringASeekWhilePaused() {
        createReporter()
        paused = true
        fire<PauseEvent>(PlayerEventTypes.PAUSE)
        currentTime = 103.0
        fire<SeekedEvent>(PlayerEventTypes.SEEKED)
        assertEquals(listOf(true, false), liveEdgeReports())
    }

    @Test
    fun reEvaluatesThePositionWhenPlayingAfterAPause() {
        createReporter()
        paused = true
        fire<PauseEvent>(PlayerEventTypes.PAUSE)
        paused = false
        fire<PlayingEvent>(PlayerEventTypes.PLAYING)
        assertEquals(listOf(true, false, true), liveEdgeReports())
    }

    @Test
    fun staysFalseWhenResumingAfterALongPause() {
        createReporter()
        paused = true
        fire<PauseEvent>(PlayerEventTypes.PAUSE)
        seekableEnd = 160.0
        paused = false
        fire<PlayingEvent>(PlayerEventTypes.PLAYING)
        assertEquals(listOf(true, false), liveEdgeReports())
    }

    @Test
    fun reportsASeekBackAndASeekBackToLive() {
        createReporter()
        currentTime = 60.0
        fire<SeekedEvent>(PlayerEventTypes.SEEKED)
        currentTime = 103.0
        fire<SeekedEvent>(PlayerEventTypes.SEEKED)
        assertEquals(listOf(true, false, true), liveEdgeReports())
    }

    @Test
    fun doesNotChangeOnAStall() {
        createReporter()
        seekableEnd = 140.0
        fire<PlayingEvent>(PlayerEventTypes.PLAYING)
        assertEquals(listOf(true), liveEdgeReports())
    }

    @Test
    fun reportsNothingForVod() {
        duration = 600.0
        createReporter()
        fire<PauseEvent>(PlayerEventTypes.PAUSE)
        assertEquals(emptyList<Any>(), liveEdgeReports())
    }

    @Test
    fun reportsNothingDuringAClientSideAdBreak() {
        currentAdBreak = mock { on { integration } doReturn AdIntegrationKind.GOOGLE_IMA }
        createReporter()
        assertEquals(emptyList<Any>(), liveEdgeReports())
    }

    @Test
    fun reChecksThePositionWhenAClientSideAdBreakEndsBehindLive() {
        createReporter()
        currentAdBreak = mock { on { integration } doReturn AdIntegrationKind.GOOGLE_IMA }
        currentTime = 40.0
        fire(PlayerEventTypes.PLAYING)
        adEvents.dispatchEvent(AdsEventTypes.AD_BREAK_END, mock<AdBreakEndEvent>())
        currentAdBreak = null
        fire(PlayerEventTypes.PLAYING)
        assertEquals(listOf(true, false), liveEdgeReports())
    }

    @Test
    fun keepsReportingDuringAServerGuidedAdBreak() {
        currentAdBreak = mock { on { integration } doReturn AdIntegrationKind.THEO_ADS }
        createReporter()
        assertEquals(listOf(true), liveEdgeReports())
    }

    @Test
    fun reportsTheLatencyEveryFiveSecondsAlsoWhilePaused() {
        programDateTime = Date(System.currentTimeMillis() - 8000)
        paused = true
        createReporter()
        reporter!!.update(0)
        reporter!!.update(1000)
        reporter!!.update(4999)
        reporter!!.update(5000)
        val reported = latencyReports().map { it as Long }
        assertEquals(2, reported.size)
        reported.forEach { assertTrue("latency $it is wall clock minus program date time", it in 8000L..9000L) }
    }

    @Test
    fun reportsNoLatencyWithoutAProgramDateTime() {
        currentLatency = 8.0
        createReporter()
        reporter!!.update(0)
        assertEquals(emptyList<Any>(), latencyReports())
    }

    @Test
    fun reportsNoLatencyDuringAClientSideAdBreak() {
        programDateTime = Date(System.currentTimeMillis() - 8000)
        currentAdBreak = mock { on { integration } doReturn AdIntegrationKind.GOOGLE_IMA }
        createReporter()
        reporter!!.update(0)
        assertEquals(emptyList<Any>(), latencyReports())
    }

    @Test
    fun removesItsListenersOnDestroy() {
        createReporter()
        reporter!!.destroy()
        reporter = null
        listOf(
            PlayerEventTypes.PAUSE,
            PlayerEventTypes.PLAYING,
            PlayerEventTypes.SEEKED
        ).forEach { assertFalse(playerEvents.hasListeners(it)) }
        assertFalse(adEvents.hasListeners(AdsEventTypes.AD_BREAK_END))
    }
}
