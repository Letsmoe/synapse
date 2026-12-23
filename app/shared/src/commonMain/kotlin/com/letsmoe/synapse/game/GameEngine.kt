package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.NoteType
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Rhythm game rules, independent of rendering, audio and input sources.
 *
 * The host drives it with song time ([update]) and pointer events in
 * normalised playfield coordinates (x: 0 = left edge, 1 = right edge;
 * y: 0 = top, 1 = bottom), and reads
 * [state], [visibleNotes] and [appliedShakeMagnitude] to draw a frame.
 */
class GameEngine(
    private val chart: Chart,
    private val listener: GameEventListener,
) {
    val state = GameState()

    val timing = chart.timing()
    private val scanner = Scanner(timing)
    private val pointers = PointerTracker()
    private val judgment = JudgmentSystem(state, ::handleJudgment)
    private val heldNoteIdsByPointer = mutableMapOf<Long, Int>()
    private val pendingFlicksByPointer = mutableMapOf<Long, PendingFlick>()
    private var pendingShakeMagnitude = 0.0

    var notes: List<RuntimeNote> = buildRuntimeNotes(chart, timing)
        private set

    /** Song time at which the game ends: after the chart and after every note's miss window. */
    private var finishSeconds = finishSecondsOf(notes)

    /** Notes inside the approach window as of the last [update]. */
    var visibleNotes: List<RuntimeNote> = emptyList()
        private set

    /** Screen shake amplitude for this frame, in the host's logical pixels. */
    var appliedShakeMagnitude = 0.0
        private set

    /**
     * Playfield width over height. Pointer coordinates are normalised per axis,
     * so this scales y back to width units and a flick needs the same finger
     * travel in every direction.
     */
    var playfieldAspectRatio = 1.0

    /**
     * How close to a note a press must land to hit it, and a held finger must
     * be to claim a chain node as the scan line reaches it.
     */
    var touchReach = DEFAULT_TOUCH_REACH

    val scanDirection: Int
        get() = scanner.direction

    /** Restores the initial state so the same chart can be played again. */
    fun reset() {
        notes = buildRuntimeNotes(chart, timing)
        visibleNotes = emptyList()
        heldNoteIdsByPointer.clear()
        pendingFlicksByPointer.clear()
        finishSeconds = finishSecondsOf(notes)
        pointers.clear()
        state.reset()
        judgment.reset()
    }

    fun start() {
        state.running = true
        state.paused = false
    }

    fun pause() {
        state.paused = true
    }

    fun resume() {
        state.paused = false
    }

    /** Advances using frame time alone, for previewing a chart with no audio clock. */
    fun advance(frameSeconds: Double) {
        update(state.elapsedSeconds + frameSeconds, frameSeconds)
    }

    /**
     * Runs one frame at [songTimeSeconds], the latency-compensated position of
     * the audio the player is hearing. [frameSeconds] only paces the shake decay.
     */
    fun update(songTimeSeconds: Double, frameSeconds: Double) {
        if (!state.running || state.paused || state.finished) {
            return
        }
        state.elapsedSeconds = songTimeSeconds
        if (songTimeSeconds >= finishSeconds) {
            state.finished = true
            listener.onFinish()
            return
        }

        scanner.update(songTimeSeconds)
        state.scanLineY = scanner.scanLineY

        // Holds advance before the visibility pass so their tail is drawn at this frame's fill level.
        updateActiveHolds()
        visibleNotes = notes.filter { note -> isVisible(note, songTimeSeconds) }

        judgeChainNodesUnderPointers(songTimeSeconds)
        playNotesUnderRestingFingers(songTimeSeconds)
        expireStaleFlicks(songTimeSeconds)
        judgment.checkMisses(notes, songTimeSeconds)
        updateShake(frameSeconds)
    }

    fun pressPointer(pointerId: Long, x: Double, y: Double) {
        pointers.press(pointerId, x, y)
        handlePress(x, y, pointerId)
    }

    fun movePointer(pointerId: Long, x: Double, y: Double) {
        pointers.move(pointerId, x, y)
        completeFlickIfSwiped(pointerId, x, y)
    }

    fun releasePointer(pointerId: Long) {
        if (!pointers.release(pointerId)) {
            return
        }
        abandonFlick(pointerId)
        handleRelease(pointerId)
    }

    private fun handleJudgment(event: JudgmentEvent) {
        addShake(shakeFor(event.result))
        listener.onJudgment(event)
        listener.onStateChange()
    }

    private fun handlePress(touchX: Double, touchY: Double, pointerId: Long) {
        val note = findBestNoteForPress(touchX, touchY)
        if (note == null) {
            return
        }
        val elapsedSeconds = state.elapsedSeconds
        when (note.type) {
            NoteType.Chain -> judgment.judgeChainNode(note, elapsedSeconds)
            NoteType.Hold -> startHold(note, pointerId, elapsedSeconds)
            NoteType.Flick -> startFlick(note, pointerId, touchX, touchY)
            else -> judgment.judgeNote(note, elapsedSeconds)
        }
        listener.onStateChange()
    }

    private fun startHold(note: RuntimeNote, pointerId: Long, elapsedSeconds: Double) {
        judgment.judgeHoldStart(note, elapsedSeconds)
        heldNoteIdsByPointer[pointerId] = note.id
    }

    /** A flick is graded by when it was pressed, but only scores once the finger swipes. */
    private fun startFlick(note: RuntimeNote, pointerId: Long, touchX: Double, touchY: Double) {
        note.flickPending = true
        pendingFlicksByPointer[pointerId] = PendingFlick(note.id, state.elapsedSeconds, touchX, touchY)
    }

    private fun completeFlickIfSwiped(pointerId: Long, x: Double, y: Double) {
        val flick = pendingFlicksByPointer[pointerId]
        if (flick == null) {
            return
        }
        if (hypot(x - flick.startX, (y - flick.startY) / playfieldAspectRatio) < FLICK_DISTANCE) {
            return
        }
        pendingFlicksByPointer.remove(pointerId)
        val note = noteWithId(flick.noteId)
        note.flickPending = false
        judgment.judgeNote(note, flick.pressSeconds)
        listener.onStateChange()
    }

    private fun abandonFlick(pointerId: Long) {
        val flick = pendingFlicksByPointer.remove(pointerId)
        if (flick == null) {
            return
        }
        missFlick(flick)
    }

    private fun expireStaleFlicks(elapsedSeconds: Double) {
        val staleFlicks = pendingFlicksByPointer.filterValues { flick ->
            elapsedSeconds - flick.pressSeconds > FLICK_WINDOW_SECONDS
        }
        for ((pointerId, flick) in staleFlicks) {
            pendingFlicksByPointer.remove(pointerId)
            missFlick(flick)
        }
    }

    private fun missFlick(flick: PendingFlick) {
        val note = noteWithId(flick.noteId)
        note.flickPending = false
        judgment.missNote(note)
        listener.onStateChange()
    }

    private fun noteWithId(noteId: Int): RuntimeNote {
        return notes.first { candidate -> candidate.id == noteId }
    }

    private fun finishSecondsOf(runtimeNotes: List<RuntimeNote>): Double {
        val lastNoteSeconds = runtimeNotes.maxOfOrNull { note -> latestTimeSeconds(note) }
        if (lastNoteSeconds == null) {
            return chart.length + FINISH_GRACE_SECONDS
        }
        val lastJudgmentSeconds = lastNoteSeconds + JudgmentWindows.BAD_SECONDS
        return max(chart.length, lastJudgmentSeconds) + FINISH_GRACE_SECONDS
    }

    private fun findBestNoteForPress(touchX: Double, touchY: Double): RuntimeNote? {
        var bestScore = Double.NEGATIVE_INFINITY
        var bestNote: RuntimeNote? = null

        for (note in notes) {
            val score = pressScore(note, touchX, touchY)
            if (score != null && score > bestScore) {
                bestScore = score
                bestNote = note
            }
        }
        if (bestScore <= 0) {
            return null
        }
        return bestNote
    }

    /** Combines time and distance to the note; null when the note cannot be pressed right now or from there. */
    private fun pressScore(note: RuntimeNote, touchX: Double, touchY: Double): Double? {
        val target = pressTargetOf(note)
        if (target == null) {
            return null
        }
        val timeDifference = abs(state.elapsedSeconds - target.timeSeconds)
        if (timeDifference > JudgmentWindows.BAD_SECONDS) {
            return null
        }
        val distance = touchReach.distanceFraction(touchX - target.x, touchY - target.positionY)
        if (distance > 1) {
            return null
        }
        val coordinateScore = 1 - distance
        val timeScore = 1 - timeDifference / JudgmentWindows.BAD_SECONDS
        return timeScore * PRESS_TIME_WEIGHT + coordinateScore * PRESS_COORDINATE_WEIGHT
    }

    private class PressTarget(val timeSeconds: Double, val x: Double, val positionY: Double)

    private class PendingFlick(val noteId: Int, val pressSeconds: Double, val startX: Double, val startY: Double)

    private fun pressTargetOf(note: RuntimeNote): PressTarget? {
        if (note.isResolved || note.flickPending) {
            return null
        }
        if (note.type == NoteType.Chain) {
            val node = note.nextChainNode
            if (node == null) {
                return null
            }
            return PressTarget(node.timeSeconds, node.x, node.positionY)
        }
        if (note.type == NoteType.Hold && note.holdActive) {
            return null
        }
        return PressTarget(note.timeSeconds, note.x, note.positionY)
    }

    private fun updateActiveHolds() {
        for (note in notes) {
            if (note.type == NoteType.Hold && note.holdActive) {
                judgment.updateHold(note, state.elapsedSeconds)
            }
        }
    }

    /**
     * Drag notes are played by holding and sliding, so their nodes are claimed
     * by a finger that is simply near them when the scan line arrives, rather
     * than by a fresh press on each node.
     */
    private fun judgeChainNodesUnderPointers(elapsedSeconds: Double) {
        if (pointers.activePointerCount == 0) {
            return
        }
        for (note in notes) {
            judgeNextChainNode(note, elapsedSeconds)
        }
    }

    private fun judgeNextChainNode(note: RuntimeNote, elapsedSeconds: Double) {
        if (note.type != NoteType.Chain || note.isResolved) {
            return
        }
        val node = note.nextChainNode
        if (node == null || node.judged) {
            return
        }
        if (abs(elapsedSeconds - node.timeSeconds) > JudgmentWindows.GOOD_SECONDS) {
            return
        }
        if (!pointers.hasPointerNear(node.x, node.positionY, touchReach)) {
            return
        }
        judgment.judgeChainNode(note, elapsedSeconds)
        listener.onStateChange()
    }

    /**
     * A finger left on the screen plays the notes that reach it, as in Cytus: when the scan line
     * arrives at a note under it, a tap is hit, a hold grabbed and a flick armed for a swipe.
     */
    private fun playNotesUnderRestingFingers(elapsedSeconds: Double) {
        if (pointers.activePointerCount == 0) {
            return
        }
        for (note in notes) {
            playNoteUnderRestingFinger(note, elapsedSeconds)
        }
    }

    private fun playNoteUnderRestingFinger(note: RuntimeNote, elapsedSeconds: Double) {
        if (!hasJustArrivedUnplayed(note, elapsedSeconds)) {
            return
        }
        val pointer = pointers.closestPointerNear(note.x, note.positionY, touchReach, busyPointerIdsFor(note.type))
        if (pointer == null) {
            return
        }
        when (note.type) {
            NoteType.Hold -> startHold(note, pointer.id, elapsedSeconds)
            NoteType.Flick -> startFlick(note, pointer.id, pointer.x, pointer.y)
            else -> judgment.judgeNote(note, elapsedSeconds)
        }
        listener.onStateChange()
    }

    /** The scan line reached the note at most a Good window ago, and no finger has played it. Chains have their own rule. */
    private fun hasJustArrivedUnplayed(note: RuntimeNote, elapsedSeconds: Double): Boolean {
        if (note.type == NoteType.Chain || note.isResolved || note.flickPending || note.holdActive) {
            return false
        }
        val sinceArrival = elapsedSeconds - note.timeSeconds
        return sinceArrival >= 0 && sinceArrival <= JudgmentWindows.GOOD_SECONDS
    }

    /** Fingers that cannot take another note of [type]: one hold and one pending flick per finger. */
    private fun busyPointerIdsFor(type: NoteType): Set<Long> {
        if (type == NoteType.Hold) {
            return heldNoteIdsByPointer.keys
        }
        if (type == NoteType.Flick) {
            return pendingFlicksByPointer.keys
        }
        return emptySet()
    }

    private fun handleRelease(pointerId: Long) {
        val noteId = heldNoteIdsByPointer.remove(pointerId)
        if (noteId == null) {
            return
        }
        val note = notes.firstOrNull { candidate -> candidate.id == noteId }
        if (note == null) {
            return
        }
        if (note.holdActive && note.holdProgress < 1) {
            listener.onHoldBroken(note)
        }
        judgment.judgeHoldEnd(note)
        listener.onStateChange()
    }

    private fun isVisible(note: RuntimeNote, elapsedSeconds: Double): Boolean {
        if (note.missed || isDoneBeingDrawn(note)) {
            return false
        }
        val enteredApproach = earliestTimeSeconds(note) < elapsedSeconds + APPROACH_SECONDS + APPROACH_MARGIN_SECONDS
        val notYetGone = latestTimeSeconds(note) > elapsedSeconds - LINGER_SECONDS
        return enteredApproach && notYetGone
    }

    /** Chains stay drawn until their last node is hit so they do not vanish mid-chain. */
    private fun isDoneBeingDrawn(note: RuntimeNote): Boolean {
        if (!note.hit) {
            return false
        }
        return note.type != NoteType.Hold || !note.holdActive
    }

    private fun earliestTimeSeconds(note: RuntimeNote): Double {
        if (note.type != NoteType.Chain) {
            return note.timeSeconds
        }
        val node = note.nextChainNode
        if (node == null) {
            return Double.POSITIVE_INFINITY
        }
        return node.timeSeconds
    }

    private fun latestTimeSeconds(note: RuntimeNote): Double {
        if (note.type == NoteType.Hold) {
            return note.endTimeSeconds
        }
        val lastNode = note.nodes.lastOrNull()
        if (lastNode == null) {
            return note.timeSeconds
        }
        return lastNode.timeSeconds
    }

    private fun addShake(magnitude: Double) {
        if (magnitude > pendingShakeMagnitude) {
            pendingShakeMagnitude = magnitude
        }
    }

    private fun updateShake(frameSeconds: Double) {
        if (pendingShakeMagnitude <= SHAKE_CUTOFF) {
            pendingShakeMagnitude = 0.0
            appliedShakeMagnitude = 0.0
            return
        }
        appliedShakeMagnitude = pendingShakeMagnitude
        pendingShakeMagnitude -= pendingShakeMagnitude * SHAKE_DECAY_PER_SECOND * frameSeconds
    }

    /** Only a miss jolts the screen, so the shake reads as a warning rather than noise. */
    private fun shakeFor(result: JudgmentResult): Double {
        if (result == JudgmentResult.Miss) {
            return MISS_SHAKE_MAGNITUDE
        }
        return 0.0
    }

    companion object {
        /** Notes enter [visibleNotes] this long before the scan line reaches them. */
        const val APPROACH_SECONDS = 2.0

        private const val APPROACH_MARGIN_SECONDS = 0.4
        private const val LINGER_SECONDS = 0.15
        private const val FINISH_GRACE_SECONDS = 0.5
        /** Until the host sets the reach from its layout: about a 16:9 playfield's note reach. */
        private val DEFAULT_TOUCH_REACH = TouchReach(x = 0.1, y = 0.15)
        private const val FLICK_DISTANCE = 0.04
        private const val FLICK_WINDOW_SECONDS = 0.3
        private const val PRESS_TIME_WEIGHT = 0.55
        private const val PRESS_COORDINATE_WEIGHT = 0.45
        private const val MISS_SHAKE_MAGNITUDE = 8.0
        private const val SHAKE_CUTOFF = 0.01
        private const val SHAKE_DECAY_PER_SECOND = 14.0
    }
}
