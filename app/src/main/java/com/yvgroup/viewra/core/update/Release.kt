package com.yvgroup.viewra.core.update

import org.json.JSONArray
import org.json.JSONException

/** One published version with everything needed to fetch and check it. */
data class Release(val version: String, val notes: String, val apkUrl: String, val apkSize: Long, val sha256: String)

/** Reads GitHub's list of releases. Old releases may be deleted at any time; only the newest one matters. */
object Releases {
    private const val HOME = "https://github.com/heisyoga/Viewra/releases/download/"
    private const val MAX_APK = 100L * 1024 * 1024
    private val hash = Regex("[0-9a-f]{64}")

    /** The newest release above [current], or null. Drafts, foreign links and files without a checksum are ignored. */
    fun newer(json: String, current: String): Release? {
        val list = try { JSONArray(json) } catch (_: JSONException) { return null }
        return (0 until list.length()).mapNotNull { n ->
            val r = list.optJSONObject(n) ?: return@mapNotNull null
            if (r.optBoolean("draft")) return@mapNotNull null
            val version = r.optString("tag_name").removePrefix("v")
            if (parse(version) == null) return@mapNotNull null
            val assets = r.optJSONArray("assets") ?: return@mapNotNull null
            (0 until assets.length()).mapNotNull(assets::optJSONObject).firstNotNullOfOrNull { a ->
                val url = a.optString("browser_download_url")
                val size = a.optLong("size")
                val sha = a.optString("digest").removePrefix("sha256:")
                if (a.optString("name") == "Viewra-v$version.apk" && url.startsWith(HOME) && size in 1..MAX_APK && hash.matches(sha))
                    Release(version, plain(r.optString("body")), url, size, sha) else null
            }
        }.filter { compare(it.version, current) > 0 }.maxWithOrNull { a, b -> compare(a.version, b.version) }
    }

    private fun parse(v: String): Pair<List<Int>, List<String>>? {
        val core = v.substringBefore('+').substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
        if (core.size != 3) return null
        return core to v.substringBefore('+').substringAfter('-', "").split('.').filter { it.isNotEmpty() }
    }

    /** Semantic versioning order: 0.3.0-alpha < 0.3.0-alpha.2 < 0.3.0-beta < 0.3.0. */
    fun compare(a: String, b: String): Int {
        val (x, xp) = parse(a) ?: return -1
        val (y, yp) = parse(b) ?: return 1
        for (i in 0..2) if (x[i] != y[i]) return x[i].compareTo(y[i])
        if (xp.isEmpty() || yp.isEmpty()) return yp.size.coerceAtMost(1) - xp.size.coerceAtMost(1)
        for (i in 0 until minOf(xp.size, yp.size)) {
            val n = xp[i].toIntOrNull(); val m = yp[i].toIntOrNull()
            val c = when { n != null && m != null -> n.compareTo(m); n != null -> -1; m != null -> 1; else -> xp[i].compareTo(yp[i]) }
            if (c != 0) return c
        }
        return xp.size.compareTo(yp.size)
    }

    /** Release notes are Markdown; the dialog shows plain text. */
    private fun plain(md: String) = md.replace("\r", "").replace(Regex("```[\\s\\S]*?```"), "").replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        .replace(Regex("(?m)^#+ *"), "").replace(Regex("(?m)^[*-] +"), "\u2022 ").replace("**", "").replace("`", "")
        .replace(Regex("\n{3,}"), "\n\n").trim().take(2_000)
}
