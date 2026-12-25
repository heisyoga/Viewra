package com.yvgroup.viewra

import com.yvgroup.viewra.core.update.Releases
import com.yvgroup.viewra.ui.player.EndScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val sha = "a".repeat(64)
    private fun release(v: String, draft: Boolean = false, url: String = "https://github.com/heisyoga/Viewra/releases/download/v$v/Viewra-v$v.apk", digest: String = "sha256:$sha", body: String = "") =
        """{"tag_name":"v$v","draft":$draft,"prerelease":true,"body":"$body","assets":[
            {"name":"Viewra-v$v.apk.sha256","size":90,"digest":"sha256:$sha","browser_download_url":"$url.sha256"},
            {"name":"Viewra-v$v.apk","size":6000000,"digest":"$digest","browser_download_url":"$url"}]}"""

    @Test fun `versions follow semantic order`() {
        val order = listOf("0.2.0-alpha", "0.3.0-alpha", "0.3.0-alpha.2", "0.3.0-alpha.10", "0.3.0-beta", "0.3.0", "0.3.1-alpha", "0.10.0", "1.0.0")
        order.forEachIndexed { i, a -> order.forEachIndexed { j, b -> assertEquals("$a $b", i.compareTo(j), Releases.compare(a, b).coerceIn(-1, 1)) } }
    }

    @Test fun `finds the newest pre-release in any order`() {
        val json = "[${release("0.2.0-alpha")},${release("0.4.0-alpha")},${release("0.3.0-alpha")}]"
        assertEquals("0.4.0-alpha", Releases.newer(json, "0.2.0-alpha")!!.version)
        assertNull(Releases.newer(json, "0.4.0-alpha"))
    }

    @Test fun `only the new release is left`() = assertEquals("0.4.0", Releases.newer("[${release("0.4.0")}]", "0.3.0-alpha")!!.version)

    @Test fun `drafts, foreign links, missing checksums and nonsense are ignored`() {
        val bad = listOf(release("9.0.0", draft = true), release("9.0.0", url = "https://github.com/someone/Viewra/releases/download/x.apk"),
            release("9.0.0", url = "http://github.com/heisyoga/Viewra/releases/download/x.apk"), release("9.0.0", digest = "null"), release("latest"), "{}", "7")
        bad.forEach { assertNull(it, Releases.newer("[$it]", "0.3.0-alpha")) }
        assertNull(Releases.newer("""{"message":"API rate limit exceeded"}""", "0.3.0-alpha"))
    }

    @Test fun `notes become plain text`() {
        val r = Releases.newer("[${release("1.0.0", body = "## New\\r\\n\\r\\n- **Fast** [docs](https://x.y) `code`")}]", "0.3.0")!!
        assertEquals("New\n\n• Fast docs code", r.notes)
    }

    @Test fun `end suggestions come late and never cover short clips`() {
        assertTrue(EndScreen.due(14_000, 600_000, false))
        assertFalse(EndScreen.due(16_000, 600_000, false))
        assertFalse(EndScreen.due(5_000, 30_000, false))
        assertFalse(EndScreen.due(12_000, 60_000, false))
        assertFalse(EndScreen.due(0, 0, false))
        assertTrue(EndScreen.due(0, 30_000, true))
    }
}
