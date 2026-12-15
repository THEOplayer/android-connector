package com.theoplayer.android.connector.analytics.conviva.utils

import com.theoplayer.android.api.latency.LatencyManager
import com.theoplayer.android.api.player.Player
import com.theoplayer.android.api.timerange.TimeRanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.util.Date

private const val NOW = 1_796_302_800_000L

internal fun livePlayer(
    duration: Double = Double.POSITIVE_INFINITY,
    currentTime: Double = 100.0,
    paused: Boolean = false,
    seekableEnd: Double? = 104.0,
    programDateTime: Date? = null,
    currentLatency: Double? = null
): Player {
    val seekable: TimeRanges = mock {
        on { length() } doReturn if (seekableEnd == null) 0 else 1
        on { getStart(0) } doReturn 0.0
        on { getEnd(0) } doReturn (seekableEnd ?: 0.0)
    }
    val latencyManager: LatencyManager = mock {
        on { this.currentLatency } doReturn currentLatency
    }
    return mock {
        on { this.duration } doReturn duration
        on { this.currentTime } doReturn currentTime
        on { isPaused } doReturn paused
        on { this.seekable } doReturn seekable
        on { currentProgramDateTime } doReturn programDateTime
        on { this.latencyManager } doReturn latencyManager
    }
}

class LiveUtilsTest {

    @Test
    fun supportsLiveMetrics_isTrueForConvivaSdk410() {
        assertTrue(supportsLiveMetrics)
    }

    @Test
    fun calculateLiveLatency_isTheWallClockMinusTheProgramDateTime() {
        val player = livePlayer(programDateTime = Date(NOW - 7500))
        assertEquals(7500L, calculateLiveLatency(player, NOW))
    }

    @Test
    fun calculateLiveLatency_ignoresThePlayerLatencyWhichIsNullWhilePaused() {
        val player = livePlayer(programDateTime = Date(NOW - 9000), currentLatency = 8.2346)
        assertEquals(9000L, calculateLiveLatency(player, NOW))
    }

    @Test
    fun calculateLiveLatency_reportsNothingForVodOrUnknownDuration() {
        assertNull(calculateLiveLatency(livePlayer(duration = 600.0, programDateTime = Date(NOW - 7500)), NOW))
        assertNull(calculateLiveLatency(livePlayer(duration = Double.NaN, programDateTime = Date(NOW - 7500)), NOW))
    }

    @Test
    fun calculateLiveLatency_reportsNothingWithoutProgramDateTime() {
        assertNull(calculateLiveLatency(livePlayer(currentLatency = 8.0), NOW))
    }

    @Test
    fun calculateLiveLatency_passesInvalidLatenciesOnForTheConvivaSdkToReject() {
        assertEquals(0L, calculateLiveLatency(livePlayer(programDateTime = Date(NOW)), NOW))
        assertEquals(-2000L, calculateLiveLatency(livePlayer(programDateTime = Date(NOW + 2000)), NOW))
    }

    @Test
    fun calculateIsAtLiveEdge_isTrueWithinTenSecondsOfTheLivePoint() {
        assertEquals(true, calculateIsAtLiveEdge(livePlayer(currentTime = 100.0, seekableEnd = 104.0)))
        assertEquals(true, calculateIsAtLiveEdge(livePlayer(currentTime = 100.0, seekableEnd = 110.0)))
    }

    @Test
    fun calculateIsAtLiveEdge_isFalseBeyondTenSeconds() {
        assertEquals(false, calculateIsAtLiveEdge(livePlayer(currentTime = 100.0, seekableEnd = 110.5)))
    }

    @Test
    fun calculateIsAtLiveEdge_isFalseWhilePaused() {
        assertEquals(false, calculateIsAtLiveEdge(livePlayer(currentTime = 100.0, seekableEnd = 101.0, paused = true)))
    }

    @Test
    fun calculateIsAtLiveEdge_isUnknownForVodUnknownDurationOrEmptySeekable() {
        assertNull(calculateIsAtLiveEdge(livePlayer(duration = 600.0, seekableEnd = 600.0)))
        assertNull(calculateIsAtLiveEdge(livePlayer(duration = Double.NaN)))
        assertNull(calculateIsAtLiveEdge(livePlayer(seekableEnd = null)))
    }

    @Test
    fun calculateIsAtLiveEdge_isUnknownWhileTheLivePointOrCurrentTimeIsNotANumber() {
        assertNull(calculateIsAtLiveEdge(livePlayer(currentTime = 100.0, seekableEnd = Double.NaN)))
        assertNull(calculateIsAtLiveEdge(livePlayer(currentTime = Double.NaN, seekableEnd = 104.0)))
    }
}
