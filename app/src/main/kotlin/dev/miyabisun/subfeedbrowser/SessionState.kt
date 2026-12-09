package dev.miyabisun.subfeedbrowser

/** Desired GeckoSession active flags and priority screen for the current UI state. */
data class SessionActivity(
    val feedActive: Boolean,
    val videoActive: Boolean,
    val popupActive: Boolean,
    val priority: Screen,
)

/**
 * Decides which GeckoSessions must remain active and which screen gets high priority.
 *
 * - In PiP, only the playing video stays active so the hidden feed consumes no timers or paints.
 * - Behind a Google popup, the feed stays active so `window.opener` can receive the auth result.
 * - Behind a full-screen/staged/zero-kept video, the feed stays active briefly during `feedGrace`
 *   so an in-flight mark-as-watched request finishes, and stays active if the video failed to load.
 */
fun sessionActivity(
    windowVisible: Boolean,
    pip: Boolean,
    screen: Screen,
    hasVideo: Boolean,
    hasPopup: Boolean,
    feedVisible: Boolean,
    feedGrace: Boolean,
    videoFailed: Boolean,
    mediaPlaying: Boolean,
): SessionActivity {
    val popupActive = windowVisible && !pip && hasPopup && screen == Screen.POPUP
    val videoActive =
        hasVideo && ((windowVisible && screen == Screen.VIDEO) || shouldKeepMediaActive(Screen.VIDEO, mediaPlaying))
    val feedActive =
        windowVisible &&
            !pip &&
            (screen == Screen.FEED || screen == Screen.POPUP || feedVisible || feedGrace || videoFailed)
    val priority = if (pip && hasVideo) Screen.VIDEO else screen
    return SessionActivity(
        feedActive = feedActive,
        videoActive = videoActive,
        popupActive = popupActive,
        priority = priority,
    )
}

/** Snapshot of inputs to `setPictureInPictureParams` so identical updates are skipped. */
data class PipParamsState(
    val autoEnter: Boolean,
    val playing: Boolean,
    val width: Int,
    val height: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** Snapshot of root padding values so redundant `setPadding` calls are skipped. */
data class PaddingState(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)
