package com.theoplayer.android.connector.analytics.conviva.live

import com.conviva.sdk.ConvivaSdkConstants
import com.conviva.sdk.ConvivaVideoAnalytics
import com.theoplayer.android.api.event.EventListener
import com.theoplayer.android.api.event.ads.AdBreakEndEvent
import com.theoplayer.android.api.event.ads.AdsEventTypes
import com.theoplayer.android.api.event.player.PauseEvent
import com.theoplayer.android.api.event.player.PlayerEventTypes
import com.theoplayer.android.api.event.player.PlayingEvent
import com.theoplayer.android.api.event.player.SeekedEvent
import com.theoplayer.android.api.player.Player
import com.theoplayer.android.api.player.ReadyState
import com.theoplayer.android.connector.analytics.conviva.utils.calculateAdType
import com.theoplayer.android.connector.analytics.conviva.utils.calculateIsAtLiveEdge
import com.theoplayer.android.connector.analytics.conviva.utils.calculateLiveLatency

// Conviva recommends reporting LIVE_LATENCY every 5 seconds.
private const val LIVE_LATENCY_INTERVAL_MS = 5000L

class LiveReporter(private val player: Player, private val convivaVideoAnalytics: ConvivaVideoAnalytics) {
    private var isAtLiveEdge: Boolean? = null
    private var lastLiveLatencyReportTime: Long? = null

    private val onPause = EventListener<PauseEvent> { updateLiveEdge() }
    private val onPlaying = EventListener<PlayingEvent> {
        if (isAtLiveEdge != true) {
            updateLiveEdge()
        }
    }
    private val onSeeked = EventListener<SeekedEvent> {
        if (!player.isPaused) {
            updateLiveEdge()
        }
    }

    // Changes are ignored during a client-side ad break, so re-check once it ends.
    private val onAdBreakEnd = EventListener<AdBreakEndEvent> { updateLiveEdge(duringAdBreakEnd = true) }

    init {
        addEventListeners()
        if (!player.isPaused && player.readyState >= ReadyState.HAVE_FUTURE_DATA) {
            updateLiveEdge()
        }
    }

    fun update(time: Long) {
        val lastReportTime = lastLiveLatencyReportTime
        if (lastReportTime != null && time - lastReportTime < LIVE_LATENCY_INTERVAL_MS) {
            return
        }
        lastLiveLatencyReportTime = time
        if (isInClientSideAdBreak()) {
            return
        }
        calculateLiveLatency(player)?.let { latency ->
            convivaVideoAnalytics.reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.LIVE_LATENCY, latency)
        }
    }

    private fun isInClientSideAdBreak(): Boolean {
        val adBreak = player.ads.currentAdBreak ?: return false
        return calculateAdType(adBreak) == ConvivaSdkConstants.AdType.CLIENT_SIDE
    }

    private fun updateLiveEdge(duringAdBreakEnd: Boolean = false) {
        val value = calculateIsAtLiveEdge(player) ?: return
        if (value == isAtLiveEdge || (!duringAdBreakEnd && isInClientSideAdBreak())) {
            return
        }
        isAtLiveEdge = value
        convivaVideoAnalytics.reportPlaybackMetric(ConvivaSdkConstants.PLAYBACK.IS_AT_LIVE_EDGE, value)
    }

    private fun addEventListeners() {
        player.addEventListener(PlayerEventTypes.PAUSE, onPause)
        player.addEventListener(PlayerEventTypes.PLAYING, onPlaying)
        player.addEventListener(PlayerEventTypes.SEEKED, onSeeked)
        player.ads.addEventListener(AdsEventTypes.AD_BREAK_END, onAdBreakEnd)
    }

    private fun removeEventListeners() {
        player.removeEventListener(PlayerEventTypes.PAUSE, onPause)
        player.removeEventListener(PlayerEventTypes.PLAYING, onPlaying)
        player.removeEventListener(PlayerEventTypes.SEEKED, onSeeked)
        player.ads.removeEventListener(AdsEventTypes.AD_BREAK_END, onAdBreakEnd)
    }

    fun destroy() {
        removeEventListeners()
    }
}
