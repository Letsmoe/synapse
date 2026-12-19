package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.NoteType

class RuntimeChainNode(
    val tick: Int,
    val x: Double,
    val positionY: Double,
    val timeSeconds: Double,
) {
    var judged = false
}

/**
 * A chart note plus its play-time state. Positions are normalised: [x] across
 * the playfield and [positionY] / [endPositionY] along the play area.
 */
class RuntimeNote(
    val id: Int,
    val type: NoteType,
    val tick: Int,
    val x: Double,
    val duration: Int,
    val nodes: List<RuntimeChainNode>,
    val positionY: Double,
    /** For holds, where the tail ends; equals [positionY] otherwise. */
    val endPositionY: Double,
    val timeSeconds: Double,
    val endTimeSeconds: Double,
) {
    var hit = false
    var missed = false
    var holdActive = false
    var holdProgress = 0.0

    /** Timing grade of the hold's head press, banked until the tail completes. */
    var holdHeadResult: JudgmentResult? = null

    /** Set while a finger pressed this flick in time but has not swiped yet. */
    var flickPending = false

    /** Index of the next unjudged chain node. */
    var nextChainNodeIndex = 0

    val nextChainNode: RuntimeChainNode?
        get() = nodes.getOrNull(nextChainNodeIndex)

    val isResolved: Boolean
        get() = hit || missed
}
