package com.yvgroup.viewra.core.playback

import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.model.StreamFile

/** Pure rules for "how good may this stream be". Provider and decoder limits still apply on top. */
object QualityPolicy {
    val HEIGHTS = listOf(144, 240, 360, 480, 720, 1080, 1440, 2160)

    /** User's explicit choice beats the profile; the mobile-data cap can only lower the result. */
    fun maxHeight(s: UserSettings, metered: Boolean, shorts: Boolean): Int {
        val base = when {
            shorts -> s.shortsHeight
            s.maxHeight > 0 -> s.maxHeight
            else -> s.profile.maxHeight
        }
        return if (metered && s.mobileHeight > 0) minOf(base, s.mobileHeight) else base
    }

    /**
     * Pixel box for a nominal height. Wide enough for 21:9 and tall enough for 9:16 video, while still excluding
     * the next step up in either orientation. Not wider: 1440p (2560 px) would then pass a 1080p cap.
     */
    fun box(height: Int): Pair<Int, Int> = height * 7 / 3 to height * 16 / 9 + 1

    /** Best progressive file within the limits; if none fits, the smallest one (never fail for being too good). */
    fun pick(files: List<StreamFile>, maxHeight: Int, maxFps: Int): StreamFile? {
        val fits = files.filter { it.height <= maxHeight && (it.fps <= maxFps || maxFps <= 0) }
        return fits.maxWithOrNull(compareBy({ it.height }, { it.fps })) ?: files.minByOrNull { it.height }
    }

    /** "720p" means the short side, except for ultra-wide video where it is the height. */
    fun nominal(width: Int, height: Int) = if (height > width) width else height
}
