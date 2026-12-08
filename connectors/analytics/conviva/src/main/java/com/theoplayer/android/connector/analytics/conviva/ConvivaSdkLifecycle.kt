package com.theoplayer.android.connector.analytics.conviva

import android.content.Context
import com.conviva.sdk.ConvivaAnalytics

/**
 * The Conviva SDK is a process-wide singleton, shared by all connectors.
 * It is initialised by the first connector, and released when the last one is destroyed.
 */
internal object ConvivaSdkLifecycle {
    private var users = 0

    @Synchronized
    fun acquire(appContext: Context, customerKey: String, options: Map<String, Any>) {
        if (users == 0) {
            ConvivaAnalytics.init(appContext, customerKey, options)
        }
        users++
    }

    @Synchronized
    fun release() {
        if (users == 0) {
            return
        }
        users--
        if (users == 0) {
            ConvivaAnalytics.release()
        }
    }
}
