package com.letsmoe.synapse.ui.game

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed

/** Forwards every finger's press, move and release to the session in logical pixels. */
fun Modifier.gameInput(session: GameSession): Modifier {
    return pointerInput(session) { trackPointers(session) }
}

private suspend fun PointerInputScope.trackPointers(session: GameSession) {
    val pixelsPerLogicalPixel = density
    awaitPointerEventScope {
        while (true) {
            forwardEvent(awaitPointerEvent(), session, pixelsPerLogicalPixel)
        }
    }
}

private fun forwardEvent(event: PointerEvent, session: GameSession, pixelsPerLogicalPixel: Float) {
    for (change in event.changes) {
        forwardChange(change, session, pixelsPerLogicalPixel)
    }
}

private fun forwardChange(change: PointerInputChange, session: GameSession, pixelsPerLogicalPixel: Float) {
    val pointerId = change.id.value
    val logicalX = change.position.x / pixelsPerLogicalPixel
    val logicalY = change.position.y / pixelsPerLogicalPixel

    if (change.changedToDownIgnoreConsumed()) {
        session.pressPointer(pointerId, logicalX, logicalY)
        return
    }
    if (change.changedToUpIgnoreConsumed()) {
        session.releasePointer(pointerId)
        return
    }
    if (change.pressed && change.positionChangedIgnoreConsumed()) {
        session.movePointer(pointerId, logicalX, logicalY)
    }
}
