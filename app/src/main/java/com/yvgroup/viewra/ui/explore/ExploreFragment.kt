package com.yvgroup.viewra.ui.explore

import android.app.Application
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.DateWindow
import com.yvgroup.viewra.core.model.FeedQuery
import com.yvgroup.viewra.core.model.Length
import com.yvgroup.viewra.core.model.Page
import com.yvgroup.viewra.core.model.Sort
import com.yvgroup.viewra.core.model.Topic
import com.yvgroup.viewra.core.provider.channelKey
import com.yvgroup.viewra.databinding.FragmentExploreBinding
import com.yvgroup.viewra.databinding.ItemTopicBinding
import com.yvgroup.viewra.ui.common.ContentAdapter
import com.yvgroup.viewra.ui.common.Option
import com.yvgroup.viewra.ui.common.Pager
import com.yvgroup.viewra.ui.common.Row
import com.yvgroup.viewra.ui.common.RowAdapter
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.Sheets
import com.yvgroup.viewra.ui.common.StatusAdapter
import com.yvgroup.viewra.ui.common.onNearEnd
import com.yvgroup.viewra.ui.common.stack
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ExploreViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    val query = MutableStateFlow(FeedQuery(sort = Sort.VIEWS, date = DateWindow.MONTH))
    /** True while results come from the device because the network is gone. */
    val offline = MutableStateFlow(false)
    val suggestions = MutableStateFlow<List<String>>(emptyList())
    private var typing: Job? = null

    val pager = Pager<FeedQuery, ContentItem>(viewModelScope, { it.key }) { q, token ->
        try {
            c.content.feed(q, token).also { offline.value = false }
        } catch (e: AppError.Offline) {
            if (q.text.isBlank() || token != null) throw e
            val local = c.library.searchLocal(q.text)
            if (local.isEmpty()) throw e
            offline.value = true
            Page(local, null)
        }
    }

    init {
        viewModelScope.launch {
            query.collect { pager.load(it) }
        }
    }

    /** Waits 300 ms of quiet before searching; the previous search is cancelled by the pager. */
    fun type(text: String) {
        typing?.cancel()
        typing = viewModelScope.launch {
            delay(300)
            suggestions.value = c.library.searches(text)
            search(text)
        }
    }

    fun submit(text: String) {
        typing?.cancel()
        search(text)
        viewModelScope.launch { c.library.recordSearch(text) }
    }

    private fun search(text: String) {
        val t = text.trim()
        val old = query.value
        if (t == old.text) return
        query.value = when {
            old.text.isEmpty() -> old.copy(text = t, sort = Sort.RELEVANCE, date = DateWindow.ANY)
            t.isEmpty() -> old.copy(text = "", sort = Sort.VIEWS, date = DateWindow.MONTH)
            else -> old.copy(text = t)
        }
    }

    fun loadSuggestions(text: String) { viewModelScope.launch { suggestions.value = c.library.searches(text) } }
    fun forget(text: String, prefix: String) { viewModelScope.launch { c.library.deleteSearch(text); suggestions.value = c.library.searches(prefix) } }
}

class ExploreFragment : ScreenFragment(R.layout.fragment_explore) {
    private val vm by viewModels<ExploreViewModel>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentExploreBinding.bind(view)
        insets(b.header)
        seatSearchBar(b.searchBar)
        val results = ContentAdapter(false, { vm.submitIfSearching(); main.play(it) }, { main.actions.menu(it) })
        val status = StatusAdapter()
        b.list.stack(results, status)
        b.list.onNearEnd { vm.pager.more() }

