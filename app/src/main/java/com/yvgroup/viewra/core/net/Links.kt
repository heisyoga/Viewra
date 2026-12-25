package com.yvgroup.viewra.core.net

import java.net.URI
import java.net.URISyntaxException

/** Destinations that text or intents from other apps are allowed to reach. Everything else is refused. */
sealed interface Link {
    data class Video(val host: String, val id: String) : Link
    data class YouTube(val id: String) : Link
    data object Search : Link
    data object Library : Link
}

object Links {
    private val youTubeId = Regex("[A-Za-z0-9_-]{11}")
    private val peerTubeId = Regex("[A-Za-z0-9-]{20,40}")
    private val hostName = Regex("(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,24}")
    private val youTubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")

    /** A public DNS name; refuses IPs, ports, paths, userinfo and local names. */
    fun cleanHost(input: String): String? {
        val host = input.trim().lowercase().removePrefix("https://").removeSuffix("/")
        if (!hostName.matches(host)) return null
        val tld = host.substringAfterLast('.')
        return host.takeIf { tld !in setOf("local", "localhost", "internal", "lan", "home", "test") }
    }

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
        val id = when {
            path.size == 2 && path[0] == "w" -> path[1]
            path.size == 3 && path[0] == "videos" && path[1] == "watch" -> path[2]
            else -> return null
        }
        return if (cleanHost(host) != null && peerTubeId.matches(id)) Link.Video(host, id) else null
    }

    private fun String?.youTube() = this?.takeIf(youTubeId::matches)?.let(Link::YouTube)
}
