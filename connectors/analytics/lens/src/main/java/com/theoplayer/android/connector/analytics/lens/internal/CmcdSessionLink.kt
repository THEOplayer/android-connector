package com.theoplayer.android.connector.analytics.lens.internal

import com.theoplayer.android.api.player.Player

/**
 * THEOplayer's `player.cmcd.lensSessionId`, which links the player's own CMCD reporting to the Lens session (`lsid`).
 * THEOplayer versions before 11.16.0 don't have it, and then this does nothing.
 */
internal class CmcdSessionLink(player: Player) {
    private val cmcd = ifAvailable { player.cmcd }

    fun set(sessionId: String?) {
        cmcd?.lensSessionId = sessionId
    }
}
