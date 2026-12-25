package com.yvgroup.viewra.ui.common

import android.content.Context
import android.icu.text.CompactDecimalFormat
import android.text.format.DateUtils
import com.yvgroup.viewra.R
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.playback.PlayError

object Format {
    private const val DOT = " · "

    fun count(context: Context, n: Long): String =
        CompactDecimalFormat.getInstance(context.resources.configuration.locales[0], CompactDecimalFormat.CompactStyle.SHORT).format(n)

    fun duration(seconds: Long): String? = if (seconds <= 0) null else DateUtils.formatElapsedTime(seconds).removePrefix("0").let {
        if (it.startsWith(":")) "0$it" else it
    }

    fun ago(at: Long): String? =
        if (at <= 0) null else DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

    fun viewsAndAge(c: Context, i: ContentItem) = listOfNotNull(
        i.views?.let { c.getString(R.string.views, count(c, it)) }, ago(i.publishedAt),
    ).joinToString(DOT)

    fun meta(c: Context, i: ContentItem) =
        listOf(i.creatorName, viewsAndAge(c, i)).filter { it.isNotEmpty() }.joinToString(DOT)

    fun channel(c: Context, ch: Channel) = listOfNotNull(
        ch.followers?.let { c.getString(R.string.followers, count(c, it)) },
        ch.videoCount?.let { c.getString(R.string.video_count, count(c, it)) },
    ).joinToString("   ").ifEmpty { ch.id.substringAfter('/') }

    /** One sentence for TalkBack instead of five separate stops per card. */
    fun spoken(c: Context, i: ContentItem) = listOfNotNull(
        c.getString(R.string.live).takeIf { i.live }, i.title, i.creatorName.ifEmpty { null },
        i.durationSec.takeIf { it > 0 }?.let { maxOf(1, it / 60).toInt().let { m -> c.resources.getQuantityString(R.plurals.minutes, m, m) } },
        viewsAndAge(c, i).ifEmpty { null },
    ).joinToString(", ")
}

fun PlayError.message() = when (this) {
    PlayError.OFFLINE -> R.string.error_offline
    PlayError.UNSUPPORTED -> R.string.error_unsupported
    PlayError.UNAVAILABLE -> R.string.error_unavailable
    PlayError.LOCAL_GONE -> R.string.error_local_gone
    PlayError.DENIED -> R.string.error_denied
    PlayError.SERVICE -> R.string.error_service
}

fun AppError.message() = when (this) {
    is AppError.Offline -> R.string.error_offline
    is AppError.Denied -> R.string.error_denied
    is AppError.NotFound -> R.string.error_unavailable
    is AppError.RateLimited -> R.string.error_rate
    is AppError.NeedsSetup -> R.string.error_setup
    is AppError.Service -> R.string.error_service
}
