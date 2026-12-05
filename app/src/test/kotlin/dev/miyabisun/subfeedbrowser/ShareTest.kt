package dev.miyabisun.subfeedbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareTest {
    @Test
    fun joinsTextAndUrlWhenBothAreGiven() {
        assertEquals(
            ShareContent(subject = "Video Title", body = "Check this out\nhttps://youtu.be/abc"),
            shareContent(title = "Video Title", text = "Check this out", uri = "https://youtu.be/abc"),
        )
    }

    @Test
    fun avoidsRepeatingUrlAlreadyInsideText() {
        assertEquals(
            ShareContent(subject = "Video Title", body = "Watch https://youtu.be/abc now"),
            shareContent(title = "Video Title", text = "Watch https://youtu.be/abc now", uri = "https://youtu.be/abc"),
        )
    }

    @Test
    fun sharesUrlAloneWithTitleAsSubject() {
        assertEquals(
            ShareContent(subject = "Big Buck Bunny", body = "https://youtu.be/aqz-KE-bpKQ"),
            shareContent(title = "Big Buck Bunny", text = null, uri = "https://youtu.be/aqz-KE-bpKQ"),
        )
    }

    @Test
    fun fallsBackToTitleAsBodyWhenTextAndUrlAreMissing() {
        assertEquals(
            ShareContent(subject = null, body = "Only Title"),
            shareContent(title = "  Only Title  ", text = "  ", uri = ""),
        )
    }

    @Test
    fun returnsNullWhenEverythingIsBlank() {
        assertNull(shareContent(title = null, text = null, uri = null))
        assertNull(shareContent(title = "  ", text = "\n", uri = ""))
    }
}
