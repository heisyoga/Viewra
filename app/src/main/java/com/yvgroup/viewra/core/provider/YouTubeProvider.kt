package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.model.*
import com.yvgroup.viewra.core.model.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.parser.Parser
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.util.Base64
import org.schabi.newpipe.extractor.Page as Cursor

/** YouTube without an account or API key, through NewPipeExtractor (GPL-3.0). Streams play in Viewra's own player. */
class YouTubeProvider(
    client: OkHttpClient,
    private val region: () -> String,
    private val language: () -> String,
    private val now: () -> Instant = Instant::now,
) : ContentProvider {

    override val label = "YouTube"
    override val capabilities = Capability.entries.toSet() - Capability.DOWNLOAD

    private val downloader = OkHttpDownloader(client)
    private val yt get() = ServiceList.YouTube
    /** The extractor needs a comment's own cursor to load its replies. */
    private val replyCursors = object : LinkedHashMap<String, Cursor>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Cursor>) = size > 500
    }

    // --- lists -----------------------------------------------------------------------------------

    private sealed interface Source {
        data class Search(val text: String) : Source
        data class Kiosk(val id: String) : Source
        data class Uploads(val channel: String) : Source
    }

    override suspend fun feed(query: FeedQuery, token: String?): Page<ContentItem> {
        if (query.shortsOnly) return shorts(token)
        val page = mixed(sources(query), token)
        return page.copy(items = filter(page.items, query))
    }

    /** YouTube no longer publishes one "trending" list, so the general feed mixes a few popular ones. */
    private fun sources(q: FeedQuery): List<Source> {
        val id = language() in setOf("in", "id")
        return when {
            q.text.isNotBlank() -> listOf(Source.Search(q.text.trim()))
            q.liveOnly -> listOf(Source.Kiosk("live"))
            else -> when (q.topic) {
                Topic.ALL -> if (q.searches.isNotEmpty() || q.channels.isNotEmpty())
                    q.searches.map(Source::Search) + q.channels.map(Source::Uploads) + Source.Search(if (id) "trending indonesia" else "trending this week")
                else listOf(Source.Search(if (id) "trending indonesia" else "trending this week"),
                    Source.Search(if (id) "lagu terbaru" else "new music videos"), Source.Kiosk("trending_gaming"))
                Topic.MUSIC -> listOf(Source.Search(if (id) "musik populer" else "popular music"))
                Topic.GAMING -> listOf(Source.Kiosk("trending_gaming"), Source.Search("gameplay"))
                Topic.LEARNING -> listOf(Source.Search(if (id) "belajar" else "learn"))
                Topic.SCIENCE -> listOf(Source.Search(if (id) "sains dan teknologi" else "science and technology"))
                Topic.FILM -> listOf(Source.Search(if (id) "trailer film terbaru" else "new movie trailer"))
                Topic.ENTERTAINMENT -> listOf(Source.Search(if (id) "hiburan" else "entertainment"))
                Topic.HOW_TO -> listOf(Source.Search("tutorial"))
            }
        }
    }

    /** One page of every source, interleaved. The token holds one cursor per source; a finished source is empty. */
    private suspend fun mixed(sources: List<Source>, token: String?): Page<ContentItem> = coroutineScope {
        val cursors = token?.split(',')
        var failure: AppError? = null
        val pages = gather(sources.indices.toList(), GRACE, { !it?.items.isNullOrEmpty() }, late = Page(emptyList(), LATE)) { i ->
            if (cursors != null && cursors.getOrNull(i).isNullOrEmpty()) return@gather Page<ContentItem>(emptyList(), null)
            try { load(sources[i], cursors?.get(i)?.takeIf { it != LATE }) } catch (e: AppError) { failure = e; null }
        }
        if (pages.all { it == null || it.items.isEmpty() }) failure?.let { throw it }
        Page(interleave(pages.map { it?.items.orEmpty() }).distinctBy { it.key },
            pages.joinToString(",") { it?.next.orEmpty() }.takeIf { t -> t.any { it != ',' } })
    }

    private suspend fun load(source: Source, token: String?): Page<ContentItem> = when (source) {
        is Source.Search -> search(source.text, YoutubeSearchQueryHandlerFactory.VIDEOS, token) { (it as? StreamInfoItem)?.let(::item) }
        is Source.Uploads -> channelVideos(source.channel, Sort.NEWEST, token)
        is Source.Kiosk -> call {
            val e = yt.kioskList.getExtractorById(source.id, null)
            if (token != null) KioskInfo.getMoreItems(yt, e.url, decode(token)).let { p -> page(p.items, p.nextPage) { item(it) } }
            else {
                e.fetchPage()
                KioskInfo.getInfo(e).let { p -> page(p.relatedItems, p.nextPage) { item(it) } }
            }
        }
    }

    /** Short videos are only listed per channel, so take them from the channels that are popular now. */
    private suspend fun shorts(token: String?): Page<ContentItem> = coroutineScope {
        val popular = mixed(sources(FeedQuery()), token)
        val lists = popular.items.map { it.creatorId }.filter { it.isNotEmpty() }.distinct().take(6).map { id ->
            async { runCatchingApi { channelShorts(id) }.orEmpty().take(8) }
        }.awaitAll()
        Page(interleave(lists).distinctBy { it.key }, popular.next)
    }

    private fun filter(items: List<ContentItem>, q: FeedQuery): List<ContentItem> {
        val oldest = if (q.date == DateWindow.ANY) 0 else now().minus(Duration.ofDays(q.date.days.toLong())).toEpochMilli()
        val kept = items.filter { i ->
            i.publishedAt >= oldest && (!q.liveOnly || i.live) && when (q.length) {
                Length.ANY -> true
                Length.SHORT -> i.durationSec in 1..<240
                Length.MEDIUM -> i.durationSec in 240..1200
                Length.LONG -> i.durationSec > 1200
            }
        }
        return when (q.sort) {
            Sort.VIEWS -> kept.sortedByDescending { it.views ?: 0 }
            Sort.NEWEST -> kept.sortedByDescending { it.publishedAt }
            else -> kept
        }
    }

    override suspend fun searchChannels(text: String, token: String?): Page<Channel> =
        search(text.trim(), YoutubeSearchQueryHandlerFactory.CHANNELS, token) { c ->
            (c as? ChannelInfoItem)?.let {
                Channel(ProviderId.YOUTUBE, channelId(it.url), it.name, it.thumbnails.best(100), followers = it.subscriberCount.known(),
                    videoCount = it.streamCount.known(), description = it.description.orEmpty(), url = it.url)
            }
        }

    private suspend fun <T : Any> search(text: String, kind: String, token: String?, map: (InfoItem) -> T?): Page<T> = call {
        val q = yt.searchQHFactory.fromQuery(text, listOf(kind), "")
        if (token == null) SearchInfo.getInfo(yt, q).let { page(it.relatedItems, it.nextPage, map) }
        else SearchInfo.getMoreItems(yt, q, decode(token)).let { page(it.items, it.nextPage, map) }
    }

    // --- channels and playlists ------------------------------------------------------------------

    override suspend fun channel(id: String): Channel = call {
        val c = ChannelInfo.getInfo(yt, "https://www.youtube.com/${channelPath(id)}")
        Channel(ProviderId.YOUTUBE, id, c.name, c.avatars.best(200), c.banners.best(1000), c.subscriberCount.known(),
            description = c.description.orEmpty(), url = c.url)
    }

    override suspend fun channelVideos(id: String, sort: Sort, token: String?): Page<ContentItem> =
        channelTab(id, ChannelTabs.VIDEOS, token) { (it as? StreamInfoItem)?.let(::item) }.let { p ->
            if (sort == Sort.NEWEST) p else p.copy(items = p.items.sortedByDescending { it.views ?: 0 })
        }

    override suspend fun channelShorts(id: String): List<ContentItem> =
        channelTab(id, ChannelTabs.SHORTS, null) { (it as? StreamInfoItem)?.let(::item) }.items

    override suspend fun latest(id: String): ContentItem? = call {
        FeedInfo.getInfo(yt, "https://www.youtube.com/${channelPath(id)}").relatedItems.map(::item).maxByOrNull { it.publishedAt }
    }

    override suspend fun channelPlaylists(id: String, token: String?): Page<RemotePlaylist> =
        channelTab(id, ChannelTabs.PLAYLISTS, token) { p ->
            (p as? PlaylistInfoItem)?.let {
                RemotePlaylist(yt.playlistLHFactory.fromUrl(it.url).id, it.name, it.thumbnails.best(320), it.streamCount.coerceAtLeast(0).toInt())
            }
        }

    private suspend fun <T : Any> channelTab(id: String, tab: String, token: String?, map: (InfoItem) -> T?): Page<T> = call {
        val h = yt.channelTabLHFactory.fromQuery(channelPath(id), listOf(tab), "")
        if (token == null) ChannelTabInfo.getInfo(yt, h).let { page(it.relatedItems, it.nextPage, map) }
        else ChannelTabInfo.getMoreItems(yt, h, decode(token)).let { page(it.items, it.nextPage, map) }
    }

    override suspend fun playlistVideos(id: String, token: String?): Page<ContentItem> = call {
        val url = "https://www.youtube.com/playlist?list=$id"
        if (token == null) PlaylistInfo.getInfo(yt, url).let { p -> page(p.relatedItems, p.nextPage) { item(it) } }
        else PlaylistInfo.getMoreItems(yt, url, decode(token)).let { p -> page(p.items, p.nextPage) { item(it) } }
    }

    // --- one video -------------------------------------------------------------------------------

    override suspend fun details(externalId: String): ContentDetails = call {
        val v = StreamInfo.getInfo(yt, watchUrl(externalId))
        val live = v.streamType == StreamType.LIVE_STREAM || v.streamType == StreamType.AUDIO_LIVE_STREAM
        val item = ContentItem(
            key = ContentItem.keyOf(ProviderId.YOUTUBE, externalId), provider = ProviderId.YOUTUBE, externalId = externalId,
            title = v.name, creatorId = channelId(v.uploaderUrl), creatorName = v.uploaderName.orEmpty(), creatorAvatar = v.uploaderAvatars.best(80),
            thumb = v.thumbnails.best(320), thumbLarge = v.thumbnails.best(640), durationSec = v.duration.coerceAtLeast(0),
            views = v.viewCount.known(), publishedAt = v.uploadDate?.instant?.toEpochMilli() ?: 0, live = live,
            portrait = v.isShortFormContent, url = watchUrl(externalId),
        )
        val hls = v.hlsUrl?.takeIf { it.isHttps() }
        val files = v.videoStreams.filter { it.isUrl && it.content.isHttps() }
            .map { StreamFile(it.resolution.takeWhile(Char::isDigit).toIntOrNull() ?: 0, it.fps, it.content, 0) }
        val captions = v.subtitles.filter { it.isUrl && it.content.isHttps() }
            .map { CaptionTrack(it.languageTag, it.displayLanguageName + if (it.isAutoGenerated) " (auto)" else "", it.content) }
        ContentDetails(
            item = item, description = plain(v.description?.content.orEmpty()), likes = v.likeCount.known(),
            licence = v.licence?.ifEmpty { null }, category = v.category?.ifEmpty { null },
            playback = if (hls != null || files.isNotEmpty()) PlaybackDescriptor.Native(hls, files, captions) else PlaybackDescriptor.OfficialLink(item.url),
            related = v.relatedItems.orEmpty().mapNotNull { (it as? StreamInfoItem)?.let(::item) },
        )
    }

    override suspend fun comments(externalId: String, token: String?): Page<Comment> = call {
        val url = watchUrl(externalId)
        if (token != null) CommentsInfo.getMoreItems(yt, url, decode(token)).let { p -> page(p.items, p.nextPage) { comment(it, false) } }
        else CommentsInfo.getInfo(yt, url).let { p ->
            if (p.isCommentsDisabled) Page(emptyList(), null) else page(p.relatedItems, p.nextPage) { comment(it, false) }
        }
    }

    override suspend fun replies(externalId: String, commentId: String): List<Comment> = call {
        val cursor = synchronized(replyCursors) { replyCursors[commentId] } ?: return@call emptyList()
        CommentsInfo.getMoreItems(yt, watchUrl(externalId), cursor).items.map { comment(it, true) }
    }

    private fun comment(c: CommentsInfoItem, reply: Boolean): Comment {
        c.replies?.let { synchronized(replyCursors) { replyCursors[c.commentId] = it } }
        return Comment(c.commentId, c.uploaderName.orEmpty(), c.uploaderAvatars.best(80), c.commentText?.content.orEmpty(),
            c.uploadDate?.instant?.toEpochMilli() ?: 0, if (c.replies == null) 0 else c.replyCount.coerceAtLeast(1), reply)
    }

    private fun item(s: StreamInfoItem): ContentItem {
        val id = yt.streamLHFactory.fromUrl(s.url).id
        return ContentItem(
            key = ContentItem.keyOf(ProviderId.YOUTUBE, id), provider = ProviderId.YOUTUBE, externalId = id, title = s.name,
            creatorId = channelId(s.uploaderUrl), creatorName = s.uploaderName.orEmpty(), creatorAvatar = s.uploaderAvatars.best(80),
            thumb = s.thumbnails.best(320), thumbLarge = s.thumbnails.best(640), durationSec = s.duration.coerceAtLeast(0),
            views = s.viewCount.known(), publishedAt = s.uploadDate?.instant?.toEpochMilli() ?: 0,
            live = s.streamType == StreamType.LIVE_STREAM, portrait = s.isShortFormContent, url = watchUrl(id),
        )
    }

    private fun <S, T : Any> page(items: List<S>, next: Cursor?, map: (S) -> T?) =
        Page(items.mapNotNull(map), next?.takeIf { Cursor.isValid(it) }?.let(::encode))

    private suspend fun <T> call(block: () -> T): T = runInterruptible(Dispatchers.IO) {
        NewPipe.init(downloader, Localization("en", "GB"), ContentCountry(region()))
        try {
            block()
        } catch (e: Exception) {
            throw classify(e)
        }
    }

    companion object {
        fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"

        /** Any failure to read YouTube's pages is a service error; being asked to prove we are human is a rate limit. */
        internal fun classify(e: Exception): AppError = when (e) {
            is AppError -> e
            is IOException -> AppError.Offline(e)
            is ReCaptchaException, is SignInConfirmNotBotException -> AppError.RateLimited()
            is PrivateContentException, is AgeRestrictedContentException, is GeographicRestrictionException, is PaidContentException -> AppError.Denied()
            is ContentNotAvailableException -> AppError.NotFound()
            else -> AppError.Service(e)
        }

        /** `UC…` ids stay bare; handles and old custom names keep the path YouTube uses for them. */
        internal fun channelId(url: String?): String {
            val path = try { URI(url.orEmpty()).path.orEmpty().trim('/').split('/') } catch (_: java.net.URISyntaxException) { return "" }
            return when (path[0]) {
                "channel" -> path.getOrNull(1).orEmpty()
                "user", "c" -> path.take(2).joinToString("/")
                else -> path[0]
            }
        }

        internal fun channelPath(id: String) = if (id.startsWith("UC") && '/' !in id) "channel/$id" else id

        internal fun plain(html: String) =
            Parser.unescapeEntities(html.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]*>"), ""), false)

        /** How long the other sources may still take once one has something to show. */
        private const val GRACE = 3_000L
        /** Cursor of a source that was too slow: it starts over with the next page. */
        private const val LATE = "-"

        /** Runs [block] for all [items] at once. After the first [useful] answer the rest get [graceMs], then count as [late]. */
        internal suspend fun <T, R> gather(items: List<T>, graceMs: Long, useful: (R) -> Boolean, late: R, block: suspend (T) -> R): List<R> = coroutineScope {
            val first = CompletableDeferred<Unit>()
            val jobs = items.map { i -> async { block(i).also { if (useful(it)) first.complete(Unit) } } }
            val all = launch { jobs.joinAll(); first.complete(Unit) }
            first.await()
            withTimeoutOrNull(graceMs) { all.join() }
            jobs.map { if (it.isCompleted) it.await() else { it.cancel(); late } }
        }

        internal fun <T> interleave(lists: List<List<T>>): List<T> =
            (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }

        /** Cursors never leave the app's memory, so plain Java serialization is safe here. */
        internal fun encode(c: Cursor): String = ByteArrayOutputStream().also { o -> ObjectOutputStream(o).use { it.writeObject(c) } }
            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray()) }

        internal fun decode(token: String): Cursor =
            ObjectInputStream(ByteArrayInputStream(Base64.getUrlDecoder().decode(token))).use { it.readObject() as Cursor }

        private fun Long.known() = takeIf { it >= 0 }

        /** The smallest image that is still at least [width] wide. */
        private fun List<Image>.best(width: Int): String? = filter { it.url.isHttps() }.let { all ->
            (all.filter { it.width >= width }.minByOrNull { it.width } ?: all.maxByOrNull { it.width })?.url
        }
    }
}

