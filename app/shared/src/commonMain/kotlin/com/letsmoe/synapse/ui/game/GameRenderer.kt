package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer

/**
 * Draws one frame of the playfield from a [GameSession] in logical pixels:
 * the scale to device pixels is applied once here, so everything below works in dp.
 */
class GameRenderer(textMeasurer: TextMeasurer) {
    private val palette = PlayfieldPalette()
    private val backdropCombo = BackdropComboPainter(textMeasurer)
    private val scanner = ScannerPainter()
    private val connectors = ConnectorPainter()
    private val notes = NotePainter(palette)
    private val effects = EffectPainter(palette, textMeasurer)

    fun render(scope: DrawScope, session: GameSession) {
        // Reading the tick subscribes this draw pass to new frames.
        session.frameTick
        val scale = scope.density
        val shake = session.shake

        scope.withTransform({
            scale(scale, scale, Offset.Zero)
            translate(shake.x, shake.y)
        }) {
            drawPlayfield(this, session)
        }
    }

    private fun drawPlayfield(scope: DrawScope, session: GameSession) {
        val layout = session.layout
        val engine = session.engine
        val elapsedSeconds = engine.state.elapsedSeconds
        val scanY = layout.pixelY(engine.state.scanLineY)

        backdropCombo.draw(scope, session.comboBackdrop, layout)
        scanner.draw(scope, scanY, engine.scanDirection, layout)
        connectors.drawConnectors(scope, engine.visibleNotes, session.feedback.holdBreaks, elapsedSeconds, layout)
        notes.drawNotes(scope, engine.visibleNotes, elapsedSeconds, layout)
        effects.drawHitEffects(scope, session.feedback.hitEffects, layout)
        effects.drawPopups(scope, session.feedback.popups, layout)
    }
}
