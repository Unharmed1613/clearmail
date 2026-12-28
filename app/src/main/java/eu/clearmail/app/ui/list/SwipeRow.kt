package eu.clearmail.app.ui.list

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.sync.MoveKind
import eu.clearmail.app.ui.theme.clearColors
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** So much of the width must be swiped, however quick the finger is: a mail must not disappear by a careless touch. */
private const val ENOUGH = 0.4f

@Stable
private class Swipe {
    var width by mutableIntStateOf(0)

    /** To the right of the screen, whatever the direction of the language. */
    var offset by mutableFloatStateOf(0f)

    /** The row as it was when the finger took it. */
    var held by mutableStateOf<ConversationRow?>(null)

    /** Its messages are moving away. */
    var leaving by mutableStateOf(false)
    val moved by derivedStateOf { offset != 0f }
    val toTheRight by derivedStateOf { offset > 0 }
    var sliding: Job? = null

    suspend fun slideTo(target: Float) = animate(offset, target) { value, _ -> offset = value }
}

/**
 * A row that can be swiped to the [right] and to the [left]; null: not in this direction. What is done applies to the messages the row had when
 * the swipe began: one that arrives meanwhile was not seen. [asking]: the user is being asked about this row and it waits beside the screen.
 * [onAction] returns whether the row goes; otherwise it slides back.
 */
@Composable
fun SwipeRow(
    row: ConversationRow,
    kind: FolderKind,
    right: RowAction?,
    left: RowAction?,
    asking: Boolean,
    onAction: suspend (RowAction, Set<Long>) -> Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (ConversationRow) -> Unit,
) {
    val swipe = remember { Swipe() }
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(row)
    suspend fun back() {
        swipe.slideTo(0f)
        swipe.leaving = false
    }
    LaunchedEffect(asking) { if (!asking && swipe.leaving) back() }
    LaunchedEffect(row.messageIds) {
        // Something of the conversation is still here.
        if (swipe.leaving && swipe.held?.messageIds != row.messageIds) {
            swipe.offset = 0f
            swipe.leaving = false
        }
    }
    val drag = rememberDraggableState { delta ->
        swipe.offset = (swipe.offset + delta).coerceIn(if (left == null) 0f else -swipe.width.toFloat(), if (right == null) 0f else swipe.width.toFloat())
    }
    Box(modifier.fillMaxWidth().onSizeChanged { swipe.width = it.width }) {
        val behind = if (swipe.toTheRight) right else left
        if (swipe.moved && behind != null) Behind(behind, kind, swipe.toTheRight, Modifier.matchParentSize())
        Box(
            Modifier.absoluteOffset { IntOffset(swipe.offset.roundToInt(), 0) }.draggable(
                drag, Orientation.Horizontal, enabled = !swipe.leaving && (right != null || left != null),
                onDragStarted = {
                    swipe.sliding?.cancel()
                    if (!swipe.moved) swipe.held = current
                },
                onDragStopped = {
                    val action = (if (swipe.offset > 0) right else left)?.takeIf { swipe.width > 0 && abs(swipe.offset) >= swipe.width * ENOUGH }
                    val ids = (swipe.held ?: current).messageIds
                    swipe.leaving = action is RowAction.Move
                    swipe.sliding = scope.launch {
                        if (action is RowAction.Move) {
                            swipe.slideTo(if (swipe.offset > 0) swipe.width.toFloat() else -swipe.width.toFloat())
                            if (!onAction(action, ids)) back()
                        } else {
                            if (action != null) onAction(action, ids)
                            back()
                        }
                    }
                },
            ),
        ) { content(if (swipe.moved) swipe.held ?: row else row) }
    }
}

@Composable
private fun Behind(action: RowAction, kind: FolderKind, atTheLeft: Boolean, modifier: Modifier) {
    val deletes = action is RowAction.Move && (action.kind == MoveKind.TRASH || action.kind == MoveKind.FOREVER)
    val color = if (deletes) clearColors.page else clearColors.heading
    Box(
        modifier.background(if (deletes) clearColors.error else MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 20.dp).clearAndSetSemantics {},
        contentAlignment = if (atTheLeft) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(action.icon), contentDescription = null, tint = color)
            Text(action.name(LocalResources.current, kind), color = color, style = MaterialTheme.typography.labelLarge, maxLines = 2)
        }
    }
}