/** Runs the extractor's requests on the app's own HTTP client, so TLS rules, timeouts and the cache still apply. */
private class OkHttpDownloader(client: OkHttpClient) : Downloader() {
    // Without the app's User-Agent interceptor: YouTube serves these pages to browsers.
    private val client = client.newBuilder().apply { interceptors().clear() }.build()

    @Throws(IOException::class, ExtractionException::class)
    override fun execute(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()
        val b = okhttp3.Request.Builder().url(request.url()).method(request.httpMethod(), body).header("User-Agent", BROWSER)
        for ((name, values) in request.headers()) {
            b.removeHeader(name)
            values.forEach { b.addHeader(name, it) }
        }
        client.newCall(b.build()).execute().use { r ->
            if (r.code == 429) throw ReCaptchaException("Too many requests", request.url())
            val source = r.body.source()
            if (source.request(MAX_BODY + 1)) throw IOException("Response too large")
            return Response(r.code, r.message, r.headers.toMultimap(), source.readUtf8(), r.request.url.toString())
        }
    }

    private companion object {
        const val BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
        const val MAX_BODY = 12L * 1024 * 1024
    }
}

internal fun String.isHttps() = startsWith("https://")

/** For optional extras: an API failure means "none", cancellation still propagates. */
internal inline fun <T> runCatchingApi(block: () -> T): T? = try { block() } catch (_: AppError) { null }
