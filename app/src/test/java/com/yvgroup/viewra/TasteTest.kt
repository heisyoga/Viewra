package com.yvgroup.viewra

import com.yvgroup.viewra.core.data.History
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.playback.Autoplay
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.provider.Searched
import com.yvgroup.viewra.core.provider.Taste
import com.yvgroup.viewra.core.provider.Watched
import com.yvgroup.viewra.core.provider.channelKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TasteTest {
    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun item(n: Int, channel: String, title: String = "clip$n", views: Long = 1_000) = ContentItem(
        ContentItem.keyOf(ProviderId.YOUTUBE, "$n"), ProviderId.YOUTUBE, "$n", title, creatorId = channel, creatorName = channel, views = views,
    )
    private fun watched(i: ContentItem, daysAgo: Int = 0, share: Double = 0.8, plays: Int = 1) = Watched(i, now - daysAgo * day, (600_000 * share).toLong(), 600_000, plays)
    private fun taste(w: List<Watched> = emptyList(), s: List<Searched> = emptyList(), followed: Set<String> = emptySet()) = Taste(w, s, emptyList(), followed, now)

    @Test fun `without signals the source's order stays`() {
        val items = (1..5).map { item(it, "c$it") }
        assertTrue(taste().isEmpty)
        assertEquals(items, taste().rank(items))
    }

    @Test fun `replayed and recent channels weigh more`() {
        val t = taste(listOf(watched(item(1, "often"), plays = 6), watched(item(2, "once")), watched(item(3, "old"), daysAgo = 90)))
        val w = { c: String -> t.channels.getValue(item(0, c).channelKey) }
        assertTrue(w("often") > w("once") && w("once") > w("old"))
    }

    @Test fun `a video left after a few seconds does not count`() {
        assertTrue(taste(listOf(Watched(item(1, "a"), now, 4_000, 600_000, 1))).isEmpty)
    }

    @Test fun `watched channels and searched subjects come first`() {
        val t = taste(listOf(watched(item(1, "fav"))), listOf(Searched("resep rendang", now, 3)))
        val hits = listOf(item(10, "x", "news", 9_000_000), item(11, "fav", "news"), item(12, "y", "Resep Rendang Padang"), item(13, "z", "weather", 9_000_000))
        assertEquals(setOf("11", "12"), t.rank(hits).take(2).map { it.externalId }.toSet())
    }

    @Test fun `ranking keeps every item, spreads channels and leaves room for the unknown`() {
        val t = taste(listOf(watched(item(1, "fav"), plays = 9)))
        val items = (10..29).map { item(it, "fav") } + (30..49).map { item(it, "new$it") }
        val r = t.rank(items)
        assertEquals(items.toSet(), r.toSet())
        assertEquals(items.size, r.size)
        assertEquals("fav", r.first().creatorId)
        assertNotEquals("fav", r[4].creatorId)
        assertTrue(r.take(10).count { it.creatorId == "fav" } < 9)
    }

    @Test fun `finished videos step back`() {
        val done = item(1, "fav")
        val r = taste(listOf(watched(done, share = 1.0))).rank(listOf(done, item(2, "fav"), item(3, "other")))
        assertEquals("1", r.last().externalId)
    }

    @Test fun `seeds hold the strongest interest and are not repeated`() {
        val searches = (1..10).map { Searched("topic$it", now - it * day, if (it == 1) 9 else 1) } + Searched("video", now, 50)
        val t = taste((1..10).map { watched(item(it, "c$it"), daysAgo = it) }, searches)
        repeat(20) { n ->
            val s = t.seeds(Random(n))
            assertEquals("topic1", s.searches.first())
            assertEquals("c1", s.channels.first())
            assertEquals(3, s.channels.toSet().size)
            assertFalse("video" in s.searches)
        }
        assertTrue("other interests take turns", (0..20).map { t.seeds(Random(it)).channels }.toSet().size > 1)
    }

    @Test fun `channels are ordered by viewing, then by searches`() {
        val t = taste(listOf(watched(item(1, "often"), plays = 5), watched(item(2, "once"))), listOf(Searched("fotografi", now, 1)))
        fun ch(id: String) = Channel(ProviderId.YOUTUBE, id, id)
        val r = t.rankChannels(listOf(ch("popular"), ch("Belajar Fotografi"), ch("once"))).map { it.id }
        assertEquals(listOf("often", "once", "Belajar Fotografi", "popular"), r)
        val named = listOf(ch("Fotografi").copy(followers = 5), ch("Kelas Fotografi Kamera").copy(followers = 90_000))
        assertEquals(listOf("often", "once", "Kelas Fotografi Kamera"), t.rankChannels(named).map { it.id })
    }

    @Test fun `saving progress is one play, coming back is another`() {
        val h = History("k", now, 300_000, 600_000)
        assertFalse(LibraryRepository.isNewPlay(h, now + 5_000, 305_000))
        assertFalse("seeking back", LibraryRepository.isNewPlay(h, now + 5_000, 10_000))
        assertTrue("later", LibraryRepository.isNewPlay(h, now + 3_600_000, 305_000))
        assertTrue("again from the start", LibraryRepository.isNewPlay(h.copy(positionMs = 599_000), now + 5_000, 1_500))
    }

    @Test fun `autoplay moves on to something not played yet`() {
        val a = item(1, "x"); val b = item(2, "x"); val live = item(3, "x").copy(live = true)
        assertEquals(b, Autoplay.pick(listOf(live, a, b), "none", setOf(a.key)))
        assertEquals(a, Autoplay.pick(listOf(live, a, b), "none", setOf(a.key, b.key)))
        assertEquals(null, Autoplay.pick(listOf(live, a), a.key, emptySet()))
    }
}
