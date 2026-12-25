package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.model.*
import com.yvgroup.viewra.core.net.Http
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Picks the provider for each request and applies the user's own rules (blocked channels) to every list. */
class ContentRepository(
    private val http: Http,
    private val settings: () -> UserSettings,
    private val library: LibraryRepository,
    private val youTube: YouTubeProvider,
) {
    /** What the browsing screens show. */
    val active: ContentProvider
        get() = if (settings().source == ProviderId.YOUTUBE) youTube else PeerTubeProvider(http, settings().instance)

    /** The provider that owns a saved item, whatever is active now. */
    fun of(id: ProviderId): ContentProvider =
        if (id == ProviderId.YOUTUBE) youTube else PeerTubeProvider(http, settings().instance)

    suspend fun feed(query: FeedQuery, token: String?) = active.feed(query, token).visible()

    suspend fun details(item: ContentItem) = of(item.provider).details(item.externalId)

    suspend fun channelVideos(provider: ProviderId, id: String, sort: Sort, token: String?) =
        of(provider).channelVideos(id, sort, token)

    /** Same creator first, then the same topic feed; the item itself is never repeated. */
    suspend fun related(item: ContentItem): List<ContentItem> = coroutineScope {
        val p = of(item.provider)
        val same = async { if (item.creatorId.isEmpty()) emptyList() else runCatchingApi { p.channelVideos(item.creatorId, Sort.NEWEST).items }.orEmpty() }
        val other = async { runCatchingApi { p.feed(FeedQuery()).items }.orEmpty() }
        val familiar = if (settings().recommendations) familiarChannels() else emptySet()
        (same.await().take(6) + rank(other.await(), familiar)).distinctBy { it.key }
            .filter { it.key != item.key && it.channelKey !in library.blockedKeys.value }.take(20)
    }

    /** Read from this device's own follows and history; nothing is sent anywhere. */
    private suspend fun familiarChannels(): Set<String> =
        library.follows.first().mapTo(HashSet()) { it.channelKey } + library.history(50).first().map { it.item.channelKey }

    /** Channels behind what is popular now: cheap, and never lists empty accounts. */
    suspend fun suggestedChannels(): List<Channel> {
        val p = active
        val videos = p.feed(FeedQuery(sort = Sort.VIEWS)).items + runCatchingApi { p.feed(FeedQuery()).items }.orEmpty()
        val seeds = videos.filter { it.creatorId.isNotEmpty() && it.channelKey !in library.blockedKeys.value }.distinctBy { it.creatorId }.take(15)
        return parallel(seeds) { v ->
            runCatchingApi { p.channel(v.creatorId) } ?: Channel(v.provider, v.creatorId, v.creatorName, v.creatorAvatar)
        }
    }

    /** Newest uploads from followed channels. */
    suspend fun followedFeed(portraitOnly: Boolean = false): List<ContentItem> {
        val follows = library.follows.first()
        if (follows.isEmpty()) return emptyList()
        var failure: AppError? = null
        val all = parallel(follows) { f ->
            try {
                of(f.provider).channelVideos(f.channelId, Sort.NEWEST).items
            } catch (e: AppError) {
                failure = e
                emptyList()
            }
        }.flatten()
        if (all.isEmpty()) failure?.let { throw it }
        return all.filter { !portraitOnly || it.portrait }.sortedByDescending { it.publishedAt }.take(60)
    }

    private suspend fun <T, R> parallel(items: List<T>, block: suspend (T) -> R): List<R> = coroutineScope {
        val gate = Semaphore(4)
        items.map { async { gate.withPermit { block(it) } } }.awaitAll()
    }

    private fun Page<ContentItem>.visible() = copy(items = items.filter { it.channelKey !in library.blockedKeys.value })

    companion object {
        /** Familiar channels first; otherwise the provider's order is kept. */
        fun rank(items: List<ContentItem>, familiar: Set<String>) = items.sortedByDescending { it.channelKey in familiar }
    }
}

val ContentItem.channelKey get() = ContentItem.keyOf(provider, creatorId)
