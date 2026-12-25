package com.yvgroup.viewra.ui.home

import android.app.Application
import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.data.Follow
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.FeedQuery
import com.yvgroup.viewra.core.model.Sort
import com.yvgroup.viewra.core.model.Topic
import com.yvgroup.viewra.core.provider.channelKey
import com.yvgroup.viewra.databinding.FragmentHomeBinding
import com.yvgroup.viewra.ui.channels.ChannelFragment
import com.yvgroup.viewra.ui.common.ChipAdapter
import com.yvgroup.viewra.ui.common.ContentAdapter
import com.yvgroup.viewra.ui.common.Pager
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.StatusAdapter
import com.yvgroup.viewra.ui.common.Story
import com.yvgroup.viewra.ui.common.StoryAdapter
import com.yvgroup.viewra.ui.common.StripAdapter
import com.yvgroup.viewra.ui.common.onNearEnd
import com.yvgroup.viewra.ui.common.stack
import com.yvgroup.viewra.ui.library.CollectionFragment
import com.yvgroup.viewra.ui.library.Collection
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class HomeFilter(val label: Int, val query: FeedQuery) {
    ALL(R.string.all, FeedQuery()),
    LIVE(R.string.live, FeedQuery(liveOnly = true, sort = Sort.NEWEST)),
    MUSIC(R.string.topic_music, FeedQuery(topic = Topic.MUSIC)),
    GAMING(R.string.topic_gaming, FeedQuery(topic = Topic.GAMING)),
    LEARNING(R.string.topic_learning, FeedQuery(topic = Topic.LEARNING)),
    SCIENCE(R.string.topic_science, FeedQuery(topic = Topic.SCIENCE)),
    FILM(R.string.topic_film, FeedQuery(topic = Topic.FILM)),
    HOW_TO(R.string.topic_how_to, FeedQuery(topic = Topic.HOW_TO)),
}

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    var filter = HomeFilter.ALL
        private set
    val pager = Pager<FeedQuery, ContentItem>(viewModelScope, { it.key }, c.content::feed)

    init {
        // Loads once settings are read, and again whenever the source changes.
        viewModelScope.launch {
            c.settings.sourceChanges.collect { pager.load(filter.query) }
        }
    }

    fun select(f: HomeFilter) { filter = f; pager.load(f.query) }
}

class HomeFragment : ScreenFragment(R.layout.fragment_home) {
    private val vm by viewModels<HomeViewModel>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentHomeBinding.bind(view)
        insets(b.header, b.list)
        val stories = StoryAdapter()
        val chips = ChipAdapter(HomeFilter.entries, { it.label }) { vm.select(it); b.list.scrollToPosition(0) }.apply { selected = vm.filter }
        val feed = ContentAdapter(true, { main.play(it) }, { main.actions.menu(it) }, main::openChannel)
        val status = StatusAdapter()
        b.list.stack(StripAdapter(stories), StripAdapter(chips), feed, status)
        b.list.onNearEnd { vm.pager.more() }
        b.refresh.setColorSchemeResources(R.color.accent)
        b.refresh.setProgressBackgroundColorSchemeResource(R.color.background_elevated)
        b.refresh.setOnRefreshListener { vm.pager.refresh() }
        b.search.setOnClickListener { main.openSearch() }
        b.settings.setOnClickListener { go(R.id.settings) }
        b.bell.setOnClickListener { go(R.id.collection, CollectionFragment.args(Collection.UPDATES)) }

        val empty = StatusAdapter.Status(icon = R.drawable.ic_film, title = R.string.nothing_here, message = R.string.nothing_here_detail)
        combine(vm.pager.state, library.blockedKeys, ::Pair).collectHere { (s, blocked) ->
            val items = s.items.filter { it.channelKey !in blocked }
            feed.submitList(items)
            val pulling = b.refresh.isRefreshing
            status.show(if (pulling) s.copy(loading = false) else s, empty, vm.pager::retry)
            if (!s.loading) b.refresh.isRefreshing = false
        }
        combine(library.follows, vm.pager.state.map { it.items }.distinctUntilChanged(), ::Pair).collectHere { (follows, items) ->
            val newest = items.groupBy { it.channelKey }.mapValues { (_, v) -> v.maxOf { it.publishedAt } }
            val fresh = { f: Follow -> (newest[f.channelKey] ?: 0) > f.lastSeenAt }
            b.bellDot.isVisible = follows.any(fresh)
            stories.submitList(buildList {
                add(Story("shorts", getString(R.string.shorts), null, R.drawable.ic_shorts) { go(R.id.shorts) })
                follows.sortedByDescending { newest[it.channelKey] ?: 0 }.forEach { f ->
                    add(Story(f.channelKey, f.name, f.avatar, fresh = fresh(f)) { go(R.id.channel, ChannelFragment.args(f.provider, f.channelId, f.name)) })
                }
                // Until the user follows someone, the strip introduces the channels behind the feed.
                val known = follows.mapTo(HashSet()) { it.channelKey }
                items.distinctBy { it.creatorId }.filter { it.creatorId.isNotEmpty() && it.channelKey !in known }.take(12).forEach { i ->
                    add(Story(i.channelKey, i.creatorName, i.creatorAvatar) { go(R.id.channel, ChannelFragment.args(i.provider, i.creatorId, i.creatorName)) })
                }
            })
        }
        FeedPreview(viewLifecycleOwner, b.list, feed, app)
    }
}
