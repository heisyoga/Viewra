package com.yvgroup.viewra

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.data.ViewraDatabase
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, ViewraDatabase::class.java).build()
    private val scope = CoroutineScope(Dispatchers.Default)
    private var settings = UserSettings()
    private var time = 1_000L
    private val library = LibraryRepository(db.library(), { settings }, scope) { time++ }

    @After fun close() { scope.cancel(); db.close() }

    private fun item(n: Int, provider: ProviderId = ProviderId.PEERTUBE) =
        ContentItem(ContentItem.keyOf(provider, "h/$n"), provider, "h/$n", "Video $n", creatorId = "h/c", durationSec = 600)

    @Test fun playlistRejectsDuplicatesAndKeepsOrder() = runBlocking {
        val id = library.createPlaylist("  Mine ")!!
        assertNull(library.createPlaylist("   "))
        (1..3).forEach { assertTrue(library.addToPlaylist(id, item(it))) }
        assertFalse(library.addToPlaylist(id, item(2)))
        library.reorder(id, listOf(3, 1, 2).map { item(it).key })
        assertEquals(listOf("Video 3", "Video 1", "Video 2"), library.playlistItems(id).first().map { it.title })
        assertEquals(3, library.playlists.first().single().count)
        library.deletePlaylist(id)
        assertTrue(library.playlists.first().isEmpty())
        assertNull(db.library().content(item(1).key))
    }

    @Test fun historyResumesClearsAndCanBeOff() = runBlocking {
        library.recordProgress(item(1), 120_000, 600_000)
        assertEquals(120_000, library.resumePosition(item(1).key))
        val liked = item(2)
        library.react(liked, true, null)
        library.clearHistory()
        assertEquals(0, library.resumePosition(item(1).key))
        assertNotNull("likes survive clearing history", db.library().content(liked.key))
        settings = settings.copy(history = false)
        library.recordProgress(item(3), 120_000, 600_000)
        assertTrue(library.history(10).first().isEmpty())
    }

    @Test fun searchHistoryIsBoundedAndEscaped() = runBlocking {
        repeat(60) { library.recordSearch("query $it") }
        library.recordSearch("100% sure")
        assertEquals(listOf("100% sure"), library.searches("100%"))
        assertTrue(library.searches("1%0").isEmpty())
        db.query("SELECT COUNT(*) FROM search_history", null).use { it.moveToFirst(); assertEquals(LibraryRepository.MAX_SEARCHES, it.getInt(0)) }
    }

    @Test fun followBlockAndReactionToggle() = runBlocking {
        val ch = Channel(ProviderId.PEERTUBE, "h/c", "Chan")
        library.follow(ch)
        assertNotNull(library.follow(ch.key).first())
        library.block(ch.key, ch.name)
        assertNull(library.follow(ch.key).first())
        library.react(item(1), true, null)
        library.react(item(1), true, library.reaction(item(1).key).first())
        assertNull(library.reaction(item(1).key).first())
    }

    @Test fun historyIsKept() = runBlocking {
        library.recordProgress(item(1, ProviderId.YOUTUBE), 60_000, 600_000)
        library.recordProgress(item(2), 60_000, 600_000)
        time += 31L * 24 * 60 * 60 * 1000
        library.maintain()
        assertEquals(2, library.history(10).first().size)
    }

    @Test fun playsAndSearchesAreCounted() = runBlocking {
        val i = item(1, ProviderId.YOUTUBE)
        library.recordProgress(i, 60_000, 600_000)
        library.recordProgress(i, 65_000, 600_000)
        assertEquals(1, library.history(1).first().single().plays)
        time += 60 * 60_000
        library.recordProgress(i, 70_000, 600_000)
        assertEquals(2, library.history(1).first().single().plays)
        repeat(3) { library.recordSearch("rendang") }
        assertEquals(3, db.library().search("rendang")!!.uses)
        assertTrue("rendang" in library.taste().words)
        settings = settings.copy(history = false, searchHistory = false)
        assertTrue("switched off means unused", library.taste().isEmpty)
    }

    /** The database of 0.2.0 opens with its history, counted as played once. */
    @Test fun upgradesFromVersion1() = runBlocking {
        val name = "upgrade-test.db"
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, 0, null).use { old ->
            old.execSQL("CREATE TABLE content (`key` TEXT NOT NULL, provider TEXT NOT NULL, externalId TEXT NOT NULL, title TEXT NOT NULL, creatorId TEXT NOT NULL, creatorName TEXT NOT NULL, creatorAvatar TEXT, thumb TEXT, thumbLarge TEXT, durationSec INTEGER NOT NULL, views INTEGER, publishedAt INTEGER NOT NULL, live INTEGER NOT NULL, portrait INTEGER NOT NULL, url TEXT NOT NULL, audioOnly INTEGER NOT NULL, PRIMARY KEY(`key`))")
            old.execSQL("CREATE TABLE playlist (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, system TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
            old.execSQL("CREATE TABLE playlist_item (playlistId INTEGER NOT NULL, contentKey TEXT NOT NULL, position INTEGER NOT NULL, PRIMARY KEY(playlistId, contentKey), FOREIGN KEY(playlistId) REFERENCES playlist(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(contentKey) REFERENCES content(`key`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            old.execSQL("CREATE INDEX index_playlist_item_contentKey ON playlist_item (contentKey)")
            old.execSQL("CREATE INDEX index_playlist_item_playlistId_position ON playlist_item (playlistId, position)")
            old.execSQL("CREATE TABLE history (contentKey TEXT NOT NULL, lastPlayedAt INTEGER NOT NULL, positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL, PRIMARY KEY(contentKey), FOREIGN KEY(contentKey) REFERENCES content(`key`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            old.execSQL("CREATE INDEX index_history_lastPlayedAt ON history (lastPlayedAt)")
            old.execSQL("CREATE TABLE search_history (query TEXT NOT NULL, lastUsedAt INTEGER NOT NULL, PRIMARY KEY(query))")
            old.execSQL("CREATE TABLE follow (channelKey TEXT NOT NULL, provider TEXT NOT NULL, channelId TEXT NOT NULL, name TEXT NOT NULL, avatar TEXT, followers INTEGER, notify INTEGER NOT NULL, followedAt INTEGER NOT NULL, lastSeenAt INTEGER NOT NULL, PRIMARY KEY(channelKey))")
            old.execSQL("CREATE TABLE reaction (contentKey TEXT NOT NULL, liked INTEGER NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(contentKey), FOREIGN KEY(contentKey) REFERENCES content(`key`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            old.execSQL("CREATE TABLE offline (contentKey TEXT NOT NULL, downloadId INTEGER NOT NULL, fileName TEXT NOT NULL, height INTEGER NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(contentKey), FOREIGN KEY(contentKey) REFERENCES content(`key`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            old.execSQL("CREATE TABLE blocked (channelKey TEXT NOT NULL, name TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(channelKey))")
            old.execSQL("INSERT INTO content VALUES ('YOUTUBE|a','YOUTUBE','a','Old','c','C',NULL,NULL,NULL,600,NULL,0,0,0,'',0)")
            old.execSQL("INSERT INTO history VALUES ('YOUTUBE|a', 5, 60000, 600000)")
            old.execSQL("INSERT INTO search_history VALUES ('lama', 5)")
            old.version = 1
        }
        val new = Room.databaseBuilder(context, ViewraDatabase::class.java, name).build()
        try {
            assertEquals(1, new.library().history(5).first().single().plays)
            assertEquals(1, new.library().allSearches().single().uses)
        } finally {
            new.close()
            context.deleteDatabase(name)
        }
    }
}
