package com.yvgroup.viewra.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** PEERTUBE only labels items saved by the first alpha; it is no longer a source. */
enum class ProviderId { PEERTUBE, YOUTUBE, LOCAL }

/**
 * One playable thing, from any source. [key] is the stable identity used by playlists, history and
 * the player.
 */
@Entity(tableName = "content")
data class ContentItem(
    @PrimaryKey val key: String,
    val provider: ProviderId,
    val externalId: String,
    val title: String,
    val creatorId: String = "",
    val creatorName: String = "",
    val creatorAvatar: String? = null,
    val thumb: String? = null,
    val thumbLarge: String? = null,
    val durationSec: Long = 0,
    val views: Long? = null,
    val publishedAt: Long = 0,
    val live: Boolean = false,
    val portrait: Boolean = false,
    /** Official page for remote items, content:// uri for local ones. */
    val url: String = "",
    val audioOnly: Boolean = false,
) {
    companion object {
        fun keyOf(provider: ProviderId, externalId: String) = "${provider.name}|$externalId"
    }
}

data class Page<T>(val items: List<T>, val next: String?)

data class StreamFile(val height: Int, val fps: Int, val url: String, val sizeBytes: Long)

data class CaptionTrack(val language: String, val label: String, val url: String)

data class ContentDetails(
    val item: ContentItem,
    val description: String = "",
    val likes: Long? = null,
    val dislikes: Long? = null,
    val commentCount: Long? = null,
    val licence: String? = null,
    val category: String? = null,
    val playback: PlaybackDescriptor,
    /** Files the publisher explicitly offers for download; empty when they don't. */
    val downloads: List<StreamFile> = emptyList(),
    /** What the source suggests next, when it comes with the details anyway. */
    val related: List<ContentItem> = emptyList(),
)

/** How an item may be played. The provider decides; the UI never works around it. */
sealed interface PlaybackDescriptor {
    data class Native(
        val hlsUrl: String?,
        val files: List<StreamFile>,
        val captions: List<CaptionTrack> = emptyList(),
    ) : PlaybackDescriptor

    data class OfficialLink(val url: String) : PlaybackDescriptor
    data class Unavailable(val reason: Reason) : PlaybackDescriptor

    enum class Reason { PRIVATE, PROCESSING, REMOVED }
}

data class Channel(
    val provider: ProviderId,
    val id: String,
    val name: String,
    val avatar: String? = null,
    val banner: String? = null,
    val followers: Long? = null,
    val videoCount: Long? = null,
    val description: String = "",
    val url: String = "",
) {
    val key get() = ContentItem.keyOf(provider, id)
}

data class RemotePlaylist(val id: String, val title: String, val thumb: String?, val count: Int)

data class Comment(
    val id: String,
    val author: String,
    val avatar: String?,
    val text: String,
    val publishedAt: Long,
    val replyCount: Int,
    val isReply: Boolean = false,
)

enum class Sort { TRENDING, VIEWS, NEWEST, LIKES, RELEVANCE }
enum class DateWindow(val days: Int) { ANY(0), TODAY(1), WEEK(7), MONTH(31), YEAR(366) }
enum class Length { ANY, SHORT, MEDIUM, LONG }
enum class Topic { ALL, MUSIC, GAMING, LEARNING, SCIENCE, FILM, ENTERTAINMENT, HOW_TO }

data class FeedQuery(
    val text: String = "",
    val topic: Topic = Topic.ALL,
    val sort: Sort = Sort.TRENDING,
    val date: DateWindow = DateWindow.ANY,
    val length: Length = Length.ANY,
    val liveOnly: Boolean = false,
    val shortsOnly: Boolean = false,
    /** Personal starting points; the source also adds what is popular. */
    val searches: List<String> = emptyList(),
    val channels: List<String> = emptyList(),
)

enum class Capability { NATIVE_PLAYBACK, SHORTS, LIVE, COMMENTS, CHANNEL_PLAYLISTS, DOWNLOAD }

/** Every failure the UI has to explain, already classified. */
sealed class AppError(cause: Throwable? = null) : Exception(cause) {
    class Offline(cause: Throwable? = null) : AppError(cause)
    class Denied : AppError()
    class NotFound : AppError()
    class RateLimited : AppError()
    class Service(cause: Throwable? = null) : AppError(cause)
}
