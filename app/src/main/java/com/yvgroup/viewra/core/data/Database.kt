package com.yvgroup.viewra.core.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "playlist")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val system: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "playlist_item",
    primaryKeys = ["playlistId", "contentKey"],
    foreignKeys = [
        ForeignKey(Playlist::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(ContentItem::class, ["key"], ["contentKey"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("contentKey"), Index("playlistId", "position")],
)
data class PlaylistItem(val playlistId: Long, val contentKey: String, val position: Int)

@Entity(
    tableName = "history",
    foreignKeys = [ForeignKey(ContentItem::class, ["key"], ["contentKey"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("lastPlayedAt")],
)
data class History(
    @PrimaryKey val contentKey: String,
    val lastPlayedAt: Long,
    val positionMs: Long,
    val durationMs: Long,
    @ColumnInfo(defaultValue = "1") val plays: Int = 1,
)

@Entity(tableName = "search_history")
data class SearchEntry(@PrimaryKey val query: String, val lastUsedAt: Long, @ColumnInfo(defaultValue = "1") val uses: Int = 1)

@Entity(tableName = "follow")
data class Follow(
    @PrimaryKey val channelKey: String,
    val provider: ProviderId,
    val channelId: String,
    val name: String,
    val avatar: String?,
    val followers: Long?,
    val notify: Boolean = false,
    val followedAt: Long,
    /** Newest upload the user has already seen; drives the "new" dot and notifications. */
    val lastSeenAt: Long,
)

@Entity(
    tableName = "reaction",
    foreignKeys = [ForeignKey(ContentItem::class, ["key"], ["contentKey"], onDelete = ForeignKey.CASCADE)],
)
data class Reaction(@PrimaryKey val contentKey: String, val liked: Boolean, val at: Long)

@Entity(
    tableName = "offline",
    foreignKeys = [ForeignKey(ContentItem::class, ["key"], ["contentKey"], onDelete = ForeignKey.CASCADE)],
)
data class Offline(
    @PrimaryKey val contentKey: String,
    val downloadId: Long,
    val fileName: String,
    val height: Int,
    val createdAt: Long,
)

@Entity(tableName = "blocked")
data class Blocked(@PrimaryKey val channelKey: String, val name: String, val at: Long)

data class HistoryItem(@Embedded val item: ContentItem, val positionMs: Long, val durationMs: Long, val lastPlayedAt: Long, val plays: Int)
data class OfflineItem(@Embedded val item: ContentItem, val downloadId: Long, val fileName: String, val height: Int)
data class PlaylistSummary(@Embedded val playlist: Playlist, val count: Int, val cover: String?)

@Dao
interface LibraryDao {
    @Upsert suspend fun upsert(item: ContentItem)
    @Query("SELECT * FROM content WHERE `key` = :key") suspend fun content(key: String): ContentItem?

    // History
    @Upsert suspend fun upsert(history: History)
    @Query("SELECT * FROM history WHERE contentKey = :key") suspend fun history(key: String): History?
    @Query("SELECT c.*, h.positionMs, h.durationMs, h.lastPlayedAt, h.plays FROM history h JOIN content c ON c.`key` = h.contentKey ORDER BY h.lastPlayedAt DESC LIMIT :limit")
    fun history(limit: Int): Flow<List<HistoryItem>>
    @Query("DELETE FROM history WHERE contentKey = :key") suspend fun deleteHistory(key: String)
    @Query("DELETE FROM history") suspend fun clearHistory()
    @Query("DELETE FROM history WHERE contentKey NOT IN (SELECT contentKey FROM history ORDER BY lastPlayedAt DESC LIMIT :max)")
    suspend fun trimHistory(max: Int)

    // Search history
    @Upsert suspend fun upsert(entry: SearchEntry)
    @Query("SELECT `query` FROM search_history WHERE `query` LIKE :prefix || '%' ESCAPE '\\' ORDER BY lastUsedAt DESC LIMIT 12")
    suspend fun searches(prefix: String): List<String>
    @Query("SELECT * FROM search_history WHERE `query` = :query") suspend fun search(query: String): SearchEntry?
    @Query("SELECT * FROM search_history ORDER BY lastUsedAt DESC") suspend fun allSearches(): List<SearchEntry>
    @Query("DELETE FROM search_history WHERE `query` = :query") suspend fun deleteSearch(query: String)
    @Query("DELETE FROM search_history") suspend fun clearSearches()
    @Query("DELETE FROM search_history WHERE `query` NOT IN (SELECT `query` FROM search_history ORDER BY lastUsedAt DESC LIMIT :max)")
    suspend fun trimSearches(max: Int)
    @Query("SELECT * FROM content WHERE title LIKE '%' || :text || '%' ESCAPE '\\' OR creatorName LIKE '%' || :text || '%' ESCAPE '\\' LIMIT 30")
    suspend fun searchLocal(text: String): List<ContentItem>

    // Playlists
    @Query("""SELECT p.*, (SELECT COUNT(*) FROM playlist_item i WHERE i.playlistId = p.id) AS count,
        (SELECT c.thumb FROM playlist_item i JOIN content c ON c.`key` = i.contentKey WHERE i.playlistId = p.id ORDER BY i.position LIMIT 1) AS cover
        FROM playlist p ORDER BY p.system IS NULL, p.updatedAt DESC""")
    fun playlists(): Flow<List<PlaylistSummary>>
    @Query("SELECT * FROM playlist WHERE id = :id") fun playlist(id: Long): Flow<Playlist?>
    @Query("SELECT * FROM playlist WHERE system = :system") suspend fun systemPlaylist(system: String): Playlist?
    @Insert suspend fun insert(playlist: Playlist): Long
    @Query("UPDATE playlist SET title = :title, updatedAt = :now WHERE id = :id AND system IS NULL") suspend fun rename(id: Long, title: String, now: Long)
    @Query("DELETE FROM playlist WHERE id = :id AND system IS NULL") suspend fun deletePlaylist(id: Long)
    @Query("SELECT c.* FROM playlist_item i JOIN content c ON c.`key` = i.contentKey WHERE i.playlistId = :id ORDER BY i.position")
    fun playlistItems(id: Long): Flow<List<ContentItem>>
    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_item WHERE playlistId = :id") suspend fun nextPosition(id: Long): Int
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(item: PlaylistItem): Long
    @Query("DELETE FROM playlist_item WHERE playlistId = :id AND contentKey = :key") suspend fun removeFromPlaylist(id: Long, key: String)
    @Query("SELECT EXISTS(SELECT 1 FROM playlist_item WHERE contentKey = :key)") fun isSaved(key: String): Flow<Boolean>
    @Query("SELECT playlistId FROM playlist_item WHERE contentKey = :key") suspend fun playlistsWith(key: String): List<Long>
    @Query("UPDATE playlist_item SET position = :position WHERE playlistId = :id AND contentKey = :key") suspend fun setPosition(id: Long, key: String, position: Int)
    @Query("UPDATE playlist SET updatedAt = :now WHERE id = :id") suspend fun touch(id: Long, now: Long)

    /** Returns false when the item was already there (US-07: no silent duplicates). */
    @Transaction
    suspend fun addToPlaylist(id: Long, item: ContentItem, now: Long): Boolean {
        upsert(item)
        val added = insert(PlaylistItem(id, item.key, nextPosition(id))) != -1L
        if (added) touch(id, now)
        return added
    }

    @Transaction
    suspend fun reorder(id: Long, keys: List<String>) = keys.forEachIndexed { i, key -> setPosition(id, key, i) }

    // Follows
    @Upsert suspend fun upsert(follow: Follow)
    @Query("DELETE FROM follow WHERE channelKey = :key") suspend fun unfollow(key: String)
    @Query("SELECT * FROM follow ORDER BY name COLLATE NOCASE") fun follows(): Flow<List<Follow>>
    @Query("SELECT * FROM follow WHERE channelKey = :key") fun follow(key: String): Flow<Follow?>
    @Query("UPDATE follow SET notify = :on WHERE channelKey = :key") suspend fun setNotify(key: String, on: Boolean)
    @Query("UPDATE follow SET lastSeenAt = :at WHERE channelKey = :key AND lastSeenAt < :at") suspend fun setSeen(key: String, at: Long)

    // Reactions
    @Upsert suspend fun upsert(reaction: Reaction)
    @Query("DELETE FROM reaction WHERE contentKey = :key") suspend fun deleteReaction(key: String)
    @Query("SELECT * FROM reaction WHERE contentKey = :key") fun reaction(key: String): Flow<Reaction?>
    @Query("SELECT c.* FROM reaction r JOIN content c ON c.`key` = r.contentKey WHERE r.liked = 1 ORDER BY r.at DESC") fun liked(): Flow<List<ContentItem>>

    // Offline
    @Upsert suspend fun upsert(offline: Offline)
    @Query("SELECT * FROM offline WHERE contentKey = :key") suspend fun offline(key: String): Offline?
    @Query("SELECT c.*, o.downloadId, o.fileName, o.height FROM offline o JOIN content c ON c.`key` = o.contentKey ORDER BY o.createdAt DESC") fun offline(): Flow<List<OfflineItem>>
    @Query("DELETE FROM offline WHERE contentKey = :key") suspend fun deleteOffline(key: String)

    // Blocks
    @Upsert suspend fun upsert(blocked: Blocked)
    @Query("SELECT * FROM blocked ORDER BY at DESC") fun blocked(): Flow<List<Blocked>>
    @Query("DELETE FROM blocked WHERE channelKey = :key") suspend fun unblock(key: String)

    /** Metadata nobody references any more. YouTube metadata is also dropped after 30 days, per its policy. */
    @Query("""DELETE FROM content WHERE `key` NOT IN (SELECT contentKey FROM history) AND `key` NOT IN (SELECT contentKey FROM playlist_item)
        AND `key` NOT IN (SELECT contentKey FROM reaction) AND `key` NOT IN (SELECT contentKey FROM offline)""")
    suspend fun deleteOrphans()
}

@Database(
    entities = [ContentItem::class, Playlist::class, PlaylistItem::class, History::class, SearchEntry::class,
        Follow::class, Reaction::class, Offline::class, Blocked::class],
    version = 2,
    // 2: how often something was played or searched.
    autoMigrations = [AutoMigration(1, 2)],
)
abstract class ViewraDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    companion object {
        fun create(context: Context) =
            Room.databaseBuilder(context, ViewraDatabase::class.java, "viewra.db").build()
    }
}
