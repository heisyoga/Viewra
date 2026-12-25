package com.yvgroup.viewra.ui.player

/** When the suggestions over the end of a video appear. */
object EndScreen {
    /** The last 15 seconds, less for short videos, and none at all where they would cover most of it. */
    fun due(leftMs: Long, durationMs: Long, ended: Boolean) =
        ended || durationMs >= 40_000 && leftMs in 1..minOf(15_000L, durationMs / 6)
}
