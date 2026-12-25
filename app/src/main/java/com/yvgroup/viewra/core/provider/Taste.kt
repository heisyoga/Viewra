package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentItem
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/** One watched video, as far as preferences care. */
data class Watched(val item: ContentItem, val at: Long, val positionMs: Long, val durationMs: Long, val plays: Int)

/** One past search. */
data class Searched(val text: String, val at: Long, val uses: Int)

/** What to ask the source for, on top of what is popular. */
data class Seeds(val searches: List<String> = emptyList(), val channels: List<String> = emptyList()) {
    val isEmpty get() = searches.isEmpty() && channels.isEmpty()
}

/**
 * What this person likes, worked out on the device from what they watch, replay, search, like and follow.
 * Everything fades: something from three weeks ago counts half as much as the same thing today.
 */
class Taste(
    watched: List<Watched>,
    searched: List<Searched>,
    liked: List<ContentItem>,
    followed: Set<String>,
    private val now: Long,
) {
    /** Channel key to weight. */
    val channels: Map<String, Double>
    /** Word to weight, from titles and searches. */
    val words: Map<String, Double>
    private val names = HashMap<String, Channel>()
    private val searches: List<Pair<String, Double>>
    /** Words from the titles of at least two different videos; one title alone says little. */
    private val themes: List<Pair<String, Double>>
    private val finished = HashSet<String>()

    init {
        val ch = HashMap<String, Double>()
        val w = HashMap<String, Double>()
        val seenIn = HashMap<String, Int>()
        val title = HashMap<String, Double>()
        for (v in watched) {
            val i = v.item
            val share = if (v.durationMs > 0) (v.positionMs.toDouble() / v.durationMs).coerceIn(0.0, 1.0) else 0.5
            if (share > 0.9) finished += i.key
            // Opening something and leaving again is not a preference.
            if (v.positionMs < 15_000 && share < 0.3) continue
            val weight = fade(v.at) * (0.3 + 0.7 * share) * (1 + ln(v.plays.coerceAtLeast(1).toDouble()))
            if (i.creatorId.isNotEmpty()) {
                ch.merge(i.channelKey, weight, Double::plus)
                val known = names[i.channelKey]
                if (known?.avatar == null) names[i.channelKey] = Channel(i.provider, i.creatorId, i.creatorName, i.creatorAvatar)
            }
            for (t in words(i.title)) { title.merge(t, weight, Double::plus); seenIn.merge(t, 1, Int::plus) }
        }
        for (i in liked) {
            if (i.creatorId.isNotEmpty()) ch.merge(i.channelKey, 0.8, Double::plus)
            for (t in words(i.title)) title.merge(t, 0.4, Double::plus)
        }
        for (key in followed) ch.merge(key, 1.5, Double::plus)
        title.forEach { (t, x) -> w.merge(t, x * 0.5, Double::plus) }
        searches = searched.map { it.text to fade(it.at) * (1 + ln(it.uses.coerceAtLeast(1).toDouble())) }
            .filter { words(it.first).isNotEmpty() }.sortedByDescending { it.second }
        for ((text, x) in searches) for (t in words(text)) w.merge(t, x * 1.5, Double::plus)
        channels = ch
        words = w
        themes = title.filter { (t, _) -> (seenIn[t] ?: 0) >= 2 }.toList().sortedByDescending { it.second }
    }

    val isEmpty get() = channels.isEmpty() && words.isEmpty()

    /** Changes only when the ranking would noticeably change. */
    val signature: Int get() = channels.toList().sortedByDescending { it.second }.take(6).map { it.first }.hashCode() * 31 + searches.take(4).map { it.first }.hashCode()

    private fun fade(at: Long) = 0.5.pow((now - at).coerceAtLeast(0) / HALF_LIFE)

    /** The strongest interests always, the others by lot, so a refresh brings something new. */
    fun seeds(random: Random = Random.Default): Seeds {
        val topics = searches.map { it.first to it.second }.toMutableList()
        if (themes.size >= 2) topics += themes.take(2).joinToString(" ") { it.first } to themes[1].second
        return Seeds(
            draw(topics, 3, random).distinctBy { it.lowercase() },
            draw(channels.filterKeys { it.startsWith("YOUTUBE|") }.toList(), 3, random).map { it.substringAfter('|') },
        )
    }

    private fun draw(from: List<Pair<String, Double>>, count: Int, random: Random): List<String> {
        val left = from.sortedByDescending { it.second }.take(12).toMutableList()
        val out = ArrayList<String>()
        while (left.isNotEmpty() && out.size < count) {
            var at = random.nextDouble() * left.sumOf { it.second }
            val pick = if (out.isEmpty()) left.first() else left.firstOrNull { at -= it.second; at <= 0 } ?: left.last()
            out += pick.first
            left -= pick
        }
        return out
    }

    private fun match(text: String): Double = words(text).sumOf { words[it] ?: 0.0 }.let { it / (it + 1.5) }
    private fun familiarity(key: String): Double = (channels[key] ?: 0.0).let { it / (it + 1.5) }

    private fun score(i: ContentItem): Double {
        val fresh = if (i.publishedAt > 0) 0.5.pow((now - i.publishedAt).coerceAtLeast(0) / (14 * DAY)) else 0.0
        val popular = ln(1.0 + (i.views ?: 0)) / 21 // about 1 at a billion views
        return familiarity(i.channelKey) + match(i.title) + 0.35 * fresh + 0.25 * popular - if (i.key in finished) 1.5 else 0.0
    }

    /**
     * Best match first. A channel loses ground each time it appears so it cannot fill the screen, and every
     * fifth place goes to something from outside the known interests.
     */
    fun rank(items: List<ContentItem>): List<ContentItem> {
        if (isEmpty) return items
        val left = items.map { it to score(it) }.sortedByDescending { it.second }.toMutableList()
        val out = ArrayList<ContentItem>(items.size)
        while (left.isNotEmpty()) {
            val recent = out.takeLast(8).groupingBy { it.channelKey }.eachCount()
            fun value(c: Pair<ContentItem, Double>) = c.second - 0.45 * (recent[c.first.channelKey] ?: 0)
            val unknown = if (out.size % 5 == 4) left.filter { (i, _) -> i.channelKey !in channels && match(i.title) < 0.2 } else emptyList()
            val pick = unknown.ifEmpty { left }.maxBy(::value)
            left -= pick
            out += pick.first
        }
        return out
    }

    /** Channels watched most come first, then new ones that match. [found] keeps its order between equals. */
    fun rankChannels(found: List<Channel>, limit: Int = 30): List<Channel> {
        val known = names.values.sortedByDescending { channels[it.key] ?: 0.0 }.take(MAX_KNOWN).map { k ->
            found.firstOrNull { it.key == k.key } ?: k
        }
        val keys = known.mapTo(HashSet()) { it.key }
        return (known + found.filter { it.key !in keys }.distinctBy { it.key }
            // Search also finds near-empty channels that merely carry the same name.
            .filter { (it.followers ?: 1_000) >= 1_000 || familiarity(it.key) > 0 }
            .sortedByDescending { familiarity(it.key) + match(it.name + " " + it.description) }).take(limit)
    }

    companion object {
        private const val DAY = 86_400_000.0
        private const val HALF_LIFE = 21 * DAY
        /** Leaves most of the list for discovery. */
        private const val MAX_KNOWN = 8

        /** Words that are in every other title and say nothing about taste. */
        private val COMMON = """the and for with you your this that from are was how what why who when not all new more just out into about
            video videos official full live stream music lyric lyrics audio feat episode eps part shorts short trailer channel hd 4k vs
            yang dan dari untuk dengan ini itu ada apa cara tidak bukan pada saat aku kamu kita dia akan bisa jadi lagi sudah belum banget
            terbaru lagu resmi lirik indonesia hari cover version remix 2024 2025 2026 2027""".split(Regex("\\s+")).toHashSet()
        private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

        fun words(text: String): Set<String> = text.lowercase().split(SPLIT).filterTo(LinkedHashSet()) {
            it !in COMMON && (it.length >= 3 || it.length == 2 && it.any { c -> c.code > 0x2E80 })
        }
    }
}
