package com.theoplayer.android.connector.analytics.lens.internal

/** Runs [block], or returns null when the THEOplayer in use is older than the API it calls. */
internal inline fun <T> ifAvailable(block: () -> T): T? =
    try {
        block()
    } catch (_: LinkageError) {
        null
    }
