package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.game.GameState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

const val SCORE_DIGITS = 7
private const val HUNDREDTHS_PER_UNIT = 100
private const val NANOS_PER_SECOND = 1_000_000_000.0

/** A stalled frame (app switch, debugger) must not fast-forward the effects. */
const val MAX_FRAME_SECONDS = 0.1

fun formatScore(score: Int): String {
    return score.toString().padStart(SCORE_DIGITS, '0')
}

/** Two decimals and a percent sign, e.g. `98.50%`. */
fun formatThroughput(percent: Double): String {
    val hundredths = floor(percent * HUNDREDTHS_PER_UNIT + 0.5).toInt()
    val whole = hundredths / HUNDREDTHS_PER_UNIT
    val fraction = (hundredths % HUNDREDTHS_PER_UNIT).toString().padStart(2, '0')
    return "$whole.$fraction%"
}

fun songProgress(elapsedSeconds: Double, chartLengthSeconds: Double): Float {
    if (chartLengthSeconds <= 0) {
        return 0f
    }
    return (elapsedSeconds / chartLengthSeconds).coerceIn(0.0, 1.0).toFloat()
}

/** Seconds between two frame timestamps; zero for the first frame, capped for stalls. */
fun frameSecondsBetween(previousFrameNanos: Long, frameNanos: Long): Double {
    if (previousFrameNanos <= 0L) {
        return 0.0
    }
    val seconds = (frameNanos - previousFrameNanos) / NANOS_PER_SECOND
    return seconds.coerceIn(0.0, MAX_FRAME_SECONDS)
}

/** Offset of the stage for one frame of screen shake; [angleFraction] is 0..1 around the circle. */
fun shakeOffset(magnitude: Double, angleFraction: Double): ShakeOffset {
    val angle = angleFraction * 2 * PI
    return ShakeOffset((cos(angle) * magnitude).toFloat(), (sin(angle) * magnitude).toFloat())
}

data class ShakeOffset(val x: Float, val y: Float) {
    companion object {
        val None = ShakeOffset(0f, 0f)
    }
}

/** The numbers the HUD shows, compared by value so unchanged frames do not recompose. */
data class HudValues(val score: Int, val combo: Int, val throughputPercent: Double) {
    companion object {
        fun from(state: GameState): HudValues {
            return HudValues(state.score, state.combo, state.throughputPercent)
        }
    }
}

/** A frozen copy of the final score, so a retry cannot change what the results screen shows. */
data class ResultSummary(
    val score: Int,
    val maxCombo: Int,
    val throughputPercent: Double,
    val perfects: Int,
    val goods: Int,
    val bads: Int,
    val misses: Int,
) {
    companion object {
        fun from(state: GameState): ResultSummary {
            return ResultSummary(
                score = state.score,
                maxCombo = state.maxCombo,
                throughputPercent = state.throughputPercent,
                perfects = state.perfects,
                goods = state.goods,
                bads = state.bads,
                misses = state.misses,
            )
        }
    }
}
