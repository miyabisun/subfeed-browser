package dev.miyabisun.subfeedbrowser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives the inexact background alarm so Android unfreezes a cached process long enough to close
 * an unused YouTube GeckoSession. Does nothing if the browser is not currently running.
 */
class IdleVideoReleaseReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != ACTION_RELEASE_IDLE_VIDEO) return
        Browser.releaseIdleVideoIfRunning()
    }

    companion object {
        const val ACTION_RELEASE_IDLE_VIDEO = "dev.miyabisun.subfeedbrowser.action.RELEASE_IDLE_VIDEO"
    }
}
