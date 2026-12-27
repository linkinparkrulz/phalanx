package app.phalanx.designsystem

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * Drag to sort as Sentinel's home screen does it: a handle that starts at once, holding the row as a
 * second way in, a raised card while moving, and a tick at each place it passes. Sentinel is public
 * domain (Unlicense). Its code is built on RecyclerView, so this is the same behaviour in Compose.
 * https://github.com/tetragrammalol/sentinel-android-dojobay
 */
private const val LIFTED_SCALE = 1.02f
private val liftedShadow = 8.dp
private const val LIFT_MILLIS = 120
private const val SETTLE_MILLIS = 150
private val liftedShape = RoundedCornerShape(8.dp)

private class Reordering(
    private val scope: CoroutineScope,
    private val onTick: () -> Unit,
) {
    var ids = emptyList<String>()
    var onMove: (id: String, by: Int) -> Unit = { _, _ -> }
    val heights = mutableStateMapOf<String, Int>()

    /** The row that is out of its place, either held or gliding into the new one. */
    var id by mutableStateOf<String?>(null)
        private set
    var isHeld by mutableStateOf(false)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    private var settling: Job? = null

    val from get() = ids.indexOf(id)
    val to get() = if (from < 0) from else dropIndex(ids.map { heights[it] ?: 0 }, from, offset)

    fun lift(rowId: String) {
        // Another row can be picked up while the last one is still gliding home.
        settling?.cancel()
        if (id != null) commit()
        offset = 0f
        id = rowId
        isHeld = true
    }

    fun drag(by: Float) {
        val before = to
        offset += by
        if (to != before) onTick()
    }

    fun drop() {
        isHeld = false
        val passed = if (to > from) (from + 1)..to else to..<from
        val distance = passed.sumOf { heights[ids[it]] ?: 0 }.toFloat()
        settling = scope.launch {
            animate(offset, if (to > from) distance else -distance, animationSpec = tween(SETTLE_MILLIS)) { value, _ -> offset = value }
            commit()
        }
    }

    fun cancel() {
        isHeld = false
        id = null
    }

    private fun commit() {
        val moved = id
        val by = to - from
        id = null
        if (moved != null && by != 0) onMove(moved, by)
    }
}

/**
 * Rows that can be dragged into another order. The others make room, and the list changes once, when
 * the row has landed.
 *
 * Screen readers get "Move up" and "Move down" instead, through the modifier passed to [row], which
 * belongs on the part of the row that can be tapped.
 */
@Composable
fun <T> ReorderableRows(
    items: List<T>,
    id: (T) -> String,
    onMove: (id: String, by: Int) -> Unit,
    row: @Composable (item: T, modifier: Modifier) -> Unit,
) = Column {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val state = remember { Reordering(scope) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
    val move by rememberUpdatedState(onMove)
    state.ids = items.map(id)
    state.onMove = { rowId, by -> move(rowId, by) }

    items.forEachIndexed { index, item ->
        val rowId = id(item)
        key(rowId) {
            val isOut = state.id == rowId
            val isHeld = isOut && state.isHeld
            val from = state.from
            val room by animateFloatAsState(
                when {
                    from < 0 || isOut -> 0f
                    index in (from + 1)..state.to -> -(state.heights[state.id] ?: 0).toFloat()
                    index in state.to..<from -> (state.heights[state.id] ?: 0).toFloat()
                    else -> 0f
                },
                // Once it lands, the rows already are where they belong.
                if (from < 0) snap() else spring(),
                label = "room",
            )
            val lift by animateFloatAsState(
                if (isHeld) 1f else 0f,
                tween(if (isHeld) LIFT_MILLIS else SETTLE_MILLIS, easing = LinearOutSlowInEasing), label = "lift",
            )
            Column(
                Modifier.zIndex(if (isOut) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (isOut) state.offset else room
                        scaleX = 1 + (LIFTED_SCALE - 1) * lift
                        scaleY = scaleX
                        shadowElevation = liftedShadow.toPx() * lift
                        shape = liftedShape
                    }
                    .onSizeChanged { state.heights[rowId] = it.height }
                    .then(
                        if (isOut) Modifier.background(AppColors.LightGrey, liftedShape).border(1.dp, AppColors.Outline, liftedShape)
                        else Modifier,
                    )
                    .pointerInput(Unit) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                state.lift(rowId)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                state.drag(amount.y)
                            },
                            onDragEnd = state::drop,
                            onDragCancel = state::cancel,
                        )
                    },
            ) {
                if (index > 0) RowDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        row(
                            item,
                            Modifier.semantics {
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction("Move up") { onMove(rowId, -1); true }.takeIf { index > 0 },
                                    CustomAccessibilityAction("Move down") { onMove(rowId, 1); true }.takeIf { index < items.lastIndex },
                                )
                            },
                        )
                    }
                    if (items.size > 1) DragHandle(state, rowId)
                }
            }
        }
    }
}

/** Starts at a touch, unlike the row itself, which has to be held. */
@Composable
private fun DragHandle(state: Reordering, rowId: String) = Box(
    Modifier.size(48.dp).testTag("handle-$rowId").pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            state.lift(rowId)
            val isReleased = drag(down.id) {
                state.drag(it.positionChange().y)
                it.consume()
            }
            if (isReleased) state.drop() else state.cancel()
        }
    },
    contentAlignment = Alignment.Center,
) {
    // The row says "Move up" and "Move down" to screen readers, so the picture needs no name.
    Icon(AppIcons.Drag, contentDescription = null, tint = AppColors.TextMuted)
}

/** Where a row lands: it takes a neighbour's place once dragged past the middle of it. */
internal fun dropIndex(heights: List<Int>, from: Int, offset: Float): Int {
    val step = if (offset > 0) 1 else -1
    var index = from
    var left = if (offset > 0) offset else -offset
    while (index + step in heights.indices && left > heights[index + step] / 2f) {
        index += step
        left -= heights[index]
    }
    return index
}
