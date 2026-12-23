package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.game.JudgmentResult

/** The background combo only shows once a run is worth showing off. */
const val BACKDROP_COMBO_THRESHOLD = 5
const val COMBO_PULSE_MILLIS = 220f
const val COMBO_APPEAR_MILLIS = 280f
const val COMBO_BREAK_MILLIS = 560f

const val SCORE_ROLL_MILLIS = 240f

/** Each digit starts rolling this much after the one to its right, like a carry. */
const val SCORE_ROLL_STAGGER_MILLIS = 18f

const val RECENT_JUDGMENT_CAPACITY = 14

/**
 * The huge combo behind the playfield: which count it shows, how far its
 * pulse on the latest hit has decayed, and the count that is breaking apart
 * after a miss. Driven by the engine's combo, aged by frame time.
 */
class ComboBackdrop {
    /** The count on show; 0 while below [BACKDROP_COMBO_THRESHOLD]. */
    var shownCombo = 0
        private set

    /** The count glitching out after a miss; 0 when none is. */
    var brokenCombo = 0
        private set

    private var lastCombo = 0
    private var pulseAgeMillis = COMBO_PULSE_MILLIS
    private var appearAgeMillis = COMBO_APPEAR_MILLIS
    private var breakAgeMillis = COMBO_BREAK_MILLIS

    /** 1 on a hit, decaying to 0. */
    val pulse: Float
        get() = (1 - pulseAgeMillis / COMBO_PULSE_MILLIS).coerceIn(0f, 1f)

    /** 0 when the count first crosses the threshold, 1 once it has faded in. */
    val appearance: Float
        get() = (appearAgeMillis / COMBO_APPEAR_MILLIS).coerceIn(0f, 1f)

    /** 0 on the miss, 1 when the broken count is gone. */
    val breakProgress: Float
        get() = (breakAgeMillis / COMBO_BREAK_MILLIS).coerceIn(0f, 1f)

    fun update(combo: Int) {
        if (combo == lastCombo) {
            return
        }
        val previous = lastCombo
        lastCombo = combo
        if (combo < previous) {
            breakApart()
            return
        }
        show(combo)
    }

    fun advance(deltaMillis: Float) {
        pulseAgeMillis += deltaMillis
        appearAgeMillis += deltaMillis
        breakAgeMillis += deltaMillis
        if (breakAgeMillis >= COMBO_BREAK_MILLIS) {
            brokenCombo = 0
        }
    }

    fun clear() {
        shownCombo = 0
        brokenCombo = 0
        lastCombo = 0
        pulseAgeMillis = COMBO_PULSE_MILLIS
        appearAgeMillis = COMBO_APPEAR_MILLIS
        breakAgeMillis = COMBO_BREAK_MILLIS
    }

    private fun breakApart() {
        if (shownCombo > 0) {
            brokenCombo = shownCombo
            breakAgeMillis = 0f
        }
        shownCombo = 0
    }

    private fun show(combo: Int) {
        if (combo < BACKDROP_COMBO_THRESHOLD) {
            return
        }
        if (shownCombo == 0) {
            appearAgeMillis = 0f
        }
        shownCombo = combo
        pulseAgeMillis = 0f
    }
}

/** The latest judgments, newest first, for the HUD's accuracy meter. */
class RecentJudgments {
    private val results = arrayOfNulls<JudgmentResult>(RECENT_JUDGMENT_CAPACITY)
    private var newestSlot = 0

    var count = 0
        private set

    /** Time since the newest judgment arrived. */
    var newestAgeMillis = 0f
        private set

    fun add(result: JudgmentResult) {
        newestSlot = (newestSlot + 1) % RECENT_JUDGMENT_CAPACITY
        results[newestSlot] = result
        count = minOf(count + 1, RECENT_JUDGMENT_CAPACITY)
        newestAgeMillis = 0f
    }

    /** The judgment [age] places back, 0 being the newest; null past the oldest kept. */
    fun resultAt(age: Int): JudgmentResult? {
        if (age < 0 || age >= count) {
            return null
        }
        return results[(newestSlot - age).mod(RECENT_JUDGMENT_CAPACITY)]
    }

    fun advance(deltaMillis: Float) {
        newestAgeMillis += deltaMillis
    }

    fun clear() {
        results.fill(null)
        count = 0
        newestAgeMillis = 0f
    }
}

/** The score as an odometer: on a change each digit rolls from its old figure to its new one, right to left. */
class ScoreRoll {
    var fromScore = 0
        private set
    var toScore = 0
        private set
    private var ageMillis = SCORE_ROLL_MILLIS

    /** A change mid-roll starts the next roll from the score just reached. */
    fun setTarget(score: Int) {
        if (score == toScore) {
            return
        }
        fromScore = toScore
        toScore = score
        ageMillis = 0f
    }

    fun advance(deltaMillis: Float) {
        ageMillis += deltaMillis
    }

    fun clear() {
        fromScore = 0
        toScore = 0
        ageMillis = SCORE_ROLL_MILLIS
    }

    /** How far the digit [position] places from the right has rolled, 0 to 1. */
    fun rollProgress(position: Int): Float {
        val started = ageMillis - position * SCORE_ROLL_STAGGER_MILLIS
        val duration = SCORE_ROLL_MILLIS - position * SCORE_ROLL_STAGGER_MILLIS
        if (duration <= 0f) {
            return 1f
        }
        return (started / duration).coerceIn(0f, 1f)
    }

    fun fromDigit(position: Int): Int {
        return digitOf(fromScore, position)
    }

    fun toDigit(position: Int): Int {
        return digitOf(toScore, position)
    }
}

/** The decimal digit [position] places from the right. */
fun digitOf(value: Int, position: Int): Int {
    var shifted = value
    repeat(position) { shifted /= 10 }
    return shifted % 10
}
