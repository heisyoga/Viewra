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

    @Test fun `refuses unsafe or foreign links`() {
        listOf(
            null, "", "https://tilvids.com/w/ueTPWFuRseok2jWrq4fwTx", "http://www.youtube.com/watch?v=aqz-KE-bpKQ", "javascript:alert(1)", "file:///data/data/x", "content://x/y",
            "https://user:pw@www.youtube.com/watch?v=aqz-KE-bpKQ", "https://www.youtube.com:8443/watch?v=aqz-KE-bpKQ",
            "https://192.168.1.1/watch?v=aqz-KE-bpKQ", "https://youtube.com.evil.example/watch?v=aqz-KE-bpKQ",
            "https://www.youtube.com/watch?v=short", "https://www.youtube.com/watch?v=aqz-KE-bpKQ%22onload", "https://evil.example/w/../../x", "viewra://settings",
        ).forEach { assertNull("$it", Links.parse(it)) }
    }
}
