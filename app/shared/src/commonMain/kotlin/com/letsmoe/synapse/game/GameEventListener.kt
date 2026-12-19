package com.letsmoe.synapse.game

/** Receives everything the engine produces that is not plain readable state. */
interface GameEventListener {
    /** A note, hold tail or chain node was graded. [GameState] is already updated. */
    fun onJudgment(event: JudgmentEvent) {}

    /** A held tail was let go of before it ran out. */
    fun onHoldBroken(note: RuntimeNote) {}

    /** Score, combo or throughput may have changed. */
    fun onStateChange() {}

    /** Song time passed the end of the chart. */
    fun onFinish() {}
}
