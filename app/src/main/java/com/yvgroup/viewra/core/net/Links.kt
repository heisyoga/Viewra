package com.yvgroup.viewra.core.net

import java.net.URI
import java.net.URISyntaxException

/** Destinations that text or intents from other apps are allowed to reach. Everything else is refused. */
sealed interface Link {
    data class YouTube(val id: String) : Link
    data object Search : Link
    data object Library : Link
}

object Links {
    private val youTubeId = Regex("[A-Za-z0-9_-]{11}")
    private val youTubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")

    /** [text] may be a bare URL or shared text that contains one. */
    fun parse(text: String?): Link? {
        val raw = text?.trim()?.take(2_000)?.split(Regex("\\s+"))
            ?.firstOrNull { it.startsWith("https://", true) || it.startsWith("viewra://", true) } ?: return null
        val uri = try { URI(raw) } catch (_: URISyntaxException) { return null }
        if (uri.userInfo != null || uri.port != -1) return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.path.orEmpty().trim('/').split('/')
        if (uri.scheme.equals("viewra", true)) return when (host) {
            "search" -> Link.Search
            "library" -> Link.Library
            else -> null
        }
        if (host == "youtu.be") return path.firstOrNull().youTube()
        if (host in youTubeHosts) return when (path.firstOrNull()) {
            "watch" -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.drop(2).youTube()
            "shorts", "live", "embed" -> path.getOrNull(1).youTube()
            else -> null
        }
        return null
    }

    private fun String?.youTube() = this?.takeIf(youTubeId::matches)?.let(Link::YouTube)
}
