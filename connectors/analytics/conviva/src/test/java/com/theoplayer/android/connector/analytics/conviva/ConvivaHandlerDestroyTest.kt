package com.theoplayer.android.connector.analytics.conviva

import android.content.Context
import com.conviva.sdk.ConvivaAdAnalytics
import com.conviva.sdk.ConvivaAnalytics
import com.conviva.sdk.ConvivaVideoAnalytics
import com.theoplayer.android.api.player.Player
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.Answers
import org.mockito.MockedStatic
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull

class ConvivaHandlerDestroyTest {

    private val context: Context = mock(Context::class.java)
    private val config = ConvivaConfiguration("customerKey", null, null)
    private val videoAnalytics = mutableListOf<ConvivaVideoAnalytics>()
    private val adAnalytics = mutableListOf<ConvivaAdAnalytics>()
    private lateinit var conviva: MockedStatic<ConvivaAnalytics>
    private lateinit var theoAds: MockedStatic<*>

    @Before
    fun setUp() {
        conviva = mockStatic(ConvivaAnalytics::class.java)
        conviva.`when`<ConvivaVideoAnalytics> { ConvivaAnalytics.buildVideoAnalytics(any()) }
            .thenAnswer { mock(ConvivaVideoAnalytics::class.java).also(videoAnalytics::add) }
        conviva.`when`<ConvivaAdAnalytics> { ConvivaAnalytics.buildAdAnalytics(any(), any()) }
            .thenAnswer { mock(ConvivaAdAnalytics::class.java).also(adAnalytics::add) }
        theoAds = mockStatic(Class.forName("com.theoplayer.android.api.ads.theoads.TheoAdsIntegrationKt"))
    }

    @After
    fun tearDown() {
        theoAds.close()
        conviva.close()
    }

    private fun createHandler() = ConvivaHandler(
        context, mock(Player::class.java, Answers.RETURNS_DEEP_STUBS), mapOf(), config, null
    )

    @Test
    fun `the Conviva SDK is initialised once and released with the last connector`() {
        val first = createHandler()
        val second = createHandler()
        conviva.verify({ ConvivaAnalytics.init(any(), any(), anyOrNull<Map<String, Any>>()) }, times(1))

        first.destroy()
        // Destroying twice must not release on behalf of the other connector.
        first.destroy()

        verify(videoAnalytics[0], times(1)).release()
        verify(adAnalytics[0], times(1)).release()
        verify(videoAnalytics[1], never()).release()
        conviva.verify({ ConvivaAnalytics.release() }, never())

        second.destroy()

        verify(videoAnalytics[1], times(1)).release()
        verify(adAnalytics[1], times(1)).release()
        conviva.verify({ ConvivaAnalytics.release() }, times(1))

        // A connector created afterwards initialises the SDK again.
        createHandler().destroy()
        conviva.verify({ ConvivaAnalytics.init(any(), any(), anyOrNull<Map<String, Any>>()) }, times(2))
        conviva.verify({ ConvivaAnalytics.release() }, times(2))
    }
}
