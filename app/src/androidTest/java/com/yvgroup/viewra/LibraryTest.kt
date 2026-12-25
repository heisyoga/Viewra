package com.yvgroup.viewra

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.SecretStore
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

    @Test fun oldYouTubeMetadataExpires() = runBlocking {
        library.recordProgress(item(1, ProviderId.YOUTUBE), 60_000, 600_000)
        library.recordProgress(item(2), 60_000, 600_000)
        time += 31L * 24 * 60 * 60 * 1000
        library.maintain()
        assertEquals(listOf("Video 2"), library.history(10).first().map { it.item.title })
    }

    @Test fun secretsRoundTripAndAreNotStoredInClear() {
        val store = SecretStore(context)
        store.put("test", "s3cret-value")
        assertEquals("s3cret-value", store.get("test"))
        val raw = context.getSharedPreferences("secrets", 0).getString("test", null)!!
        assertFalse(raw.contains("s3cret"))
        store.put("test", null)
        assertNull(store.get("test"))
    }
}
