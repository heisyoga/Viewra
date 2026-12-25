package com.yvgroup.viewra.core.data

import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.provider.Searched
import com.yvgroup.viewra.core.provider.Taste
import com.yvgroup.viewra.core.provider.Watched
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Everything the user collects. Lives on the device only. */
class LibraryRepository(
    private val dao: LibraryDao,
    private val settings: () -> UserSettings,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val playlists: Flow<List<PlaylistSummary>> = dao.playlists()
    val follows: Flow<List<Follow>> = dao.follows()
    val liked: Flow<List<ContentItem>> = dao.liked()
    val offline: Flow<List<OfflineItem>> = dao.offline()
    val blocked: Flow<List<Blocked>> = dao.blocked()
    val blockedKeys: StateFlow<Set<String>> =
        blocked.map { list -> list.mapTo(HashSet()) { it.channelKey } }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    fun history(limit: Int) = dao.history(limit)

    suspend fun recordProgress(item: ContentItem, positionMs: Long, durationMs: Long) {
        if (!settings().history) return
        dao.upsert(item)
        val old = dao.history(item.key)
        val plays = if (old == null) 1 else old.plays + if (isNewPlay(old, clock(), positionMs)) 1 else 0
        dao.upsert(History(item.key, clock(), positionMs, durationMs, plays))
        dao.trimHistory(MAX_HISTORY)
    }

    suspend fun resumePosition(key: String): Long {
        if (!settings().resume) return 0
        val h = dao.history(key) ?: return 0
        return resumeFrom(h.positionMs, h.durationMs)
    }

    suspend fun deleteHistory(key: String) = dao.deleteHistory(key)
    suspend fun clearHistory() { dao.clearHistory(); dao.deleteOrphans() }

    suspend fun recordSearch(text: String) {
        val q = text.trim()
        if (q.isEmpty() || !settings().searchHistory) return
        val key = q.take(200)
        dao.upsert(SearchEntry(key, clock(), (dao.search(key)?.uses ?: 0) + 1))
        dao.trimSearches(MAX_SEARCHES)
    }
    suspend fun searches(prefix: String) = dao.searches(escapeLike(prefix.trim()))
    suspend fun deleteSearch(query: String) = dao.deleteSearch(query)
    suspend fun clearSearches() = dao.clearSearches()

    /** Only what the user lets Viewra keep: with history switched off, what was kept before no longer counts either. */
    suspend fun taste() = Taste(
        if (settings().history) history(300).first().map { Watched(it.item, it.lastPlayedAt, it.positionMs, it.durationMs, it.plays) } else emptyList(),
        if (settings().searchHistory) dao.allSearches().map { Searched(it.query, it.lastUsedAt, it.uses) } else emptyList(),
        liked.first().take(100), follows.first().mapTo(HashSet()) { it.channelKey }, clock(),
    )
    suspend fun searchLocal(text: String) = dao.searchLocal(escapeLike(text.trim()))

    fun playlist(id: Long) = dao.playlist(id)
    fun playlistItems(id: Long) = dao.playlistItems(id)
    suspend fun createPlaylist(title: String): Long? {
        val t = title.trim().take(100)
        if (t.isEmpty()) return null
        return dao.insert(Playlist(title = t, createdAt = clock(), updatedAt = clock()))
    }
    suspend fun renamePlaylist(id: Long, title: String) {
        title.trim().take(100).takeIf { it.isNotEmpty() }?.let { dao.rename(id, it, clock()) }
    }
    suspend fun deletePlaylist(id: Long) { dao.deletePlaylist(id); dao.deleteOrphans() }
    suspend fun addToPlaylist(id: Long, item: ContentItem) = dao.addToPlaylist(id, item, clock())
    suspend fun removeFromPlaylist(id: Long, key: String) = dao.removeFromPlaylist(id, key)
    suspend fun reorder(id: Long, keys: List<String>) = dao.reorder(id, keys)
    suspend fun playlistsWith(key: String): Set<Long> = dao.playlistsWith(key).toSet()
    fun isSaved(key: String) = dao.isSaved(key)
    suspend fun ensureWatchLater(title: String): Long =
        dao.systemPlaylist(WATCH_LATER)?.id
            ?: dao.insert(Playlist(title = title, system = WATCH_LATER, createdAt = clock(), updatedAt = clock()))

    fun follow(key: String) = dao.follow(key)
    suspend fun follow(channel: Channel) = dao.upsert(
        Follow(channel.key, channel.provider, channel.id, channel.name, channel.avatar, channel.followers,
            followedAt = clock(), lastSeenAt = clock()),
    )
    suspend fun unfollow(key: String) = dao.unfollow(key)
    suspend fun setNotify(key: String, on: Boolean) = dao.setNotify(key, on)
    suspend fun markSeen(key: String, at: Long) = dao.setSeen(key, at)

    fun reaction(key: String) = dao.reaction(key)
    /** Tapping the active reaction again clears it. */
    suspend fun react(item: ContentItem, liked: Boolean, current: Reaction?) {
        if (current?.liked == liked) return dao.deleteReaction(item.key)
        dao.upsert(item)
        dao.upsert(Reaction(item.key, liked, clock()))
    }

    suspend fun offlineEntry(key: String) = dao.offline(key)
    suspend fun saveOffline(item: ContentItem, entry: Offline) { dao.upsert(item); dao.upsert(entry) }
    suspend fun deleteOffline(key: String) = dao.deleteOffline(key)

    suspend fun block(key: String, name: String) { dao.upsert(Blocked(key, name, clock())); dao.unfollow(key) }
    suspend fun unblock(key: String) = dao.unblock(key)

    suspend fun maintain() {
        dao.deleteOrphans()
    }

    companion object {
        const val WATCH_LATER = "watch_later"
        const val MAX_HISTORY = 1_000
        const val MAX_SEARCHES = 50

        /** Not worth resuming in the first 5 s; the last 5% (or 15 s) counts as finished. */
        fun resumeFrom(positionMs: Long, durationMs: Long): Long {
            if (positionMs < 5_000) return 0
            if (durationMs > 0 && positionMs > durationMs - maxOf(15_000, durationMs / 20)) return 0
            return positionMs
        }

        /** Progress is saved every few seconds; only coming back later, or starting a finished video over, is another play. */
        fun isNewPlay(old: History, now: Long, positionMs: Long) = now - old.lastPlayedAt > 10 * 60_000 ||
            old.positionMs > positionMs + 30_000 && old.positionMs > 5_000 && resumeFrom(old.positionMs, old.durationMs) == 0L

        fun escapeLike(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    }
}
