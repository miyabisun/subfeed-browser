package dev.miyabisun.subfeedbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IdleVideoTest {
    @Test
    fun extractsRestorableVideoUrlFromCurrentOrFailedAddress() {
        assertEquals(
            "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
            restorableVideoUrl("https://m.youtube.com/watch?v=aqz-KE-bpKQ", null),
        )
        assertEquals(
            "https://m.youtube.com/watch?v=nextVideo",
            restorableVideoUrl("https://m.youtube.com/watch?v=prevVideo", "https://m.youtube.com/watch?v=nextVideo"),
        )
        assertEquals(
            "https://m.youtube.com/watch?v=offlineVideo",
            restorableVideoUrl(null, "https://m.youtube.com/watch?v=offlineVideo"),
        )
        assertEquals(
            "https://accounts.google.com/v3/signin",
            restorableVideoUrl("https://accounts.google.com/v3/signin", null),
        )
        assertEquals(
            "http://127.0.0.1:8080/video",
            restorableVideoUrl("http://127.0.0.1:8080/video", null),
        )
        assertNull(restorableVideoUrl(null, null))
        assertNull(restorableVideoUrl("about:blank", null))
        assertNull(restorableVideoUrl("", "   "))
        assertNull(restorableVideoUrl("javascript:void(0)", "about:blank"))
    }

    @Test
    fun schedulesTimerOnlyWhenPausedVideoSitsInBackgroundOutsidePip() {
        assertEquals(
            IdleVideoTimerAction.SCHEDULE,
            idleVideoTimerAction(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                timerArmed = false,
            ),
        )
        // Keeps existing schedule on redundant background events instead of resetting it.
        assertEquals(
            IdleVideoTimerAction.KEEP,
            idleVideoTimerAction(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                timerArmed = true,
            ),
        )
        // Never schedules while foreground, in PiP, playing audio in background, or browsing feed.
        assertEquals(
            IdleVideoTimerAction.KEEP,
            idleVideoTimerAction(
                windowVisible = true,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                timerArmed = false,
            ),
        )
        assertEquals(
            IdleVideoTimerAction.KEEP,
            idleVideoTimerAction(
                windowVisible = false,
                pip = true,
                hasVideo = true,
                mediaPlaying = false,
                timerArmed = false,
            ),
        )
        assertEquals(
            IdleVideoTimerAction.KEEP,
            idleVideoTimerAction(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = true,
                timerArmed = false,
            ),
        )
        assertEquals(
            IdleVideoTimerAction.KEEP,
            idleVideoTimerAction(
                windowVisible = false,
                pip = false,
                hasVideo = false,
                mediaPlaying = false,
                timerArmed = false,
            ),
        )
    }

    @Test
    fun cancelsArmedTimerOnForegroundPipPlaybackResumeOrVideoClose() {
        assertEquals(
            IdleVideoTimerAction.CANCEL,
            idleVideoTimerAction(
                windowVisible = true,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                timerArmed = true,
            ),
        )
        assertEquals(
            IdleVideoTimerAction.CANCEL,
            idleVideoTimerAction(
                windowVisible = false,
                pip = true,
                hasVideo = true,
                mediaPlaying = false,
                timerArmed = true,
            ),
        )
        assertEquals(
            IdleVideoTimerAction.CANCEL,
            idleVideoTimerAction(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = true,
                timerArmed = true,
            ),
        )
        assertEquals(
            IdleVideoTimerAction.CANCEL,
            idleVideoTimerAction(
                windowVisible = false,
                pip = false,
                hasVideo = false,
                mediaPlaying = false,
                timerArmed = true,
            ),
        )
    }

    @Test
    fun releasesOnTimeoutOnlyWhenEligibleAndDeadlineReached() {
        assertEquals(
            IdleVideoTimeoutOutcome.Release(
                savedUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
                nextFront = Screen.VIDEO,
            ),
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                videoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
                failedUrl = null,
                nowElapsedMs = 200_000L,
                deadlineElapsedMs = 200_000L,
            ),
        )
        assertEquals(
            IdleVideoTimeoutOutcome.Release(
                savedUrl = "https://m.youtube.com/watch?v=failed",
                nextFront = Screen.VIDEO,
            ),
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                videoUrl = null,
                failedUrl = "https://m.youtube.com/watch?v=failed",
                nowElapsedMs = 250_000L,
                deadlineElapsedMs = 200_000L,
            ),
        )
        // Without a valid URL, release falls back directly to the feed.
        assertEquals(
            IdleVideoTimeoutOutcome.Release(
                savedUrl = null,
                nextFront = Screen.FEED,
            ),
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                videoUrl = "about:blank",
                failedUrl = null,
                nowElapsedMs = 200_001L,
                deadlineElapsedMs = 200_000L,
            ),
        )
    }

    @Test
    fun ignoresStaleOrIneligibleTimeoutCallbacks() {
        // Early/stale alarm before current deadline.
        assertEquals(
            IdleVideoTimeoutOutcome.Ignore,
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                videoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
                failedUrl = null,
                nowElapsedMs = 199_999L,
                deadlineElapsedMs = 200_000L,
            ),
        )
        // Cancelled timer (no deadline).
        assertEquals(
            IdleVideoTimeoutOutcome.Ignore,
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                videoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
                failedUrl = null,
                nowElapsedMs = 200_000L,
                deadlineElapsedMs = null,
            ),
        )
        // Foreground, PiP, playing, or already closed.
        assertEquals(
            IdleVideoTimeoutOutcome.Ignore,
            idleVideoTimeoutOutcome(
                windowVisible = true,
                pip = false,
                hasVideo = true,
                mediaPlaying = false,
                videoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
                failedUrl = null,
                nowElapsedMs = 200_000L,
                deadlineElapsedMs = 200_000L,
            ),
        )
        assertEquals(
            IdleVideoTimeoutOutcome.Ignore,
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = true,
                hasVideo = true,
                mediaPlaying = false,
                videoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
                failedUrl = null,
                nowElapsedMs = 200_000L,
                deadlineElapsedMs = 200_000L,
            ),
        )
        assertEquals(
            IdleVideoTimeoutOutcome.Ignore,
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = false,
                hasVideo = true,
                mediaPlaying = true,
                videoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
                failedUrl = null,
                nowElapsedMs = 200_000L,
                deadlineElapsedMs = 200_000L,
            ),
        )
        assertEquals(
            IdleVideoTimeoutOutcome.Ignore,
            idleVideoTimeoutOutcome(
                windowVisible = false,
                pip = false,
                hasVideo = false,
                mediaPlaying = false,
                videoUrl = null,
                failedUrl = null,
                nowElapsedMs = 200_000L,
                deadlineElapsedMs = 200_000L,
            ),
        )
    }

    @Test
    fun restoresReleasedVideoOnlyWhenForegroundUncoveredAndMissingSession() {
        assertEquals(
            IdleVideoRestoreAction.Restore("https://m.youtube.com/watch?v=aqz-KE-bpKQ"),
            idleVideoRestoreAction(
                windowVisible = true,
                front = Screen.VIDEO,
                hasVideo = false,
                hasPopup = false,
                suspendedVideoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
            ),
        )
        // Missing or invalid URL falls back to feed.
        assertEquals(
            IdleVideoRestoreAction.FallbackToFeed,
            idleVideoRestoreAction(
                windowVisible = true,
                front = Screen.VIDEO,
                hasVideo = false,
                hasPopup = false,
                suspendedVideoUrl = null,
            ),
        )
        assertEquals(
            IdleVideoRestoreAction.FallbackToFeed,
            idleVideoRestoreAction(
                windowVisible = true,
                front = Screen.VIDEO,
                hasVideo = false,
                hasPopup = false,
                suspendedVideoUrl = "about:blank",
            ),
        )
        // Does nothing while still in background, covered by popup, on feed, or session already exists.
        assertEquals(
            IdleVideoRestoreAction.None,
            idleVideoRestoreAction(
                windowVisible = false,
                front = Screen.VIDEO,
                hasVideo = false,
                hasPopup = false,
                suspendedVideoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
            ),
        )
        assertEquals(
            IdleVideoRestoreAction.None,
            idleVideoRestoreAction(
                windowVisible = true,
                front = Screen.VIDEO,
                hasVideo = false,
                hasPopup = true,
                suspendedVideoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
            ),
        )
        assertEquals(
            IdleVideoRestoreAction.None,
            idleVideoRestoreAction(
                windowVisible = true,
                front = Screen.VIDEO,
                hasVideo = true,
                hasPopup = false,
                suspendedVideoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
            ),
        )
        assertEquals(
            IdleVideoRestoreAction.None,
            idleVideoRestoreAction(
                windowVisible = true,
                front = Screen.FEED,
                hasVideo = false,
                hasPopup = false,
                suspendedVideoUrl = "https://m.youtube.com/watch?v=aqz-KE-bpKQ",
            ),
        )
    }
}
