package com.theoplayer.android.connector.analytics.conviva

import android.content.Context
import com.conviva.sdk.ConvivaAdAnalytics
import com.conviva.sdk.ConvivaAnalytics
import com.conviva.sdk.ConvivaSdkConstants
import com.conviva.sdk.ConvivaVideoAnalytics
import com.theoplayer.android.api.abr.AbrStrategyType
import com.theoplayer.android.api.ads.theoads.TheoAdsIntegration
import com.theoplayer.android.api.ads.theoads.theoAds
import com.theoplayer.android.api.event.EventListener
import com.theoplayer.android.api.event.EventType
import com.theoplayer.android.api.event.player.LoadedMetadataEvent
import com.theoplayer.android.api.event.player.PlayEvent
import com.theoplayer.android.api.event.player.PlayerEvent
import com.theoplayer.android.api.event.player.PlayerEventTypes
import com.theoplayer.android.api.event.player.SourceChangeEvent
import com.theoplayer.android.api.player.Player
import com.theoplayer.android.api.player.ReadyState
import com.theoplayer.android.api.source.SourceDescription
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.mockito.Answers
import org.mockito.MockedStatic
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class ConvivaHandlerTest {

    private val playerEvents = TestEventDispatcher<PlayerEvent<*>>()
    private lateinit var player: Player
    private lateinit var videoAnalytics: ConvivaVideoAnalytics
    private lateinit var convivaMock: MockedStatic<ConvivaAnalytics>
    private lateinit var theoAdsMock: MockedStatic<*>
    private lateinit var handler: ConvivaHandler

    private val sourceA: SourceDescription = mock()
    private val sourceB: SourceDescription = mock()
    private val sourceC: SourceDescription = mock()

    @Before
    fun setUp() {
        videoAnalytics = mock()
        val adAnalytics = mock<ConvivaAdAnalytics>()
        player = mock(defaultAnswer = Answers.RETURNS_DEEP_STUBS)
        whenever(player.source).thenReturn(null)
        whenever(player.readyState).thenReturn(ReadyState.HAVE_NOTHING)
        whenever(player.duration).thenReturn(Double.NaN)
        whenever(player.abr.abrStrategy.type).thenReturn(AbrStrategyType.BANDWIDTH)
        whenever(player.addEventListener(any<EventType<PlayerEvent<*>>>(), any())).thenAnswer {
            playerEvents.addEventListener(
                it.getArgument<EventType<PlayerEvent<*>>>(0),
                it.getArgument<EventListener<in PlayerEvent<*>>>(1)
            )
            null
        }
        convivaMock = mockStatic(ConvivaAnalytics::class.java)
        convivaMock.`when`<ConvivaVideoAnalytics> { ConvivaAnalytics.buildVideoAnalytics(any()) }
            .thenReturn(videoAnalytics)
        convivaMock.`when`<ConvivaAdAnalytics> { ConvivaAnalytics.buildAdAnalytics(any(), any()) }
            .thenReturn(adAnalytics)
        theoAdsMock = mockStatic(Class.forName("com.theoplayer.android.api.ads.theoads.TheoAdsIntegrationKt"))
        theoAdsMock.`when`<TheoAdsIntegration?> { player.theoAds }.thenThrow(IllegalStateException())

        handler = ConvivaHandler(mock<Context>(), player, mapOf(), ConvivaConfiguration("key", false, ""), null)
    }

    @After
    fun tearDown() {
        theoAdsMock.close()
        convivaMock.close()
    }

    private val pendingSources = ArrayDeque<SourceDescription?>()

    /** The source setter: `player.source` is empty until the SOURCECHANGE event of that source. */
    private fun setSource(source: SourceDescription?) {
        pendingSources.addLast(source)
        whenever(player.source).thenReturn(null)
        whenever(player.readyState).thenReturn(ReadyState.HAVE_NOTHING)
    }

    /** The player has the last assigned source by the time it dispatches the first SOURCECHANGE. */
    private fun exposeSource() {
        whenever(player.source).thenReturn(pendingSources.last())
    }

    private fun fireSourceChange() {
        exposeSource()
        val event = mock<SourceChangeEvent>()
        whenever(event.source).thenReturn(pendingSources.removeFirst())
        playerEvents.dispatchEvent(PlayerEventTypes.SOURCECHANGE, event)
    }

    private fun fireLoadedMetadata() {
        whenever(player.readyState).thenReturn(ReadyState.HAVE_METADATA)
        playerEvents.dispatchEvent(PlayerEventTypes.LOADEDMETADATA, mock<LoadedMetadataEvent>())
    }

    private fun firePlay() {
        playerEvents.dispatchEvent(PlayerEventTypes.PLAY, mock<PlayEvent>())
    }

    /** Sets a source and plays it, up to the point where it has data. */
    private fun play(source: SourceDescription) {
        setSource(source)
        fireSourceChange()
        firePlay()
        fireLoadedMetadata()
    }

    private fun lastContentInfo(): Map<String, Any> {
        val captor = argumentCaptor<Map<String, Any>>()
        verify(videoAnalytics, atLeastOnce()).setContentInfo(captor.capture())
        return captor.lastValue
    }

    @Test
    fun `metadata set right after the source setter is held until SOURCECHANGE`() {
        play(sourceA)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "A", "tagA" to "a"))
        clearInvocations(videoAnalytics)

        setSource(sourceB)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "B"))

        // Nothing reaches the session of source A, which is still open.
        verify(videoAnalytics, never()).setContentInfo(any())

        fireSourceChange()

        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).reportPlaybackEnded()
        order.verify(videoAnalytics).setContentInfo(any())
        val info = lastContentInfo()
        assertEquals("B", info[ConvivaSdkConstants.ASSET_NAME])
        assertFalse(info.containsKey("tagA"))
    }

    @Test
    fun `held metadata is part of the new session`() {
        play(sourceA)
        setSource(sourceB)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "B", "tagB" to "b"))
        fireSourceChange()
        clearInvocations(videoAnalytics)

        firePlay()

        val order = inOrder(videoAnalytics)
        order.verify(videoAnalytics).setContentInfo(any())
        order.verify(videoAnalytics).reportPlaybackRequested(any())
        val info = lastContentInfo()
        assertEquals("B", info[ConvivaSdkConstants.ASSET_NAME])
        assertEquals("b", info["tagB"])
    }

    @Test
    fun `metadata set before the first SOURCECHANGE is kept`() {
        setSource(sourceA)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "A"))
        fireSourceChange()
        firePlay()

        assertEquals("A", lastContentInfo()[ConvivaSdkConstants.ASSET_NAME])
    }

    @Test
    fun `metadata set in a SOURCECHANGE listener registered before the connector is held`() {
        play(sourceA)
        clearInvocations(videoAnalytics)

        // The application's listener runs before the connector's listener.
        setSource(sourceB)
        exposeSource()
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "B"))
        verify(videoAnalytics, never()).setContentInfo(any())
        fireSourceChange()

        assertEquals("B", lastContentInfo()[ConvivaSdkConstants.ASSET_NAME])
    }

    @Test
    fun `metadata set in a SOURCECHANGE listener registered after the connector is kept`() {
        play(sourceA)
        handler.setContentInfo(mapOf("tagA" to "a"))

        setSource(sourceB)
        fireSourceChange()
        clearInvocations(videoAnalytics)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "B"))

        val info = lastContentInfo()
        assertEquals("B", info[ConvivaSdkConstants.ASSET_NAME])
        assertFalse(info.containsKey("tagA"))
    }

    @Test
    fun `metadata is held when the same source object is assigned again`() {
        play(sourceA)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "first", "tagFirst" to "1"))
        clearInvocations(videoAnalytics)

        setSource(sourceA)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "second"))
        verify(videoAnalytics, never()).setContentInfo(any())
        fireSourceChange()

        val info = lastContentInfo()
        assertEquals("second", info[ConvivaSdkConstants.ASSET_NAME])
        assertFalse(info.containsKey("tagFirst"))
    }

    @Test
    fun `metadata is held until the last SOURCECHANGE when the source is replaced before it`() {
        play(sourceA)
        clearInvocations(videoAnalytics)

        setSource(sourceB)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "B"))
        setSource(sourceC)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "C"))

        // SOURCECHANGE of source B, which was already replaced by source C.
        fireSourceChange()
        verify(videoAnalytics, never()).setContentInfo(any())

        fireSourceChange()
        assertEquals("C", lastContentInfo()[ConvivaSdkConstants.ASSET_NAME])
    }

    @Test
    fun `held metadata is dropped when the source is removed`() {
        play(sourceA)
        setSource(null)
        handler.setContentInfo(mapOf("tagNone" to "x"))
        fireSourceChange()

        setSource(sourceB)
        handler.setContentInfo(mapOf(ConvivaSdkConstants.ASSET_NAME to "B"))
        fireSourceChange()

        val info = lastContentInfo()
        assertEquals("B", info[ConvivaSdkConstants.ASSET_NAME])
        assertFalse(info.containsKey("tagNone"))
    }

    @Test
    fun `metadata set during playback is sent right away`() {
        play(sourceA)
        clearInvocations(videoAnalytics)

        handler.setContentInfo(mapOf("tagA" to "a"))

        assertEquals("a", lastContentInfo()["tagA"])
    }
}
