package com.blutheist.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.blutheist.music.ui.theme.LocalColors
import com.blutheist.music.util.LibraryOrder

/**
 * Drag-to-reorder for rows of a LazyColumn whose item keys are [keys]. The drag starts on the handle at the row's
 * right end. The gesture lives on the list, not on the row, so it survives the row being moved or scrolled.
 */
class DragReorder(private val list: LazyListState, private val keys: List<String>, private val onMove: (Int, Int) -> Unit) {
    /** (dragged, target): may the dragged row be dropped into the target? Set with [onDropInto]. */
    var canDropInto: (String, String) -> Boolean = { _, _ -> false }
    var onDropInto: (String, String) -> Unit = { _, _ -> }
    /** the row the dragged one would be dropped into, if released now */
    var into by mutableStateOf<String?>(null)
        private set

    var order by mutableStateOf(keys)
        private set
    var dragged by mutableStateOf<String?>(null)
        private set
    private var pointerY by mutableFloatStateOf(0f)
    private var grab = 0f

    private fun item(key: Any?) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** Swaps the dragged row into whichever row its middle is over. */
    private fun settle() {
        val key = dragged ?: return
        val own = item(key) ?: return
        val middle = pointerY - grab + own.size / 2
        val over = list.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key != key && it.key in order && middle >= it.offset && middle < it.offset + it.size
        }
        into = null
        if (over == null) return
        if (canDropInto(key, over.key as String)) {
            // the middle of a target takes the row in; only near its far edge do the two change places
            val down = order.indexOf(over.key) > order.indexOf(key)
            val at = (middle - over.offset) / over.size
            if (if (down) at in 0.15f..0.8f else at in 0.2f..0.85f) {
                into = over.key as String
                return
            }
            if (if (down) at < 0.15f else at > 0.85f) return
        }
        // the list would otherwise follow the first visible row to its new place
        val first = list.firstVisibleItemIndex
        val firstOffset = list.firstVisibleItemScrollOffset
        order = LibraryOrder.moveKey(order, order.indexOf(key), order.indexOf(over.key))
        list.requestScrollToItem(first, firstOffset)
    }

    fun handles(handleWidth: Float) = Modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val top = list.layoutInfo.viewportStartOffset // offsets count from after the top padding
            val start = down.position.y + top
            if (down.position.x < size.width - handleWidth) return@awaitEachGesture
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull {
                it.key in order && start >= it.offset && start < it.offset + it.size
            } ?: return@awaitEachGesture
            val key = row.key as String
            down.consume()
            grab = start - row.offset
            pointerY = start
            dragged = key
            var released = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    val up = !change.pressed
                    change.consume()
                    if (up) {
                        released = true
                        break
                    }
                    pointerY = change.position.y + list.layoutInfo.viewportStartOffset
                    settle()
                }
            } finally {
                val from = keys.indexOf(key)
                val to = order.indexOf(key)
                val target = into
                dragged = null
                into = null
                if (released && target != null) {
                    order = keys
                    onDropInto(key, target)
                } else if (released && from >= 0 && to >= 0 && from != to) {
                    onMove(from, to)
                } else {
                    order = keys
                }
            }
        }
    }

    /** Scrolls the list while the dragged row is held near its top or bottom. */
    suspend fun autoScroll(edge: Float, step: Float) {
        while (dragged != null) {
            withFrameNanos { }
            val info = list.layoutInfo
            val by = when {
                pointerY < info.viewportStartOffset + edge -> -step
                pointerY > info.viewportEndOffset - edge -> step
                else -> 0f
            }
            if (by != 0f && list.scrollBy(by) != 0f) settle()
        }
    }

    /** Lifts the dragged row and keeps it under the finger. */
    fun row(key: String): Modifier = if (key != dragged) Modifier else Modifier.zIndex(1f).graphicsLayer {
        translationY = item(key)?.let { pointerY - grab - it.offset } ?: 0f
        shadowElevation = 8.dp.toPx()
    }
}

@Composable
fun rememberDragReorder(list: LazyListState, keys: List<String>, onMove: (Int, Int) -> Unit): DragReorder {
    val state = remember(list, keys) { DragReorder(list, keys, onMove) }
    LaunchedEffect(state, state.dragged) { state.autoScroll(edge = 220f, step = 14f) }
    return state
}

@Composable
fun DragHandle(modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Canvas(modifier.size(40.dp)) {
        for (line in -1..1) {
            val y = center.y + line * 5.dp.toPx()
            drawLine(c.inkDim, Offset(center.x - 8.dp.toPx(), y), Offset(center.x + 8.dp.toPx(), y), strokeWidth = 2.dp.toPx())
        }
    }
}
