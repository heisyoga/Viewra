package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.model.*
import com.yvgroup.viewra.core.net.Http
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** Public REST API of a PeerTube instance (https://docs.joinpeertube.org/api-rest-reference.html). No account needed. */
class PeerTubeProvider(
    private val http: Http,
    private val host: String,
    private val now: () -> Instant = Instant::now,
    /** Only tests replace this. */
    private val base: HttpUrl = HttpUrl.Builder().scheme("https").host(host).build(),
) : ContentProvider {

    override val label = host
    override val capabilities = Capability.entries.toSet()

    override suspend fun feed(query: FeedQuery, token: String?): Page<ContentItem> {
        val start = token?.toIntOrNull() ?: 0
        // Trending exists only on the plain listing; anything with text, date or length goes through search.
        val search = query.text.isNotBlank() || query.date != DateWindow.ANY || query.length != Length.ANY || query.shortsOnly
        val count = if (query.shortsOnly) SHORTS_PAGE else PAGE
        val url = url(if (search) "search/videos" else "videos") {
            page(start, count)
            addQueryParameter("nsfw", "false")
            addQueryParameter("skipCount", "false")
            addQueryParameter("sort", sort(query.sort, search))
            categories(query.topic).forEach { addQueryParameter("categoryOneOf", it.toString()) }
            if (query.liveOnly) addQueryParameter("isLive", "true")
            if (search) {
                addQueryParameter("searchTarget", "local")
                if (query.text.isNotBlank()) addQueryParameter("search", query.text.trim())
                if (query.date != DateWindow.ANY) {
                    // Whole hours keep the URL stable enough for the HTTP cache.
                    val from = now().minus(query.date.days.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS)
                    addQueryParameter("startDate", from.toString())
                }
                when {
                    query.shortsOnly -> addQueryParameter("durationMax", "90")
                    query.length == Length.SHORT -> addQueryParameter("durationMax", "240")
                    query.length == Length.MEDIUM -> { addQueryParameter("durationMin", "240"); addQueryParameter("durationMax", "1200") }
                    query.length == Length.LONG -> addQueryParameter("durationMin", "1200")
                }
            }
        }
        val page = http.json(url) { videos(it, start) }
        return if (query.shortsOnly) page.copy(items = page.items.filter { it.portrait }) else page
    }

    override suspend fun details(externalId: String): ContentDetails {
        val (itemHost, uuid) = split(externalId)
        val captions = runCatchingApi {
            http.json(url("videos/$uuid/captions", itemHost)) { captions(it, itemHost) }
        }.orEmpty()
        return http.json(url("videos/$uuid", itemHost)) { details(it, itemHost, captions) }
    }

    override suspend fun channel(id: String): Channel {
        val (h, name) = split(id)
        return http.json(url("video-channels/$name", h)) { channel(it, h) }
    }

    override suspend fun channelVideos(id: String, sort: Sort, token: String?): Page<ContentItem> {
        val (h, name) = split(id)
        val start = token?.toIntOrNull() ?: 0
        val url = url("video-channels/$name/videos", h) {
            page(start, PAGE)
            addQueryParameter("nsfw", "false")
            addQueryParameter("sort", if (sort == Sort.NEWEST) "-publishedAt" else "-views")
        }
        return http.json(url) { videos(it, start, h) }
    }

    override suspend fun channelPlaylists(id: String, token: String?): Page<RemotePlaylist> {
        val (h, name) = split(id)
        val start = token?.toIntOrNull() ?: 0
        return http.json(url("video-channels/$name/video-playlists", h) { page(start, PAGE) }) { o ->
            page(o, start) { p ->
                RemotePlaylist("$h/${p.getString("uuid")}", p.getString("displayName"),
                    p.str("thumbnailPath")?.let { absolute(it, h) }, p.optInt("videosLength"))
            }
        }
    }

    override suspend fun playlistVideos(id: String, token: String?): Page<ContentItem> {
        val (h, uuid) = split(id)
        val start = token?.toIntOrNull() ?: 0
        return http.json(url("video-playlists/$uuid/videos", h) { page(start, PAGE) }) { o ->
            // Deleted or private entries have no "video"
            page(o, start) { e -> e.optJSONObject("video")?.let { item(it, h) } }
        }
    }

    override suspend fun searchChannels(text: String, token: String?): Page<Channel> {
        val start = token?.toIntOrNull() ?: 0
        val url = url("search/video-channels") {
            page(start, PAGE)
            addQueryParameter("search", text.trim())
            addQueryParameter("searchTarget", "local")
        }
        return http.json(url) { o -> page(o, start) { channel(it, host) } }
    }

    override suspend fun comments(externalId: String, token: String?): Page<Comment> {
        val (h, uuid) = split(externalId)
        val start = token?.toIntOrNull() ?: 0
        return http.json(url("videos/$uuid/comment-threads", h) { page(start, PAGE) }) { o ->
            page(o, start) { c -> comment(c, false).takeUnless { c.optBoolean("isDeleted") } }
        }
    }

    override suspend fun replies(externalId: String, commentId: String): List<Comment> {
        val (h, uuid) = split(externalId)
        return http.json(url("videos/$uuid/comment-threads/$commentId", h)) { o ->
            buildList { flatten(o.optJSONArray("children"), this) }
        }
    }

    private fun flatten(children: JSONArray?, out: MutableList<Comment>) {
        children?.objects()?.forEach { node ->
            val c = node.getJSONObject("comment")
            if (!c.optBoolean("isDeleted")) out += comment(c, true)
            flatten(node.optJSONArray("children"), out)
        }
    }

    // --- mapping -------------------------------------------------------------------------------

    private fun url(path: String, h: String = host, query: HttpUrl.Builder.() -> Unit = {}): HttpUrl {
        val root = if (h == host) base else HttpUrl.Builder().scheme("https").host(h).build()
        return root.newBuilder().addPathSegments("api/v1/$path").apply(query).build()
    }

    private fun HttpUrl.Builder.page(start: Int, count: Int) {
        addQueryParameter("start", start.toString())
        addQueryParameter("count", count.toString())
    }

    private fun <T> page(o: JSONObject, start: Int, map: (JSONObject) -> T?): Page<T> {
        val data = o.getJSONArray("data").objects()
        val end = start + data.size
        return Page(data.mapNotNull(map), end.toString().takeIf { data.isNotEmpty() && end < o.optInt("total") })
    }

    private fun videos(o: JSONObject, start: Int, h: String = host) = page(o, start) { item(it, h) }

    private fun item(v: JSONObject, h: String): ContentItem {
        val id = "$h/${v.getString("uuid")}"
        val ch = v.optJSONObject("channel") ?: JSONObject()
        val thumbs = v.optJSONArray("thumbnails")?.objects().orEmpty()
            .filter { it.optString("aspectRatio") != "1:1" && it.str("fileUrl") != null }.sortedBy { it.optInt("width") }
        fun thumb(min: Int) = (thumbs.firstOrNull { it.optInt("width") >= min } ?: thumbs.lastOrNull())?.str("fileUrl")
        return ContentItem(
            key = ContentItem.keyOf(ProviderId.PEERTUBE, id),
            provider = ProviderId.PEERTUBE,
            externalId = id,
            title = v.getString("name"),
            creatorId = if (ch.has("name")) "$h/${ch.getString("name")}@${ch.optString("host", h)}" else "",
            creatorName = ch.optString("displayName"),
            creatorAvatar = avatar(ch, h),
            thumb = thumb(260) ?: v.str("thumbnailPath")?.let { absolute(it, h) },
            thumbLarge = thumb(640) ?: v.str("previewPath")?.let { absolute(it, h) },
            durationSec = v.optLong("duration"),
            views = v.optLong("views"),
            publishedAt = v.str("publishedAt").toMillis(),
            live = v.optBoolean("isLive"),
            portrait = v.optDouble("aspectRatio", 1.78) < 1.0,
            url = "https://$h/w/${v.optString("shortUUID", v.getString("uuid"))}",
        )
    }

    private fun details(v: JSONObject, h: String, captions: List<CaptionTrack>): ContentDetails {
        val hls = v.optJSONArray("streamingPlaylists")?.objects()?.firstOrNull()
        val web = v.optJSONArray("files")?.objects().orEmpty()
        val files = web.ifEmpty { hls?.optJSONArray("files")?.objects().orEmpty() }
            .filter { it.optJSONObject("resolution")?.optInt("id") != 0 }
        val state = v.optJSONObject("state")?.optInt("id", 1) ?: 1
        val hlsUrl = hls?.str("playlistUrl")?.takeIf { it.isHttps() }
        val streams = files.mapNotNull { file(it, "fileUrl") }
        val playback = when {
            hlsUrl != null || streams.isNotEmpty() -> PlaybackDescriptor.Native(hlsUrl, streams, captions)
            state != 1 -> PlaybackDescriptor.Unavailable(PlaybackDescriptor.Reason.PROCESSING)
            else -> PlaybackDescriptor.OfficialLink(v.getString("url"))
        }
        return ContentDetails(
            item = item(v, h),
            description = v.str("description").orEmpty().replace("\r\n", "\n"),
            likes = v.optLong("likes"),
            dislikes = v.optLong("dislikes"),
            commentCount = v.optLong("comments"),
            licence = v.optJSONObject("licence")?.takeIf { !it.isNull("id") }?.str("label"),
            category = v.optJSONObject("category")?.takeIf { !it.isNull("id") }?.str("label"),
            playback = playback,
            // downloadEnabled is the publisher's explicit permission.
            downloads = if (v.optBoolean("downloadEnabled")) files.mapNotNull { file(it, "fileDownloadUrl") } else emptyList(),
        )
    }

    private fun file(f: JSONObject, urlField: String): StreamFile? {
        val url = f.str(urlField)?.takeIf { it.isHttps() } ?: return null
        return StreamFile(f.getJSONObject("resolution").getInt("id"), f.optInt("fps"), url, f.optLong("size"))
    }

    private fun captions(o: JSONObject, h: String) = o.getJSONArray("data").objects().mapNotNull { c ->
        val url = c.str("fileUrl") ?: c.str("captionPath")?.let { absolute(it, h) } ?: return@mapNotNull null
        val lang = c.getJSONObject("language")
        CaptionTrack(lang.getString("id"), lang.getString("label"), url)
    }

    private fun channel(c: JSONObject, h: String) = Channel(
        provider = ProviderId.PEERTUBE,
        id = "$h/${c.getString("name")}@${c.optString("host", h)}",
        name = c.optString("displayName"),
        avatar = avatar(c, h),
        banner = c.optJSONArray("banners")?.objects()?.maxByOrNull { it.optInt("width") }?.image(h),
        followers = if (c.has("followersCount")) c.optLong("followersCount") else null,
        description = c.str("description").orEmpty(),
        url = c.optString("url"),
    )

    private fun avatar(o: JSONObject, h: String): String? {
        val list = o.optJSONArray("avatars")?.objects().orEmpty().sortedBy { it.optInt("width") }
        return (list.firstOrNull { it.optInt("width") >= 100 } ?: list.lastOrNull())?.image(h)
    }

    private fun JSONObject.image(h: String) = str("fileUrl") ?: str("path")?.let { absolute(it, h) }

    private fun comment(c: JSONObject, reply: Boolean): Comment {
        val a = c.optJSONObject("account") ?: JSONObject()
        return Comment(c.getLong("id").toString(), a.optString("displayName", "—"), avatar(a, host), c.optString("text"),
            c.str("createdAt").toMillis(), c.optInt("totalReplies"), reply)
    }

    private fun absolute(path: String, h: String) = if (path.startsWith("https://")) path else "https://$h$path"

    companion object {
        /** Moderated public instances offered in Settings. */
        val PRESETS = listOf("tilvids.com", "video.blender.org", "framatube.org")
        private const val PAGE = 20
        private const val SHORTS_PAGE = 50

        fun split(id: String): Pair<String, String> = id.substringBefore('/') to id.substringAfter('/')

        private fun sort(sort: Sort, search: Boolean) = when (sort) {
            Sort.TRENDING -> if (search) "-views" else "-trending"
            Sort.VIEWS -> "-views"
            Sort.NEWEST -> "-publishedAt"
            Sort.LIKES -> "-likes"
            Sort.RELEVANCE -> if (search) "-match" else "-trending"
        }

        /** PeerTube's built-in category ids. */
        private fun categories(topic: Topic) = when (topic) {
            Topic.ALL -> emptyList()
            Topic.MUSIC -> listOf(1)
            Topic.GAMING -> listOf(7)
            Topic.LEARNING -> listOf(13)
            Topic.SCIENCE -> listOf(15)
            Topic.FILM -> listOf(2)
            Topic.ENTERTAINMENT -> listOf(9, 10)
            Topic.HOW_TO -> listOf(12)
        }
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
internal fun JSONObject.str(name: String): String? = if (isNull(name)) null else optString(name).ifEmpty { null }
internal fun String.isHttps() = startsWith("https://")
internal fun String?.toMillis(): Long = if (this == null) 0 else try {
    Instant.parse(this).toEpochMilli()
} catch (_: DateTimeParseException) { 0 }

/** For optional extras: an API failure means "none", cancellation still propagates. */
internal inline fun <T> runCatchingApi(block: () -> T): T? = try { block() } catch (_: AppError) { null }
