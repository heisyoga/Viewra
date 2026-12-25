package com.yvgroup.viewra

import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.FeedQuery
import com.yvgroup.viewra.core.provider.YouTubeProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException

class YouTubeTest {
    @Test fun `channel ids survive the round trip to a path`() {
        for ((url, id, path) in listOf(
            Triple("https://www.youtube.com/channel/UCabc/videos", "UCabc", "channel/UCabc"),
            Triple("https://www.youtube.com/@Blender", "@Blender", "@Blender"),
            Triple("https://www.youtube.com/user/old", "user/old", "user/old"),
        )) {
            assertEquals(id, YouTubeProvider.channelId(url))
            assertEquals(path, YouTubeProvider.channelPath(id))
        }
        assertEquals("", YouTubeProvider.channelId(null))
        assertEquals("", YouTubeProvider.channelId("not a url"))
    }

    @Test fun `page tokens keep the whole cursor`() {
        val back = YouTubeProvider.decode(YouTubeProvider.encode(Page("https://y/next", "id", listOf("a", "b"), mapOf("k" to "v"), byteArrayOf(1, 2))))
        assertEquals("https://y/next", back.url)
        assertEquals(listOf("a", "b"), back.ids)
        assertArrayEquals(byteArrayOf(1, 2), back.body)
    }

    @Test fun `failures are classified`() {
        assertEquals(AppError.Offline::class, YouTubeProvider.classify(IOException())::class)
        assertEquals(AppError.RateLimited::class, YouTubeProvider.classify(SignInConfirmNotBotException("x"))::class)
        assertEquals(AppError.Denied::class, YouTubeProvider.classify(AgeRestrictedContentException("x"))::class)
        assertEquals(AppError.NotFound::class, YouTubeProvider.classify(ContentNotAvailableException("x"))::class)
        assertEquals(AppError.Service::class, YouTubeProvider.classify(ParsingException("x"))::class)
        assertEquals(AppError.Service::class, YouTubeProvider.classify(IndexOutOfBoundsException())::class)
    }

    @Test fun `descriptions become plain text`() =
        assertEquals("a & b\nlink", YouTubeProvider.plain("a &amp; b<br><a href=\"https://x\">link</a>"))

    @Test fun `mixed lists take turns`() =
        assertEquals(listOf(1, 10, 2, 3), YouTubeProvider.interleave(listOf(listOf(1, 2, 3), listOf(10))))

    @Test fun `no connection is reported as offline`() = runBlocking {
        val dead = OkHttpClient.Builder().addNetworkInterceptor { throw IOException("down") }.dns { throw java.net.UnknownHostException(it) }.build()
        try { YouTubeProvider(dead, { "ID" }, { "in" }).feed(FeedQuery()); fail() } catch (e: AppError) { assertEquals(AppError.Offline::class, e::class) }
    }

    @Test fun `a slow source does not hold up the feed`() = runTest {
        val r = YouTubeProvider.gather(listOf(100L, 60_000L, 2_000L, 10L), 3_000, { it > 10 }, late = -1L) { delay(it); it }
        assertEquals(listOf(100L, -1L, 2_000L, 10L), r)
        assertEquals(3_100L, testScheduler.currentTime)
    }

    @Test fun `without a useful answer every source is waited for`() = runTest {
        assertEquals(listOf(1L, 9_000L), YouTubeProvider.gather(listOf(1L, 9_000L), 3_000, { false }, late = -1L) { delay(it); it })
    }
}
