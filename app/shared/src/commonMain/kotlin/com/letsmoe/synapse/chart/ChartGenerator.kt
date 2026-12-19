package com.letsmoe.synapse.chart

/** Result of the expensive, difficulty independent audio analysis. */
interface AnalysisHandle

interface ChartGenerator {
    /** Analyzes mono samples in [-1, 1]. Blocks for the duration of the analysis. */
    fun analyze(mono: FloatArray, sampleRate: Int): AnalysisHandle

    fun buildChart(handle: AnalysisHandle, difficulty: Difficulty): Chart

    /** Frees native memory. The handle is unusable afterwards; releasing twice is a no-op. */
    fun release(handle: AnalysisHandle)
}

/** Backed by the native C++ generator on every supported platform. */
expect fun createChartGenerator(): ChartGenerator
