package dev.miyabisun.subfeedbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateTest {
    @Test
    fun activatesOnlyFeedWhenBrowsingFeed() {
        val state =
            sessionActivity(
                windowVisible = true,
                pip = false,
                screen = Screen.FEED,
                hasVideo = false,
                hasPopup = false,
                feedVisible = true,
                feedGrace = false,
                videoFailed = false,
                mediaPlaying = false,
            )
        assertEquals(
            SessionActivity(
                feedActive = true,
                videoActive = false,
                popupActive = false,
                priority = Screen.FEED,
            ),
            state,
        )
    }

    @Test
    fun keepsFeedActiveWhileHeaderIsVisibleAboveVideo() {
        val state =
            sessionActivity(
                windowVisible = true,
                pip = false,
                screen = Screen.VIDEO,
                hasVideo = true,
                hasPopup = false,
                feedVisible = true,
                feedGrace = false,
                videoFailed = false,
                mediaPlaying = true,
            )
        assertEquals(
            SessionActivity(
                feedActive = true,
                videoActive = true,
                popupActive = false,
                priority = Screen.VIDEO,
            ),
            state,
        )
    }

    @Test
    fun suspendsFeedDuringFullScreenStageOrZeroKeptAfterGracePeriod() {
        val duringGrace =
            sessionActivity(
                windowVisible = true,
                pip = false,
                screen = Screen.VIDEO,
                hasVideo = true,
                hasPopup = false,
                feedVisible = false,
                feedGrace = true,
                videoFailed = false,
                mediaPlaying = true,
            )
        assertTrue(duringGrace.feedActive)
        assertTrue(duringGrace.videoActive)

        val afterGrace =
            sessionActivity(
                windowVisible = true,
                pip = false,
                screen = Screen.VIDEO,
                hasVideo = true,
                hasPopup = false,
                feedVisible = false,
                feedGrace = false,
                videoFailed = false,
                mediaPlaying = true,
            )
        assertFalse(afterGrace.feedActive)
        assertTrue(afterGrace.videoActive)
        assertEquals(Screen.VIDEO, afterGrace.priority)
    }

    @Test
    fun keepsFeedActiveDuringVideoLoadFailureSoFeedStaysResponsive() {
        val state =
            sessionActivity(
                windowVisible = true,
                pip = false,
                screen = Screen.VIDEO,
                hasVideo = true,
                hasPopup = false,
                feedVisible = false,
                feedGrace = false,
                videoFailed = true,
                mediaPlaying = false,
            )
        assertTrue(state.feedActive)
        assertTrue(state.videoActive)
    }

    @Test
    fun suspendsFeedInPictureInPictureMode() {
        val state =
            sessionActivity(
                windowVisible = true,
                pip = true,
                screen = Screen.VIDEO,
                hasVideo = true,
                hasPopup = false,
                feedVisible = false,
                feedGrace = true,
                videoFailed = false,
                mediaPlaying = true,
            )
        assertFalse(state.feedActive)
        assertTrue(state.videoActive)
        assertFalse(state.popupActive)
        assertEquals(Screen.VIDEO, state.priority)
    }

    @Test
    fun keepsFeedActiveBehindGooglePopupSoOpenerReceivesReply() {
        val withPlayingVideo =
            sessionActivity(
                windowVisible = true,
                pip = false,
                screen = Screen.POPUP,
                hasVideo = true,
                hasPopup = true,
                feedVisible = false,
                feedGrace = false,
                videoFailed = false,
                mediaPlaying = true,
            )
        assertTrue(withPlayingVideo.feedActive)
        assertTrue(withPlayingVideo.popupActive)
        assertTrue(withPlayingVideo.videoActive)
        assertEquals(Screen.POPUP, withPlayingVideo.priority)

        val withPausedVideo =
            sessionActivity(
                windowVisible = true,
                pip = false,
                screen = Screen.POPUP,
                hasVideo = true,
                hasPopup = true,
                feedVisible = false,
                feedGrace = false,
                videoFailed = false,
                mediaPlaying = false,
            )
        assertTrue(withPausedVideo.feedActive)
        assertTrue(withPausedVideo.popupActive)
        assertFalse(withPausedVideo.videoActive)
    }

    @Test
    fun keepsOnlyPlayingVideoActiveWhenWindowStops() {
        val playing =
            sessionActivity(
                windowVisible = false,
                pip = false,
                screen = Screen.VIDEO,
                hasVideo = true,
                hasPopup = true,
                feedVisible = false,
                feedGrace = true,
                videoFailed = false,
                mediaPlaying = true,
            )
        assertFalse(playing.feedActive)
        assertTrue(playing.videoActive)
        assertFalse(playing.popupActive)

        val paused =
            sessionActivity(
                windowVisible = false,
                pip = false,
                screen = Screen.VIDEO,
                hasVideo = true,
                hasPopup = false,
                feedVisible = false,
                feedGrace = false,
                videoFailed = false,
                mediaPlaying = false,
            )
        assertFalse(paused.feedActive)
        assertFalse(paused.videoActive)
    }

    @Test
    fun detectsPipAndPaddingStateChangesByValueEquality() {
        val pip1 =
            PipParamsState(
                autoEnter = true,
                playing = true,
                width = 16,
                height = 9,
                left = 0,
                top = 100,
                right = 1080,
                bottom = 2400,
            )
        val pip2 = pip1.copy()
        val pip3 = pip1.copy(playing = false)
        assertEquals(pip1, pip2)
        assertFalse(pip1 == pip3)

        val pad1 = PaddingState(left = 0, top = 91, right = 0, bottom = 138)
        val pad2 = PaddingState(left = 0, top = 91, right = 0, bottom = 138)
        val pad3 = PaddingState(left = 0, top = 0, right = 0, bottom = 0)
        assertEquals(pad1, pad2)
        assertFalse(pad1 == pad3)
    }
}
