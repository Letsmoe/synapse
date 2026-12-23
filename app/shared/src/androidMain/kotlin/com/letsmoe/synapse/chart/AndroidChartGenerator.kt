package com.letsmoe.synapse.chart

private class NativeAnalysisHandle(private var pointer: Long) : AnalysisHandle {
    @Synchronized
    fun requirePointer(): Long {
        check(pointer != 0L) { "Analysis handle was already released" }
        return pointer
    }

    @Synchronized
    fun takePointer(): Long {
        val taken = pointer
        pointer = 0L
        return taken
    }
}

private class AndroidChartGenerator : ChartGenerator {
    override fun analyze(mono: FloatArray, sampleRate: Int): AnalysisHandle {
        return NativeAnalysisHandle(NativeChartBridge.nativeAnalyze(mono, sampleRate.toDouble()))
    }

    override fun buildChart(handle: AnalysisHandle, difficulty: Difficulty): Chart {
        val analysisPointer = (handle as NativeAnalysisHandle).requirePointer()
        return takeNativeChart(NativeChartBridge.nativeBuildChart(analysisPointer, difficulty.ordinal))
    }

    override fun release(handle: AnalysisHandle) {
        val pointer = (handle as NativeAnalysisHandle).takePointer()
        if (pointer == 0L) {
            return
        }

        NativeChartBridge.nativeFreeAnalysis(pointer)
    }
}

/** Reads the native chart at [chartPointer] and frees it. */
internal fun takeNativeChart(chartPointer: Long): Chart {
    try {
        return assembleChart(readArrays(chartPointer))
    } finally {
        NativeChartBridge.nativeFreeChart(chartPointer)
    }
}

private fun readArrays(chartPointer: Long): NativeChartArrays {
    return NativeChartArrays(
        header = NativeChartBridge.nativeChartHeader(chartPointer),
        noteInts = NativeChartBridge.nativeChartNoteInts(chartPointer),
        noteXs = NativeChartBridge.nativeChartNoteXs(chartPointer),
        nodeInts = NativeChartBridge.nativeChartNodeInts(chartPointer),
        nodeXs = NativeChartBridge.nativeChartNodeXs(chartPointer),
        pageInts = NativeChartBridge.nativeChartPageInts(chartPointer),
    )
}

actual fun createChartGenerator(): ChartGenerator = AndroidChartGenerator()
