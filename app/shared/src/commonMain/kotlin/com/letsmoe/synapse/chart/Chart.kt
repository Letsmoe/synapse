package com.letsmoe.synapse.chart

enum class Difficulty { Easy, Normal, Hard, Expert, Chaos }

enum class NoteType { Tap, Flick, Hold, Chain }

data class ChartChainNode(
    val tick: Int,
    val duration: Int,
    val x: Double,
)

data class ChartNote(
    val id: Int,
    val type: NoteType,
    val tick: Int,
    val duration: Int,
    val x: Double,
    val nodes: List<ChartChainNode>,
)

data class PageEntry(
    val startTick: Int,
    val endTick: Int,
    val scanLineDirection: Int,
)

data class Chart(
    val bpm: Double,
    val timeBase: Int,
    val length: Double,
    val startOffsetTime: Double,
    val noteList: List<ChartNote>,
    val pageList: List<PageEntry>,
)
