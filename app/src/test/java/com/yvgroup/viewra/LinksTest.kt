package com.yvgroup.viewra

import com.yvgroup.viewra.core.net.Link
import com.yvgroup.viewra.core.net.Links
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinksTest {
    @Test fun `recognises YouTube links in every common shape`() {
        val expected = Link.YouTube("aqz-KE-bpKQ")
        listOf(
            "https://www.youtube.com/watch?v=aqz-KE-bpKQ", "https://m.youtube.com/watch?app=x&v=aqz-KE-bpKQ&t=3",
            "https://youtu.be/aqz-KE-bpKQ?si=abc", "https://youtube.com/shorts/aqz-KE-bpKQ", "Look: https://youtu.be/aqz-KE-bpKQ now",
        ).forEach { assertEquals(it, expected, Links.parse(it)) }
    }

    @Test fun `recognises PeerTube links`() {
        assertEquals(Link.Video("tilvids.com", "ueTPWFuRseok2jWrq4fwTx"), Links.parse("https://tilvids.com/w/ueTPWFuRseok2jWrq4fwTx"))
        assertEquals(Link.Video("video.blender.org", "7ad3cbee-fe5f-41c2-93ea-b108986939f4"),
            Links.parse("https://video.blender.org/videos/watch/7ad3cbee-fe5f-41c2-93ea-b108986939f4"))
    }

    @Test fun `refuses unsafe or foreign links`() {
        listOf(
            null, "", "http://www.youtube.com/watch?v=aqz-KE-bpKQ", "javascript:alert(1)", "file:///data/data/x", "content://x/y",
            "https://user:pw@tilvids.com/w/ueTPWFuRseok2jWrq4fwTx", "https://tilvids.com:8443/w/ueTPWFuRseok2jWrq4fwTx",
            "https://192.168.1.1/w/ueTPWFuRseok2jWrq4fwTx", "https://router.local/w/ueTPWFuRseok2jWrq4fwTx",
            "https://www.youtube.com/watch?v=short", "https://www.youtube.com/watch?v=aqz-KE-bpKQ%22onload", "https://evil.example/w/../../x", "viewra://settings",
        ).forEach { assertNull("$it", Links.parse(it)) }
    }

    @Test fun `only public host names are accepted as a server`() {
        assertEquals("video.blender.org", Links.cleanHost(" HTTPS://Video.Blender.org/ "))
        listOf("localhost", "10.0.0.2", "[::1]", "nas.lan", "a b.com", "x.com/path", "x.com:80", "user@x.com", "-x.com", "").forEach { assertNull(it, Links.cleanHost(it)) }
    }
}
