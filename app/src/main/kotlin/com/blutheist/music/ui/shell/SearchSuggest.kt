package com.blutheist.music.ui.shell

import com.blutheist.music.backend.JsSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class SuggestState<T>(
    val items: List<T> = emptyList(),
    val open: Boolean = false,
    /** 0 = the typed-query row, 1..n = suggestions, -1 = none */
    val active: Int = -1,
)

/**
 * The type-ahead of components/TopBar.tsx: 160 ms debounce, newest keystroke wins, the search page's rows appended
 * after the suggestions have shown, 30 finished dropdowns kept. Call everything on one thread (Main).
 *
 * [fetch] and [rows] return null on failure. [isLink] = a pasted YouTube link (no suggestions).
 */
class SearchSuggest<T, R>(
    private val scope: CoroutineScope,
    private val fetch: suspend (String) -> List<T>?,
    private val rows: suspend (String) -> R?,
    private val merge: (List<T>, R) -> List<T>,
    private val isLink: (String) -> Boolean,
) {
    private val _state = MutableStateFlow(SuggestState<T>())
    val state: StateFlow<SuggestState<T>> get() = _state
    private var seq = 0
    private var timer: Job? = null
    private val cache = LinkedHashMap<String, List<T>>()

    /** The effect on [query, fieldFocused]. */
    fun update(query: String, focused: Boolean) {
        timer?.cancel()
        timer = null
        val q = JsSpace.trim(query)
        if (!focused || q.length < 2 || isLink(q)) {
            seq++ // a request still in flight must not reopen the dropdown
            _state.value = SuggestState()
            return
        }
        val mine = ++seq
        cache[q]?.let {
            show(mine, it)
            _state.value = _state.value.copy(active = -1)
            return
        }
        timer = scope.launch {
            delay(160)
            // its own job: once sent, the answer is still cached even if typing goes on
            scope.launch { load(mine, q) }
        }
    }

    private suspend fun load(mine: Int, q: String) {
        val first = scope.async { orNull { fetch(q) } }
        val page = scope.async { orNull { rows(q) } }
        val items = first.await()
        show(mine, items ?: emptyList())
        _state.value = _state.value.copy(active = -1)
        val more = page.await() ?: return
        val full = merge(items ?: emptyList(), more)
        if (items != null) {
            cache[q] = full
            if (cache.size > 30) cache.remove(cache.keys.first())
        }
        show(mine, full)
    }

    /** a throwing request must not cancel the caller's scope */
    private suspend fun <V> orNull(block: suspend () -> V?): V? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun show(mine: Int, items: List<T>) {
        if (mine != seq) return
        _state.value = _state.value.copy(items = items, open = items.isNotEmpty())
    }

    fun close() {
        seq++
        _state.value = _state.value.copy(open = false, active = -1)
    }

    /** the clear button, and going home */
    fun clear() {
        close()
        _state.value = SuggestState()
    }

    fun focus() {
        if (_state.value.items.isNotEmpty()) _state.value = _state.value.copy(open = true)
    }

    fun down() {
        val s = _state.value
        if (s.open && s.items.isNotEmpty()) _state.value = s.copy(active = minOf(s.active + 1, s.items.size))
    }

    fun up() {
        val s = _state.value
        if (s.open) _state.value = s.copy(active = maxOf(-1, s.active - 1))
    }

    /** the highlighted suggestion Enter runs; null = run the typed query */
    fun picked(): T? = _state.value.run { if (open && active >= 1) items.getOrNull(active - 1) else null }

    companion object {
        /** an empty focused field drops the recent-searches panel */
        fun historyOpen(focused: Boolean, open: Boolean, recents: Int, query: String): Boolean =
            focused && !open && recents > 0 && JsSpace.trim(query).isEmpty()
    }
}
