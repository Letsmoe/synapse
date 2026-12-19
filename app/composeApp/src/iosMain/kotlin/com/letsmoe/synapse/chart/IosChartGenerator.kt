@file:OptIn(ExperimentalForeignApi::class)

package com.letsmoe.synapse.chart

import com.letsmoe.synapse.nativegenerator.SynapseAnalysis
import com.letsmoe.synapse.nativegenerator.SynapseChart
import com.letsmoe.synapse.nativegenerator.SynapseChainNode
import com.letsmoe.synapse.nativegenerator.SynapseDifficulty
import com.letsmoe.synapse.nativegenerator.SynapseNote
import com.letsmoe.synapse.nativegenerator.SynapsePage
import com.letsmoe.synapse.nativegenerator.SynapseStatus
import com.letsmoe.synapse.nativegenerator.synapse_analysis_free
import com.letsmoe.synapse.nativegenerator.synapse_analyze
import com.letsmoe.synapse.nativegenerator.synapse_build_chart
import com.letsmoe.synapse.nativegenerator.synapse_chart_free
import com.letsmoe.synapse.nativegenerator.synapse_status_message
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value

private class NativeAnalysisHandle(private var pointer: CPointer<SynapseAnalysis>?) : AnalysisHandle {
    fun requirePointer(): CPointer<SynapseAnalysis> {
        return checkNotNull(pointer) { "Analysis handle was already released" }
    }

    fun takePointer(): CPointer<SynapseAnalysis>? {
        val taken = pointer
        pointer = null
        return taken
    }
}

private class IosChartGenerator : ChartGenerator {
    override fun analyze(mono: FloatArray, sampleRate: Int): AnalysisHandle {
        return NativeAnalysisHandle(analyzeSamples(mono, sampleRate))
    }

    override fun buildChart(handle: AnalysisHandle, difficulty: Difficulty): Chart {
        val analysisPointer = (handle as NativeAnalysisHandle).requirePointer()
        val chartPointer = buildNativeChart(analysisPointer, difficulty)

        try {
            return readChart(chartPointer.pointed)
        } finally {
            synapse_chart_free(chartPointer)
        }
    }

    override fun release(handle: AnalysisHandle) {
        val pointer = (handle as NativeAnalysisHandle).takePointer()
        if (pointer == null) {
            return
        }

        synapse_analysis_free(pointer)
    }
}

actual fun createChartGenerator(): ChartGenerator = IosChartGenerator()

private fun analyzeSamples(mono: FloatArray, sampleRate: Int): CPointer<SynapseAnalysis> {
    require(mono.isNotEmpty()) { "Audio must contain at least one sample" }

    return mono.usePinned { pinnedSamples ->
        analyzePinned(pinnedSamples.addressOf(0), mono.size, sampleRate)
    }
}

private fun analyzePinned(samples: CPointer<FloatVar>, sampleCount: Int, sampleRate: Int): CPointer<SynapseAnalysis> {
    return memScoped {
        val analysisOutput = alloc<CPointerVar<SynapseAnalysis>>()
        val status = synapse_analyze(samples, sampleCount.convert(), sampleRate.toDouble(), analysisOutput.ptr)
        requireOk(status)
        checkNotNull(analysisOutput.value)
    }
}

private fun buildNativeChart(analysisPointer: CPointer<SynapseAnalysis>, difficulty: Difficulty): CPointer<SynapseChart> {
    return memScoped {
        val chartOutput = alloc<CPointerVar<SynapseChart>>()
        val status = synapse_build_chart(
            analysisPointer,
            SynapseDifficulty.byValue(difficulty.ordinal.convert()),
            chartOutput.ptr,
        )
        requireOk(status)
        checkNotNull(chartOutput.value)
    }
}

private fun requireOk(status: SynapseStatus) {
    if (status == SynapseStatus.SYNAPSE_STATUS_OK) {
        return
    }

    throw IllegalStateException(synapse_status_message(status)?.toKString())
}

private fun readChart(chart: SynapseChart): Chart {
    return Chart(
        bpm = chart.bpm,
        timeBase = chart.time_base,
        length = chart.length,
        startOffsetTime = chart.start_offset_time,
        noteList = readNotes(chart),
        pageList = readPages(chart),
    )
}

private fun readNotes(chart: SynapseChart): List<ChartNote> {
    val notes = ArrayList<ChartNote>(chart.note_count)

    for (noteIndex in 0 until chart.note_count) {
        notes.add(readNote(chart.notes!![noteIndex]))
    }

    return notes
}

private fun readNote(note: SynapseNote): ChartNote {
    return ChartNote(
        id = note.id,
        type = NoteType.entries[note.type],
        tick = note.tick,
        duration = note.duration,
        x = note.x,
        nodes = readNodes(note),
    )
}

private fun readNodes(note: SynapseNote): List<ChartChainNode> {
    val nodes = ArrayList<ChartChainNode>(note.node_count)

    for (nodeIndex in 0 until note.node_count) {
        nodes.add(readNode(note.nodes!![nodeIndex]))
    }

    return nodes
}

private fun readNode(node: SynapseChainNode): ChartChainNode {
    return ChartChainNode(tick = node.tick, duration = node.duration, x = node.x)
}

private fun readPages(chart: SynapseChart): List<PageEntry> {
    val pages = ArrayList<PageEntry>(chart.page_count)

    for (pageIndex in 0 until chart.page_count) {
        pages.add(readPage(chart.pages!![pageIndex]))
    }

    return pages
}

private fun readPage(page: SynapsePage): PageEntry {
    return PageEntry(page.start_tick, page.end_tick, page.scan_line_direction)
}
