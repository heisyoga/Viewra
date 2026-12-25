package com.yvgroup.viewra.core.provider

import com.yvgroup.viewra.core.model.Capability
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.Comment
import com.yvgroup.viewra.core.model.ContentDetails
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.FeedQuery
import com.yvgroup.viewra.core.model.Page
import com.yvgroup.viewra.core.model.RemotePlaylist
import com.yvgroup.viewra.core.model.Sort

/**
 * Contract for an authorised remote source. Page tokens are opaque to callers, and features the source
 * does not allow are simply absent from [capabilities]; the UI hides or explains them.
 */
interface ContentProvider {
    /** Shown next to content so its origin is always clear. */
    val label: String
    val capabilities: Set<Capability>

    suspend fun feed(query: FeedQuery, token: String? = null): Page<ContentItem>
    suspend fun details(externalId: String): ContentDetails
    suspend fun channel(id: String): Channel
    suspend fun channelVideos(id: String, sort: Sort, token: String? = null): Page<ContentItem>
    suspend fun channelShorts(id: String): List<ContentItem>
    /** The newest upload with its exact date; lists only know "2 days ago". */
    suspend fun latest(id: String): ContentItem?
    suspend fun channelPlaylists(id: String, token: String? = null): Page<RemotePlaylist>
    suspend fun playlistVideos(id: String, token: String? = null): Page<ContentItem>
    suspend fun searchChannels(text: String, token: String? = null): Page<Channel>
    suspend fun comments(externalId: String, token: String? = null): Page<Comment>
    suspend fun replies(externalId: String, commentId: String): List<Comment>
}
