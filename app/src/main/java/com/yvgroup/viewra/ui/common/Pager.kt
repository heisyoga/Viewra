package com.yvgroup.viewra.ui.common

import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.Page
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ListState<T>(
    val items: List<T> = emptyList(),
    val loading: Boolean = false,
    val error: AppError? = null,
    val end: Boolean = false,
)

/**
 * Pagination with the two guarantees the lists rely on: a new [load] cancels the old one, so stale results
 * never overwrite newer ones (US-03), and items are unique by [key] (US-02).
 */
class Pager<Q, T>(
    private val scope: CoroutineScope,
    private val key: (T) -> String,
    private val fetch: suspend (Q, String?) -> Page<T>,
) {
    private val _state = MutableStateFlow(ListState<T>())
    val state: StateFlow<ListState<T>> = _state.asStateFlow()
    private var query: Q? = null
    private var next: String? = null
    private var job: Job? = null

    fun load(q: Q, keep: Boolean = false) {
        job?.cancel()
        query = q
        next = null
        _state.update { ListState(items = if (keep) it.items else emptyList(), loading = true) }
        job = scope.launch { page(q, null, replace = true) }
    }

    fun refresh() { query?.let { load(it, keep = true) } }

    fun more() {
        val s = _state.value
        val q = query ?: return
        if (s.loading || s.end || s.error != null) return
        next(q)
    }

    fun retry() {
        val q = query ?: return
        if (_state.value.items.isEmpty()) load(q) else next(q)
    }

    private fun next(q: Q) {
        _state.update { it.copy(loading = true, error = null) }
        job = scope.launch { page(q, next, replace = next == null) }
    }

    private suspend fun page(q: Q, token: String?, replace: Boolean) {
        try {
            var p = fetch(q, token)
            // A page can be filtered down to nothing; look a little further before giving up.
            var tries = 0
            while (p.items.isEmpty() && p.next != null && tries++ < 3) p = fetch(q, p.next)
            next = p.next
            _state.update { s ->
                ListState(((if (replace) emptyList() else s.items) + p.items).distinctBy(key), end = p.next == null)
            }
        } catch (e: AppError) {
            _state.update { it.copy(loading = false, error = e) }
        }
    }
}
