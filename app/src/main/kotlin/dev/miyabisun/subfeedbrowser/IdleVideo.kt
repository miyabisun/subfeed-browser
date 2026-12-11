package dev.miyabisun.subfeedbrowser

/** Wait time before releasing a paused video session sitting in the background (3 minutes). */
const val IDLE_VIDEO_RELEASE_MS = 3 * 60 * 1_000L

/** Whether the background idle video release timer should be armed, cancelled, or kept as is. */
enum class IdleVideoTimerAction { SCHEDULE, CANCEL, KEEP }

/** Outcome when an idle video release timer callback fires. */
sealed interface IdleVideoTimeoutOutcome {
    /** Conditions no longer hold or the active deadline has not arrived; leave the session alone. */
    data object Ignore : IdleVideoTimeoutOutcome

    /** Close the video session and remember [savedUrl], or fall back to [Screen.FEED] when null. */
    data class Release(
        val savedUrl: String?,
        val nextFront: Screen,
    ) : IdleVideoTimeoutOutcome
}

/** What to do with a released video screen when the UI can show it again. */
sealed interface IdleVideoRestoreAction {
    /** Nothing to restore. */
    data object None : IdleVideoRestoreAction

    /** Recreate the video session and load [url]. */
    data class Restore(
        val url: String,
    ) : IdleVideoRestoreAction

    /** No valid URL was kept for a missing video screen; return to [Screen.FEED]. */
    data object FallbackToFeed : IdleVideoRestoreAction
}

/**
 * Picks the web address to restore after releasing an idle video session, or null when no valid
 * http(s) address is known.
 */
fun restorableVideoUrl(
    url: String?,
    failedUrl: String?,
): String? =
    listOfNotNull(failedUrl, url)
        .firstOrNull { candidate -> WebAddress.parse(candidate) != null }

/**
 * Decides whether a paused video session sitting in the background should arm, cancel, or keep
 * its release timer.
 *
 * Only eligible when the window is gone, not in PiP, a live video session exists, and media is
 * not playing. Keeping an already armed timer avoids resetting the countdown on redundant events.
 */
fun idleVideoTimerAction(
    windowVisible: Boolean,
    pip: Boolean,
    hasVideo: Boolean,
    mediaPlaying: Boolean,
    timerArmed: Boolean,
): IdleVideoTimerAction {
    val eligible = isIdleVideoEligible(windowVisible, pip, hasVideo, mediaPlaying)
    return when {
        eligible && !timerArmed -> IdleVideoTimerAction.SCHEDULE
        !eligible && timerArmed -> IdleVideoTimerAction.CANCEL
        else -> IdleVideoTimerAction.KEEP
    }
}

/**
 * Decides whether a timer callback should close the idle video session and what screen state
 * remains afterward.
 */
fun idleVideoTimeoutOutcome(
    windowVisible: Boolean,
    pip: Boolean,
    hasVideo: Boolean,
    mediaPlaying: Boolean,
    videoUrl: String?,
    failedUrl: String?,
    nowElapsedMs: Long,
    deadlineElapsedMs: Long?,
): IdleVideoTimeoutOutcome {
    if (!isIdleVideoEligible(windowVisible, pip, hasVideo, mediaPlaying)) {
        return IdleVideoTimeoutOutcome.Ignore
    }
    if (deadlineElapsedMs == null || nowElapsedMs < deadlineElapsedMs) {
        return IdleVideoTimeoutOutcome.Ignore
    }
    val saved = restorableVideoUrl(videoUrl, failedUrl)
    val nextFront = if (saved != null) Screen.VIDEO else Screen.FEED
    return IdleVideoTimeoutOutcome.Release(savedUrl = saved, nextFront = nextFront)
}

/**
 * Decides whether returning to the UI should recreate a previously released video session or fall
 * back to the feed.
 */
fun idleVideoRestoreAction(
    windowVisible: Boolean,
    front: Screen,
    hasVideo: Boolean,
    hasPopup: Boolean,
    suspendedVideoUrl: String?,
): IdleVideoRestoreAction {
    if (!windowVisible || front != Screen.VIDEO || hasVideo || hasPopup) {
        return IdleVideoRestoreAction.None
    }
    val url = suspendedVideoUrl?.takeIf { WebAddress.parse(it) != null }
    return if (url != null) {
        IdleVideoRestoreAction.Restore(url)
    } else {
        IdleVideoRestoreAction.FallbackToFeed
    }
}

private fun isIdleVideoEligible(
    windowVisible: Boolean,
    pip: Boolean,
    hasVideo: Boolean,
    mediaPlaying: Boolean,
): Boolean = !windowVisible && !pip && hasVideo && !mediaPlaying
