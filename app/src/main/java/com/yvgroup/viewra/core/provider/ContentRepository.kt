package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Applies the user's own rules (blocked channels) to every list. */
class ContentRepository(
    private val settings: () -> UserSettings,
    private val library: LibraryRepository,
    private val youTube: YouTubeProvider,
) {
    val source: ContentProvider get() = youTube

    suspend fun feed(query: FeedQuery, token: String?) = source.feed(query, token).visible()

    /** Items saved from a source Viewra no longer has still open on their own page. */
    suspend fun details(item: ContentItem) =
        if (item.provider == ProviderId.YOUTUBE) source.details(item.externalId) else ContentDetails(item, playback = PlaybackDescriptor.OfficialLink(item.url))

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

    /** Channels behind what is popular now, from one listing: opening each channel would be a dozen more requests. */
    suspend fun suggestedChannels(): List<Channel> = source.feed(FeedQuery()).items
        .filter { it.creatorId.isNotEmpty() && it.channelKey !in library.blockedKeys.value }.distinctBy { it.creatorId }.take(20)
        .map { Channel(it.provider, it.creatorId, it.creatorName, it.creatorAvatar) }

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
