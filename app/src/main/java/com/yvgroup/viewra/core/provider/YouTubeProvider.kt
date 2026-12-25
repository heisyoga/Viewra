package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.model.*
import com.yvgroup.viewra.core.net.Http
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * Official YouTube Data API v3 for metadata; playback always goes through the official IFrame player.
 * Stays off until the user supplies their own API key. No scraping, no stream URLs, no downloads.
 */
class YouTubeProvider(
    private val http: Http,
    private val key: () -> String?,
    /** Package name and signing certificate, so the key can be restricted to this app in Google Cloud. */
    private val appIdentity: Map<String, String>,
    private val region: () -> String,
    private val now: () -> Instant = Instant::now,
    private val base: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
) : ContentProvider {

    override val label = "YouTube"
    override val capabilities = setOf(Capability.LIVE, Capability.COMMENTS, Capability.CHANNEL_PLAYLISTS)

    override suspend fun feed(query: FeedQuery, token: String?): Page<ContentItem> {
        val plain = query.text.isBlank() && query.date == DateWindow.ANY && query.length == Length.ANY && !query.liveOnly
        if (plain) return call("videos", token, {
            addQueryParameter("part", "snippet,contentDetails,statistics")
            addQueryParameter("chart", "mostPopular")
            addQueryParameter("regionCode", region())
            category(query.topic)?.let { addQueryParameter("videoCategoryId", it) }
        }) { page(it) { v -> item(v, v.getString("id")) } }

        val ids = call("search", token, {
            addQueryParameter("part", "id")
            addQueryParameter("type", "video")
            addQueryParameter("safeSearch", "moderate")
            addQueryParameter("videoEmbeddable", "true")
            if (query.text.isNotBlank()) addQueryParameter("q", query.text.trim())
            category(query.topic)?.let { addQueryParameter("videoCategoryId", it) }
            addQueryParameter("order", when (query.sort) {
                Sort.VIEWS, Sort.TRENDING -> "viewCount"
                Sort.NEWEST -> "date"
                Sort.LIKES -> "rating"
                Sort.RELEVANCE -> "relevance"
            })
            if (query.date != DateWindow.ANY) addQueryParameter("publishedAfter",
                now().minus(query.date.days.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS).toString())
            if (query.length != Length.ANY) addQueryParameter("videoDuration", query.length.name.lowercase())
            if (query.liveOnly) addQueryParameter("eventType", "live")
        }) { page(it) { v -> v.getJSONObject("id").str("videoId") } }
        return Page(videosById(ids.items), ids.next)
    }

    override suspend fun details(externalId: String): ContentDetails = call("videos", null, {
        addQueryParameter("part", "snippet,contentDetails,statistics,status")
        addQueryParameter("id", externalId)
    }) { o ->
        val v = o.getJSONArray("items").objects().firstOrNull() ?: throw AppError.NotFound()
        val stats = v.optJSONObject("statistics") ?: JSONObject()
        val item = item(v, externalId)
        ContentDetails(
            item = item,
            description = v.getJSONObject("snippet").optString("description"),
            likes = stats.str("likeCount")?.toLongOrNull(),
            commentCount = stats.str("commentCount")?.toLongOrNull(),
            playback = if (v.optJSONObject("status")?.optBoolean("embeddable", true) != false)
                PlaybackDescriptor.OfficialPlayer(externalId) else PlaybackDescriptor.OfficialLink(item.url),
        )
    }

    override suspend fun channel(id: String): Channel = channels("id", id).firstOrNull() ?: throw AppError.NotFound()

    override suspend fun channelVideos(id: String, sort: Sort, token: String?): Page<ContentItem> =
        // Every channel's uploads playlist is its id with UC replaced by UU: 1 quota unit instead of search's 100.
        playlistVideos("UU" + id.drop(2), token).let { p ->
            if (sort == Sort.NEWEST) p else p.copy(items = p.items.sortedByDescending { it.views ?: 0 })
        }

    override suspend fun channelPlaylists(id: String, token: String?): Page<RemotePlaylist> = call("playlists", token, {
        addQueryParameter("part", "snippet,contentDetails")
        addQueryParameter("channelId", id)
    }) { o ->
        page(o) { p ->
            val s = p.getJSONObject("snippet")
            RemotePlaylist(p.getString("id"), s.getString("title"), thumb(s, "medium"), p.getJSONObject("contentDetails").optInt("itemCount"))
        }
    }

    override suspend fun playlistVideos(id: String, token: String?): Page<ContentItem> {
        val ids = call("playlistItems", token, {
            addQueryParameter("part", "contentDetails")
            addQueryParameter("playlistId", id)
        }) { page(it) { v -> v.getJSONObject("contentDetails").str("videoId") } }
        return Page(videosById(ids.items), ids.next)
    }

    override suspend fun searchChannels(text: String, token: String?): Page<Channel> {
        val ids = call("search", token, {
            addQueryParameter("part", "id")
            addQueryParameter("type", "channel")
            addQueryParameter("q", text.trim())
        }) { page(it) { v -> v.getJSONObject("id").str("channelId") } }
        if (ids.items.isEmpty()) return Page(emptyList(), null)
        return Page(channels("id", ids.items.joinToString(",")), ids.next)
    }

    override suspend fun comments(externalId: String, token: String?): Page<Comment> = call("commentThreads", token, {
        addQueryParameter("part", "snippet")
        addQueryParameter("videoId", externalId)
        addQueryParameter("order", "relevance")
    }) { o ->
        page(o) { t ->
            val s = t.getJSONObject("snippet")
            comment(s.getJSONObject("topLevelComment"), s.optInt("totalReplyCount"), false)
        }
    }

    override suspend fun replies(externalId: String, commentId: String): List<Comment> = call("comments", null, {
        addQueryParameter("part", "snippet")
        addQueryParameter("parentId", commentId)
    }) { o -> page(o) { comment(it, 0, true) }.items }

    private suspend fun <T> call(path: String, token: String?, query: HttpUrl.Builder.() -> Unit, map: (JSONObject) -> T): T {
        val apiKey = key() ?: throw AppError.NeedsSetup()
        val url = base.newBuilder().addPathSegments("youtube/v3/$path").apply(query)
            .addQueryParameter("maxResults", "20")
            .apply { token?.let { addQueryParameter("pageToken", it) } }.build()
        // Sent as a header so the key never ends up in URLs, caches or logs.
        return http.json(url, appIdentity + ("X-Goog-Api-Key" to apiKey), map)
    }

    private suspend fun videosById(ids: List<String>): List<ContentItem> {
        if (ids.isEmpty()) return emptyList()
        return call("videos", null, {
            addQueryParameter("part", "snippet,contentDetails,statistics")
            addQueryParameter("id", ids.joinToString(","))
        }) { page(it) { v -> item(v, v.getString("id")) }.items }
    }

    private suspend fun channels(filter: String, value: String) = call("channels", null, {
        addQueryParameter("part", "snippet,statistics,brandingSettings")
        addQueryParameter(filter, value)
    }) { o ->
        page(o) { c ->
            val s = c.getJSONObject("snippet")
            val st = c.optJSONObject("statistics") ?: JSONObject()
            Channel(
                ProviderId.YOUTUBE, c.getString("id"), s.getString("title"), thumb(s, "medium"),
                c.optJSONObject("brandingSettings")?.optJSONObject("image")?.str("bannerExternalUrl")?.plus("=w1060"),
                st.str("subscriberCount")?.toLongOrNull().takeUnless { st.optBoolean("hiddenSubscriberCount") },
                st.str("videoCount")?.toLongOrNull(), s.optString("description"), "https://www.youtube.com/channel/${c.getString("id")}",
            )
        }.items
    }

    private fun <T> page(o: JSONObject, map: (JSONObject) -> T?) =
        Page(o.optJSONArray("items")?.objects().orEmpty().mapNotNull(map), o.str("nextPageToken"))

    private fun item(v: JSONObject, id: String): ContentItem {
        val s = v.getJSONObject("snippet")
        return ContentItem(
            key = ContentItem.keyOf(ProviderId.YOUTUBE, id), provider = ProviderId.YOUTUBE, externalId = id,
            title = s.getString("title"), creatorId = s.optString("channelId"), creatorName = s.optString("channelTitle"),
            thumb = thumb(s, "medium"), thumbLarge = thumb(s, "standard") ?: thumb(s, "high"),
            durationSec = seconds(v.optJSONObject("contentDetails")?.str("duration")),
            views = v.optJSONObject("statistics")?.str("viewCount")?.toLongOrNull(),
            publishedAt = s.str("publishedAt").toMillis(),
            live = s.optString("liveBroadcastContent") == "live",
            url = "https://www.youtube.com/watch?v=$id",
        )
    }

    private fun comment(c: JSONObject, replies: Int, reply: Boolean): Comment {
        val s = c.getJSONObject("snippet")
        return Comment(c.getString("id"), s.optString("authorDisplayName"), s.str("authorProfileImageUrl"),
            s.optString("textDisplay"), s.str("publishedAt").toMillis(), replies, reply)
    }

    private fun thumb(snippet: JSONObject, size: String) =
        snippet.optJSONObject("thumbnails")?.optJSONObject(size)?.str("url")

    private fun seconds(iso: String?) = try {
        iso?.let { Duration.parse(it).seconds } ?: 0
    } catch (_: DateTimeParseException) { 0 }

    private fun category(topic: Topic) = when (topic) {
        Topic.ALL -> null
        Topic.MUSIC -> "10"
        Topic.GAMING -> "20"
        Topic.LEARNING -> "27"
        Topic.SCIENCE -> "28"
        Topic.FILM -> "1"
        Topic.ENTERTAINMENT -> "24"
        Topic.HOW_TO -> "26"
    }
}
