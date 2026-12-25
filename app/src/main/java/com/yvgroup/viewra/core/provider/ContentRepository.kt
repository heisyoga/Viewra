package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Applies the user's own rules (blocked channels) to every list. */
class ContentRepository(
    private val settings: () -> UserSettings,
    private val library: LibraryRepository,
    private val youTube: YouTubeProvider,
) {
    val source: ContentProvider get() = youTube

    suspend fun feed(query: FeedQuery, token: String?) = source.feed(query, token).visible()

    /** The seeds behind the feed being paged through. Its cursors belong to exactly these sources. */
    private var seeds = Seeds()

    /** Home: [feed] started from this person's interests and ordered by them. */
    suspend fun home(query: FeedQuery, token: String?): Page<ContentItem> {
        val taste = taste() ?: return feed(query, token)
        if (query.topic != Topic.ALL || query.liveOnly) return feed(query, token).let { it.copy(items = taste.rank(it.items)) }
        // Which text finds what is decided by the source, so the chosen searches are sent to it like any typed search.
        if (token == null) seeds = taste.seeds()
        val page = feed(query.copy(searches = seeds.searches, channels = seeds.channels), token)
        return page.copy(items = taste.rank(page.items))
    }

    /** Null when personal recommendations are off or there is nothing to go on yet. */
    private suspend fun taste(): Taste? =
        // Off the main thread, which is busy drawing the first screen when Home asks.
        if (settings().recommendations) withContext(Dispatchers.Default) { library.taste().takeUnless { it.isEmpty } } else null

    /** Tells a screen whether its suggestions are out of date. */
    suspend fun tasteSignature(): Int = taste()?.signature ?: 0

    /** Items saved from a source Viewra no longer has stay listed, but can no longer be played. */
    suspend fun details(item: ContentItem) =
        if (item.provider == ProviderId.YOUTUBE) source.details(item.externalId) else ContentDetails(item, playback = PlaybackDescriptor.Unavailable(PlaybackDescriptor.Reason.REMOVED))

    /** The source's own suggestions, channels this device follows or has watched first. [details] saves asking twice. */
    suspend fun related(item: ContentItem, details: ContentDetails?): List<ContentItem> {
        if (item.provider != ProviderId.YOUTUBE) return emptyList()
        val list = details?.related.orEmpty().ifEmpty { runCatchingApi { source.channelVideos(item.creatorId, Sort.NEWEST).items }.orEmpty() }
        val familiar = if (settings().recommendations) familiarChannels() else emptySet()
        return rank(list, familiar).distinctBy { it.key }.filter { it.key != item.key && it.channelKey !in library.blockedKeys.value }.take(20)
    }

    /** Read from this device's own follows and history; nothing is sent anywhere. */
    private suspend fun familiarChannels(): Set<String> =
        library.follows.first().mapTo(HashSet()) { it.channelKey } + library.history(50).first().map { it.item.channelKey }

    /** Channels watched most, channels that match past searches, then the ones behind what is popular now. */
    suspend fun suggestedChannels(): List<Channel> = coroutineScope {
        val taste = taste()
        val popular = async {
            source.feed(FeedQuery()).items.filter { it.creatorId.isNotEmpty() }.distinctBy { it.creatorId }.take(20)
                .map { Channel(it.provider, it.creatorId, it.creatorName, it.creatorAvatar) }
        }
        if (taste == null) return@coroutineScope popular.await().allowed()
        val matching = parallel(taste.seeds().searches) { q -> runCatchingApi { source.searchChannels(q).items.take(8) }.orEmpty() }
        val found = YouTubeProvider.interleave(matching) + popular.await()
        taste.rankChannels(found.allowed()).allowed()
    }

    private fun List<Channel>.allowed() = filter { it.key !in library.blockedKeys.value }

    /** Newest uploads from followed channels. */
    suspend fun followedFeed(portraitOnly: Boolean = false): List<ContentItem> {
        val follows = library.follows.first().filter { it.provider == ProviderId.YOUTUBE }
        if (follows.isEmpty()) return emptyList()
        var failure: AppError? = null
        val all = parallel(follows) { f ->
            try {
                if (portraitOnly) source.channelShorts(f.channelId).take(10) else source.channelVideos(f.channelId, Sort.NEWEST).items
            } catch (e: AppError) {
                failure = e
                emptyList()
            }
        }.flatten()
        if (all.isEmpty()) failure?.let { throw it }
        return all.sortedByDescending { it.publishedAt }.take(60)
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
