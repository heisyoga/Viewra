package com.yvgroup.viewra

import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.DateWindow
import com.yvgroup.viewra.core.model.FeedQuery
import com.yvgroup.viewra.core.model.Length
import com.yvgroup.viewra.core.model.PlaybackDescriptor
import com.yvgroup.viewra.core.model.Sort
import com.yvgroup.viewra.core.model.Topic
import com.yvgroup.viewra.core.net.Http
import com.yvgroup.viewra.core.provider.PeerTubeProvider
import com.yvgroup.viewra.core.provider.YouTubeProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.Instant

class ProviderTest {
    private val server = MockWebServer()
    private val http = Http(OkHttpClient())
    private val now = Instant.parse("2026-12-25T10:30:00Z")
    private lateinit var peerTube: PeerTubeProvider
    private var key: String? = "test-key"
    private lateinit var youTube: YouTubeProvider

    @Before fun start() {
        server.start()
        peerTube = PeerTubeProvider(http, "tube.example", { now }, server.url("/"))
        youTube = YouTubeProvider(http, { key }, mapOf("X-Android-Package" to "p"), { "ID" }, { now }, server.url("/"))
    }
    @After fun stop() = server.shutdown()
    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    private fun video(aspect: Double = 1.78, extra: String = "") = """{"uuid":"u1","shortUUID":"s1","name":"Title","duration":81,"views":5,"isLive":false,
        "aspectRatio":$aspect,"publishedAt":"2026-09-14T14:43:33.813Z","url":"https://tube.example/videos/watch/u1",
        "thumbnails":[{"width":1400,"aspectRatio":"1:1","fileUrl":"https://t/sq.jpg"},{"width":850,"aspectRatio":"16:9","fileUrl":"https://t/850.jpg"},{"width":280,"aspectRatio":"16:9","fileUrl":"https://t/280.jpg"}],
        "channel":{"name":"chan","host":"other.example","displayName":"Chan","avatars":[{"width":48,"path":"/a48.png"},{"width":120,"path":"/a120.png"}]}$extra}"""

    @Test fun `peertube feed maps fields and pages`() = runBlocking {
        reply("""{"total":3,"data":[${video()}]}""")
        val page = peerTube.feed(FeedQuery(topic = Topic.MUSIC))
        val i = page.items.single()
        assertEquals("PEERTUBE|tube.example/u1", i.key)
        assertEquals("tube.example/chan@other.example", i.creatorId)
        assertEquals("https://t/280.jpg", i.thumb)
        assertEquals("https://t/850.jpg", i.thumbLarge)
        assertEquals("https://tube.example/a120.png", i.creatorAvatar)
        assertEquals("1", page.next)
        val u = server.takeRequest().requestUrl!!
        assertEquals("/api/v1/videos", u.encodedPath)
        assertEquals("false", u.queryParameter("nsfw"))
        assertEquals("1", u.queryParameter("categoryOneOf"))
        assertEquals("-trending", u.queryParameter("sort"))
    }

    @Test fun `peertube filters go through search`() = runBlocking {
        reply("""{"total":0,"data":[]}""")
        assertNull(peerTube.feed(FeedQuery(text = "a&b=c", date = DateWindow.TODAY, length = Length.LONG, sort = Sort.RELEVANCE)).next)
        val u = server.takeRequest().requestUrl!!
        assertEquals("/api/v1/search/videos", u.encodedPath)
        assertEquals("a&b=c", u.queryParameter("search"))
        assertEquals("2026-12-24T10:00:00Z", u.queryParameter("startDate"))
        assertEquals("1200", u.queryParameter("durationMin"))
        assertEquals("-match", u.queryParameter("sort"))
    }

    @Test fun `shorts keep only portrait video`() = runBlocking {
        reply("""{"total":2,"data":[${video()},${video(0.56).replace("u1", "u2")}]}""")
        assertEquals(listOf("tube.example/u2"), peerTube.feed(FeedQuery(shortsOnly = true)).items.map { it.externalId })
    }

    private val files = ""","downloadEnabled":%s,"files":[],"streamingPlaylists":[{"playlistUrl":"%s","files":[
        {"resolution":{"id":0},"fileUrl":"https://t/a.mp4","fileDownloadUrl":"https://t/a-dl.mp4","size":1},
        {"resolution":{"id":720},"fps":30,"fileUrl":"https://t/720.mp4","fileDownloadUrl":"https://t/720-dl.mp4","size":9}]}]"""

    @Test fun `details expose streams and respect the download permission`() = runBlocking {
        reply("""{"data":[{"language":{"id":"en","label":"English"},"captionPath":"/c.vtt"}]}""")
        reply(video(extra = files.format("true", "https://t/master.m3u8")))
        val d = peerTube.details("tube.example/u1")
        val native = d.playback as PlaybackDescriptor.Native
        assertEquals("https://t/master.m3u8", native.hlsUrl)
        assertEquals(listOf(720), native.files.map { it.height })
        assertEquals("https://tube.example/c.vtt", native.captions.single().url)
        assertEquals(listOf("https://t/720-dl.mp4"), d.downloads.map { it.url })

        reply("{}", 500) // captions are optional
        reply(video(extra = files.format("false", "http://insecure/master.m3u8")))
        val locked = peerTube.details("tube.example/u1")
        assertTrue(locked.downloads.isEmpty())
        assertNull("cleartext stream must be ignored", (locked.playback as PlaybackDescriptor.Native).hlsUrl)
    }

    @Test fun `http failures are classified`() = runBlocking {
        for ((code, type) in listOf(401 to AppError.Denied::class, 404 to AppError.NotFound::class, 429 to AppError.RateLimited::class, 503 to AppError.Service::class)) {
            reply("{}", code)
            try { peerTube.feed(FeedQuery()); fail() } catch (e: AppError) { assertEquals(type, e::class) }
        }
        reply("<html>not json</html>")
        try { peerTube.feed(FeedQuery()); fail() } catch (e: AppError) { assertTrue(e is AppError.Service) }
        server.shutdown()
        try { peerTube.feed(FeedQuery()); fail() } catch (e: AppError) { assertTrue(e is AppError.Offline) }
    }

    @Test fun `youtube stays off without a key`() = runBlocking {
        key = null
        try { youTube.feed(FeedQuery()); fail() } catch (e: AppError) { assertTrue(e is AppError.NeedsSetup) }
        assertEquals(0, server.requestCount)
    }

    @Test fun `youtube uses the official player and keeps the key out of the url`() = runBlocking {
        reply("""{"items":[{"id":"abcdefghijk","snippet":{"title":"T","channelId":"UC1","channelTitle":"C","publishedAt":"2026-01-01T00:00:00Z","liveBroadcastContent":"none","description":"d",
            "thumbnails":{"medium":{"url":"https://i/m.jpg"}}},"contentDetails":{"duration":"PT1H2M3S"},"statistics":{"viewCount":"12","likeCount":"3"},"status":{"embeddable":true}}]}""")
        val d = youTube.details("abcdefghijk")
        assertEquals(PlaybackDescriptor.OfficialPlayer("abcdefghijk"), d.playback)
        assertEquals(3723, d.item.durationSec)
        assertTrue(d.downloads.isEmpty())
        val r = server.takeRequest()
        assertFalse(r.requestUrl.toString().contains("test-key"))
        assertEquals("test-key", r.getHeader("X-Goog-Api-Key"))
    }
}
