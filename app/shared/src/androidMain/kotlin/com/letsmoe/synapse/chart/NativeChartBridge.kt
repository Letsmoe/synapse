package com.letsmoe.synapse.chart

/** JNI entry points implemented in cpp/synapse_jni.cpp. Pointers are opaque native addresses. */
internal object NativeChartBridge {
    init {
        System.loadLibrary("synapse_native")
    }

    external fun nativeAnalyze(monoSamples: FloatArray, sampleRate: Double): Long

    external fun nativeBuildChart(analysisPointer: Long, difficultyOrdinal: Int): Long

    /** Chains' path x values are packed in note order; [pathCounts] says how many belong to each note. */
    external fun nativeBuildChartFromNotes(
        timesSec: DoubleArray,
        types: IntArray,
        xs: DoubleArray,
        durationsSec: DoubleArray,
        pathCounts: IntArray,
        pathXs: DoubleArray,
        songDurationSec: Double,
    ): Long

    external fun nativeChartHeader(chartPointer: Long): DoubleArray

    external fun nativeChartNoteInts(chartPointer: Long): IntArray

    external fun nativeChartNoteXs(chartPointer: Long): DoubleArray

    external fun nativeChartNodeInts(chartPointer: Long): IntArray

    external fun nativeChartNodeXs(chartPointer: Long): DoubleArray

    external fun nativeChartPageInts(chartPointer: Long): IntArray

    external fun nativeFreeAnalysis(analysisPointer: Long)

    external fun nativeFreeChart(chartPointer: Long)
}
