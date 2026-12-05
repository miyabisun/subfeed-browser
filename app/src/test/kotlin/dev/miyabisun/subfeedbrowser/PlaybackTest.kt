package dev.miyabisun.subfeedbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTest {
    @Test
    fun entersPipOnlyWhenEnabledOnAnActivePlayingVideo() {
        assertTrue(shouldAutoEnterPip(enabled = true, screen = Screen.VIDEO, playing = true, hasFailure = false))
        assertFalse(shouldAutoEnterPip(enabled = false, screen = Screen.VIDEO, playing = true, hasFailure = false))
        assertFalse(shouldAutoEnterPip(enabled = true, screen = Screen.FEED, playing = true, hasFailure = false))
        assertFalse(shouldAutoEnterPip(enabled = true, screen = Screen.POPUP, playing = true, hasFailure = false))
        assertFalse(shouldAutoEnterPip(enabled = true, screen = Screen.VIDEO, playing = false, hasFailure = false))
        assertFalse(shouldAutoEnterPip(enabled = true, screen = Screen.VIDEO, playing = true, hasFailure = true))
    }

    @Test
    fun computesSafeAndroidPipAspectRatio() {
        assertEquals(16 to 9, pipAspectRatio(0, 0))
        assertEquals(16 to 9, pipAspectRatio(-100, 100))
        assertEquals(1920 to 1080, pipAspectRatio(1920, 1080))
        assertEquals(1080 to 1920, pipAspectRatio(1080, 1920))
        // Android rejects ratios outside [1/2.39, 2.39]
        assertEquals(239 to 100, pipAspectRatio(5000, 100))
        assertEquals(100 to 239, pipAspectRatio(100, 5000))
    }

    @Test
    fun keepsMediaActiveOnlyForPlayingVideoScreen() {
        assertTrue(shouldKeepMediaActive(Screen.VIDEO, playing = true))
        assertFalse(shouldKeepMediaActive(Screen.VIDEO, playing = false))
        assertFalse(shouldKeepMediaActive(Screen.FEED, playing = true))
        assertFalse(shouldKeepMediaActive(Screen.POPUP, playing = true))
    }

    @Test
    fun choosesPlaybackNotificationTitleWithFallback() {
        assertEquals("Big Buck Bunny", playbackNotificationTitle("  Big Buck Bunny  ", "YouTube"))
        assertEquals("YouTube", playbackNotificationTitle("   ", "YouTube"))
        assertEquals("YouTube", playbackNotificationTitle(null, "YouTube"))
    }
}
