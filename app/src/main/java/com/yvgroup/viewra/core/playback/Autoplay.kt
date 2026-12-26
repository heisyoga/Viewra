package com.yvgroup.viewra.core.playback

import com.yvgroup.viewra.core.model.ContentItem

/** What follows a finished video by itself. */
object Autoplay {
    /** Time to read what comes next and stop it. */
    const val SECONDS = 5

    fun pick(suggestions: List<ContentItem>, current: String?, played: Set<String>): ContentItem? {
        val playable = suggestions.filter { !it.live && it.key != current }
        return playable.firstOrNull { it.key !in played } ?: playable.firstOrNull()
    }
}
