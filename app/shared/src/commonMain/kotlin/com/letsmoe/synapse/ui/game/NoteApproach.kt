package com.letsmoe.synapse.ui.game

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Timing curves that turn "seconds until the note is due" into size, opacity, arming and the hex frame's lock. */
object NoteApproach {
    /** Seconds a note is on screen ahead of its hit time. */
    const val APPROACH_SECONDS = 1.15

    /** Eased ramp at the head of the approach window. */
    const val FADE_IN_SECONDS = 0.45

    /** Fade for a note that is past its hit time but not yet judged. */
    const val FADE_OUT_SECONDS = 0.15

    /** Seconds before its hit time over which a note arms and its ticks charge. */
    const val CHARGE_SECONDS = 0.4

    /** Seconds the frame flares after locking onto the note on the beat. */
    const val LOCK_FLASH_SECONDS = 0.12

    /** Ticks around the frame, one per hex edge. */
    const val TICK_COUNT = HEX_SIDES

    /** Frame size as a share of the note's current radius: the hex rides just outside the white rim. */
    const val FRAME_SCALE = 1.16f

    private const val MIN_BODY_SCALE = 0.45f
    private const val GROWTH_EXPONENT = 1.6f
    private const val FRAME_FADE_IN_SPEED = 2.5f
    private const val DORMANT_ALPHA = 0.55f

    /** The frame turns a twelfth of a turn as it closes, so it reads as screwing shut onto the growing note. */
    private const val FRAME_TWIST_RADIANS = (PI / 6).toFloat()

    /** Share of each hex edge drawn from either corner: open brackets far out, a closed hex on the beat. */
    private const val MIN_BRACKET_SHARE = 0.14f
    private const val FULL_BRACKET_SHARE = 0.5f

    /** 0 when the note first appears, 1 on its hit time. */
    fun progress(noteSeconds: Double, elapsedSeconds: Double): Float {
        val remaining = noteSeconds - elapsedSeconds
        return (1 - remaining / APPROACH_SECONDS).coerceIn(0.0, 1.0).toFloat()
    }

    fun alpha(noteSeconds: Double, elapsedSeconds: Double): Float {
        val remaining = noteSeconds - elapsedSeconds
        if (remaining > APPROACH_SECONDS) {
            return 0f
        }
        if (remaining < 0) {
            return max(0.0, 1 + remaining / FADE_OUT_SECONDS).toFloat()
        }
        return smoothstep(((APPROACH_SECONDS - remaining) / FADE_IN_SECONDS).toFloat())
    }

    /** 0 while a note is still far out, 1 from its hit time on. */
    fun charge(noteSeconds: Double, elapsedSeconds: Double): Float {
        val remaining = noteSeconds - elapsedSeconds
        if (remaining <= 0) {
            return 1f
        }
        if (remaining >= CHARGE_SECONDS) {
            return 0f
        }
        return smoothstep((1 - remaining / CHARGE_SECONDS).toFloat())
    }

    /** Notes that are not due yet sit back, so the next one to play is the solid shape. */
    fun groupAlpha(alpha: Float, charge: Float): Float {
        return alpha * (DORMANT_ALPHA + charge * (1 - DORMANT_ALPHA))
    }

    /** Notes appear small and grow to full size on the beat, fastest at the end so the last stretch reads clearly. */
    fun bodyScale(progress: Float): Float {
        val swell = progress.pow(GROWTH_EXPONENT)
        return MIN_BODY_SCALE + (1 - MIN_BODY_SCALE) * swell
    }

    /** Rotation of the frame in radians; 0 once it has locked. */
    fun frameTwist(progress: Float): Float {
        return (1 - progress) * FRAME_TWIST_RADIANS
    }

    fun frameAlpha(progress: Float): Float {
        return smoothstep(progress * FRAME_FADE_IN_SPEED)
    }

    /** How far each corner bracket runs along its edges; 0.5 from both corners closes the edge. */
    fun bracketShare(progress: Float): Float {
        return MIN_BRACKET_SHARE + (FULL_BRACKET_SHARE - MIN_BRACKET_SHARE) * smoothstep(progress)
    }

    /** Ticks lit so far, from none until the note starts to arm up to all of them on the beat. */
    fun chargedTicks(charge: Float): Int {
        return floor(charge.coerceIn(0f, 1f) * TICK_COUNT).toInt()
    }

    /** 1 on the beat, falling to 0 over [LOCK_FLASH_SECONDS]; 0 before the beat. */
    fun lockFlash(noteSeconds: Double, elapsedSeconds: Double): Float {
        val late = elapsedSeconds - noteSeconds
        if (late < 0 || late >= LOCK_FLASH_SECONDS) {
            return 0f
        }
        return (1 - late / LOCK_FLASH_SECONDS).toFloat()
    }

    fun smoothstep(value: Float): Float {
        val clamped = min(1f, max(0f, value))
        return clamped * clamped * (3 - 2 * clamped)
    }
}
