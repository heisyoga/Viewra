package com.yvgroup.viewra.ui.channels

import android.app.Application
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.Channel
import com.yvgroup.viewra.core.model.Page
import com.yvgroup.viewra.databinding.FragmentChannelsBinding
import com.yvgroup.viewra.ui.common.ChannelAdapter
import com.yvgroup.viewra.ui.common.Pager
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.Sheets
import com.yvgroup.viewra.ui.common.StatusAdapter
import com.yvgroup.viewra.ui.common.onNearEnd
import com.yvgroup.viewra.ui.common.stack
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ChannelsViewModel(app: Application) : AndroidViewModel(app) {
    enum class Order(val label: Int) { SUGGESTED(R.string.you_may_like), FOLLOWING(R.string.following), NAME(R.string.name) }

    private val c = app.container
    val order = MutableStateFlow(Order.SUGGESTED)
    var text = ""
        private set
    private var typing: Job? = null
    val pager = Pager<String, Channel>(viewModelScope, { it.key }) { q, token ->
        if (q.isBlank()) Page(c.content.suggestedChannels(), null) else c.content.source.searchChannels(q, token)
    }

    private var signature: Int? = null

    /** Suggestions follow what was watched and searched since the last visit. */
    fun freshen() {
        if (text.isNotEmpty()) return
        viewModelScope.launch {
            val now = c.content.tasteSignature()
            if (now != signature) { signature = now; pager.load(text) }
        }
    }

    fun type(value: String) {
        if (value.trim() == text) return
        text = value.trim()
        typing?.cancel()
        typing = viewModelScope.launch { delay(300); pager.load(text) }
    }
}

class ChannelsFragment : ScreenFragment(R.layout.fragment_channels) {
    private val vm by viewModels<ChannelsViewModel>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentChannelsBinding.bind(view)
        insets(b.header, b.list)
        val adapter = ChannelAdapter({ go(R.id.channel, ChannelFragment.args(it.provider, it.id, it.name)) }) { ch, on ->
            viewLifecycleOwner.lifecycleScope.launch { if (on) library.follow(ch) else library.unfollow(ch.key) }
        }
        val status = StatusAdapter()
        b.list.stack(adapter, status)
        b.list.onNearEnd { vm.pager.more() }
        vm.freshen()
        b.search.doAfterTextChanged { vm.type(it.toString()) }
        b.search.setOnEditorActionListener { _, id, _ ->
            (id == EditorInfo.IME_ACTION_SEARCH).also { if (it) { b.search.clearFocus(); ViewCompat.getWindowInsetsController(b.search)?.hide(WindowInsetsCompat.Type.ime()) } }
        }
        b.sort.setOnClickListener {
            Sheets.choose(requireContext(), R.string.sort, ChannelsViewModel.Order.entries, vm.order.value, { getString(it.label) }) { vm.order.value = it }
        }
        val empty = StatusAdapter.Status(icon = R.drawable.ic_channels, title = R.string.no_channels, message = R.string.no_channels_detail)
        combine(vm.pager.state, library.follows, vm.order, ::Triple).collectHere { (s, follows, order) ->
            b.sort.setText(order.label)
            val mine = follows.map { Channel(it.provider, it.channelId, it.name, it.avatar, followers = it.followers) }
            val list = when {
                order == ChannelsViewModel.Order.FOLLOWING -> mine.filter { vm.text.isEmpty() || it.name.contains(vm.text, true) }
                order == ChannelsViewModel.Order.NAME -> s.items.sortedBy { it.name.lowercase() }
                else -> s.items
            }
            adapter.followed = follows.mapTo(HashSet()) { it.channelKey }
            adapter.submitList(list)
            if (order == ChannelsViewModel.Order.FOLLOWING) status.status = empty.takeIf { list.isEmpty() } else status.show(s, empty, vm.pager::retry)
        }
    }
}
