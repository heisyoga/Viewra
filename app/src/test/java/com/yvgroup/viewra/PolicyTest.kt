package com.yvgroup.viewra

import com.yvgroup.viewra.core.data.CrashLog
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.Profile
import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.model.StreamFile
import com.yvgroup.viewra.core.playback.QualityPolicy
import com.yvgroup.viewra.core.provider.ContentRepository
import com.yvgroup.viewra.core.provider.channelKey
import com.yvgroup.viewra.ui.library.CollectionFragment.Companion.moved
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {
    private fun f(h: Int, fps: Int = 30) = StreamFile(h, fps, "https://x/$h-$fps", 1)

    @Test fun `defaults match the balanced baseline`() {
        val s = UserSettings()
        assertEquals(720, QualityPolicy.maxHeight(s, metered = false, shorts = false))
        assertEquals(30, s.maxFps)
        assertFalse(s.autoplayNext || s.feedPreview || s.updates)
        assertEquals(com.yvgroup.viewra.core.data.Diagnostics.OFF, s.diagnostics)
    }

    @Test fun `mobile cap only lowers quality`() {
        val s = UserSettings(profile = Profile.EFFICIENCY, mobileHeight = 1080)
        assertEquals(480, QualityPolicy.maxHeight(s, metered = true, shorts = false))
        assertEquals(480, QualityPolicy.maxHeight(UserSettings(), metered = true, shorts = false))
        assertEquals(2160, QualityPolicy.maxHeight(UserSettings(maxHeight = 2160, mobileHeight = 0), metered = true, shorts = false))
    }

    @Test fun `picks the best file within limits and never fails for being too good`() {
        val files = listOf(f(2160), f(1080), f(720, 60), f(720), f(360))
        assertEquals(f(720), QualityPolicy.pick(files, 720, 30))
        assertEquals(f(720, 60), QualityPolicy.pick(files, 720, 0))
        assertEquals(f(1080), QualityPolicy.pick(listOf(f(2160), f(1080)), 480, 30))
        assertNull(QualityPolicy.pick(emptyList(), 720, 30))
    }

    @Test fun `size box admits the nominal height in any shape and rejects the next step`() {
        for ((h, next) in listOf(480 to 720, 720 to 1080, 1080 to 1440)) {
            val (w, tall) = QualityPolicy.box(h)
            fun fits(x: Int, y: Int) = x <= w && y <= tall
            assertTrue("$h wide", fits(h * 16 / 9, h))
            assertTrue("$h 21:9", fits(h * 21 / 9, h))
            assertTrue("$h portrait", fits(h, h * 16 / 9))
            assertFalse("$next wide", fits(next * 16 / 9, next))
            assertFalse("$next portrait", fits(next, next * 16 / 9))
        }
    }

    @Test fun `resume skips the first seconds and finished videos`() {
        assertEquals(0, LibraryRepository.resumeFrom(4_000, 600_000))
        assertEquals(300_000, LibraryRepository.resumeFrom(300_000, 600_000))
        assertEquals(0, LibraryRepository.resumeFrom(590_000, 600_000))
        assertEquals(40_000, LibraryRepository.resumeFrom(40_000, 0))
    }

    @Test fun `like patterns are escaped`() = assertEquals("50\\% \\_a\\\\", LibraryRepository.escapeLike("50% _a\\"))

    @Test fun `moving keeps every item`() {
        assertEquals(listOf(2, 3, 1), listOf(1, 2, 3).moved(0, 2))
        assertEquals(listOf(3, 1, 2), listOf(1, 2, 3).moved(2, 0))
    }

    @Test fun `familiar channels come first and the rest keeps its order`() {
        fun item(n: Int, channel: String) = ContentItem("k$n", ProviderId.PEERTUBE, "$n", "T$n", creatorId = channel)
        val items = listOf(item(1, "a"), item(2, "b"), item(3, "a"), item(4, "c"))
        assertEquals(listOf("2", "1", "3", "4"), ContentRepository.rank(items, setOf(item(2, "b").channelKey)).map { it.externalId })
        assertEquals(items, ContentRepository.rank(items, emptySet()))
    }

    @Test fun `crash log never stores messages`() {
        val text = CrashLog.describe(IllegalStateException("https://secret/token", RuntimeException("private title")), "h")
        assertTrue(text.contains("java.lang.IllegalStateException") && text.contains("RuntimeException"))
        assertFalse(text.contains("secret") || text.contains("private title"))
    }
}