        val topics = TOPICS.map { (topic, label, icon) ->
            val t = ItemTopicBinding.inflate(layoutInflater, b.topics, false)
            t.label.setText(label)
            t.label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            t.root.setOnClickListener { vm.query.value = vm.query.value.copy(topic = topic); b.list.scrollToPosition(0) }
            b.topics.addView(t.root, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, t.root.layoutParams.height))
            topic to t
        }
        b.date.setOnClickListener {
            Sheets.choose(requireContext(), R.string.date, DateWindow.entries, vm.query.value.date, { getString(it.label()) }) { vm.query.value = vm.query.value.copy(date = it) }
        }
        b.sort.setOnClickListener {
            val options = Sort.entries.filter { it != Sort.TRENDING && (it != Sort.RELEVANCE || vm.query.value.text.isNotEmpty()) }
            Sheets.choose(requireContext(), R.string.sort, options, vm.query.value.sort, { getString(it.label()) }) { vm.query.value = vm.query.value.copy(sort = it) }
        }
        b.filter.setOnClickListener { showFilter() }

        val history = RowAdapter({ vm.forget(it.id, b.search.text.toString()); true }) { b.search.setText(it.id); b.search.setSelection(it.id.length); submit(b) }
        b.suggestions.layoutManager = LinearLayoutManager(requireContext()).apply { stackFromEnd = true }
        b.suggestions.adapter = history
        vm.suggestions.collectHere { list ->
            // The newest search ends up next to the field, where the thumb already is.
            history.submitList(list.reversed().map { Row.Item(it, it, icon = R.drawable.ic_history, chevron = false) }) { b.suggestions.scrollToPosition(history.itemCount - 1) }
            showSuggestions(b)
        }
        if (b.search.text.isEmpty()) b.search.setText(vm.query.value.text)
        b.search.doAfterTextChanged { if (b.search.hasFocus()) vm.type(it.toString()) }
        b.search.setOnFocusChangeListener { _, focused -> if (focused) vm.loadSuggestions(b.search.text.toString()); showSuggestions(b) }
        b.search.setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_SEARCH).also { if (it) submit(b) } }

        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { b.search.setText(""); vm.submit(""); b.search.clearFocus() }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, back)

        vm.query.collectHere { q ->
            back.isEnabled = q.text.isNotEmpty()
            b.date.setText(q.date.label())
            b.sort.setText(q.sort.label())
            b.filter.isSelected = q.length != Length.ANY || q.liveOnly
            b.filter.setColorFilter(requireContext().getColor(if (b.filter.isSelected) R.color.accent_text else R.color.label))
            topics.forEach { (topic, t) ->
                val on = topic == q.topic
                t.indicator.isInvisible = !on
                t.root.isSelected = on
                val color = requireContext().getColor(if (on) R.color.label else R.color.label_tertiary)
                t.label.setTextColor(color)
                androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(t.label, android.content.res.ColorStateList.valueOf(color))
            }
        }
        val empty = StatusAdapter.Status(icon = R.drawable.ic_search, title = R.string.no_results, message = R.string.no_results_detail)
        combine(vm.pager.state, library.blockedKeys, vm.offline, ::Triple).collectHere { (s, blocked, offline) ->
            results.submitList(s.items.filter { it.channelKey !in blocked })
            status.show(s, empty, vm.pager::retry)
            if (offline) status.status = StatusAdapter.Status(icon = R.drawable.ic_offline, title = R.string.offline_results, action = R.string.retry, onAction = vm.pager::refresh)
        }
        focusSearch.collectHere {
            if (!it) return@collectHere
            focusSearch.value = false
            b.search.requestFocus()
            b.search.post { ViewCompat.getWindowInsetsController(b.search)?.show(WindowInsetsCompat.Type.ime()) }
        }
    }

    /** Above the keyboard while typing, above the tabs otherwise, and it travels with the keyboard in between. */
    private fun seatSearchBar(bar: View) {
        val gap = (12 * resources.displayMetrics.density).toInt()
        var keyboard = 0
        fun seat() = bar.updatePadding(bottom = gap + if (keyboard > 0) keyboard else main.bottomInset.value)
        ViewCompat.setOnApplyWindowInsetsListener(bar) { _, i ->
            keyboard = i.getInsets(WindowInsetsCompat.Type.ime()).bottom
            seat()
            i
        }
        main.bottomInset.collectHere { seat() }
        ViewCompat.setWindowInsetsAnimationCallback(bar, object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_STOP) {
            private var before = 0
            private var offset = 0f
            override fun onPrepare(animation: WindowInsetsAnimationCompat) { before = bar.paddingBottom }
            override fun onStart(animation: WindowInsetsAnimationCompat, bounds: WindowInsetsAnimationCompat.BoundsCompat): WindowInsetsAnimationCompat.BoundsCompat {
                offset = (bar.paddingBottom - before).toFloat()
                bar.translationY = offset
                return bounds
            }
            override fun onProgress(insets: WindowInsetsCompat, running: MutableList<WindowInsetsAnimationCompat>): WindowInsetsCompat {
                running.firstOrNull { it.typeMask and WindowInsetsCompat.Type.ime() != 0 }?.let { bar.translationY = offset * (1 - it.interpolatedFraction) }
                return insets
            }
            override fun onEnd(animation: WindowInsetsAnimationCompat) { bar.translationY = 0f }
        })
    }

    private fun ExploreViewModel.submitIfSearching() { if (query.value.text.isNotEmpty()) submit(query.value.text) }

    private fun submit(b: FragmentExploreBinding) {
        vm.submit(b.search.text.toString())
        b.search.clearFocus()
        ViewCompat.getWindowInsetsController(b.search)?.hide(WindowInsetsCompat.Type.ime())
    }

    private fun showSuggestions(b: FragmentExploreBinding) {
        // History helps before typing; after that live results matter more.
        b.suggestions.isVisible = b.search.hasFocus() && b.search.text.isEmpty() && vm.suggestions.value.isNotEmpty()
    }

    private fun showFilter() {
        Sheets.show(requireContext(), getString(R.string.filter)) {
            val q = vm.query.value
            Length.entries.map { l ->
                Option(getString(l.label()), R.drawable.ic_clock, selected = q.length == l, keepOpen = true) { vm.query.value = vm.query.value.copy(length = l) }
            } + Option(getString(R.string.live_only), R.drawable.ic_live, selected = q.liveOnly, keepOpen = true) { vm.query.value = vm.query.value.copy(liveOnly = !q.liveOnly) }
        }
    }

    companion object {
        /** Set by the search button on other screens; consumed once this screen is visible. */
        val focusSearch = MutableStateFlow(false)

        private val TOPICS = listOf(
            Triple(Topic.ALL, R.string.topic_trend, R.drawable.ic_flame),
            Triple(Topic.MUSIC, R.string.topic_music, R.drawable.ic_music),
            Triple(Topic.GAMING, R.string.topic_gaming, R.drawable.ic_gaming),
            Triple(Topic.LEARNING, R.string.topic_learning, R.drawable.ic_learning),
            Triple(Topic.SCIENCE, R.string.topic_science, R.drawable.ic_science),
            Triple(Topic.FILM, R.string.topic_film, R.drawable.ic_film),
        )

        private fun DateWindow.label() = when (this) {
            DateWindow.ANY -> R.string.any_time
            DateWindow.TODAY -> R.string.today
            DateWindow.WEEK -> R.string.this_week
            DateWindow.MONTH -> R.string.this_month
            DateWindow.YEAR -> R.string.this_year
        }

        private fun Sort.label() = when (this) {
            Sort.TRENDING -> R.string.topic_trend
            Sort.VIEWS -> R.string.most_views
            Sort.NEWEST -> R.string.newest
            Sort.LIKES -> R.string.most_liked
            Sort.RELEVANCE -> R.string.relevance
        }

        private fun Length.label() = when (this) {
            Length.ANY -> R.string.any_length
            Length.SHORT -> R.string.length_short
            Length.MEDIUM -> R.string.length_medium
            Length.LONG -> R.string.length_long
        }
    }
}
