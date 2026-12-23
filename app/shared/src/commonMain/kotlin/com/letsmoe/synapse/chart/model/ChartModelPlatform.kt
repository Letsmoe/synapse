package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.audio.TrackSource
import com.letsmoe.synapse.chart.Chart

/** What a platform supplies to chart songs with the learned chart model. */
interface ChartModelPlatform {
    /** Read on first use; blocks the calling thread meanwhile. */
    val spec: ModelSpec

    /** Loaded on first use; blocks the calling thread meanwhile. */
    val runtime: ChartModelRuntime

    /** Threads worth using for parallel feature extraction and encoding. */
    val parallelism: Int

    val chartCache: ChartCache

    /** Lays model notes out as a playable chart: beat grid, pages, snapping and overlap resolution. */
    fun layOutChart(notes: List<ModelNote>, durationSeconds: Double): Chart

    /** Identifies the content of [source] (not its name or location), for the chart cache. Reads off the calling thread. */
    suspend fun contentKey(source: TrackSource): String

    fun logTiming(message: String)
}

/** Generated charts that outlive the app session. Both calls block. */
interface ChartCache {
    fun read(key: String): Chart?

    fun write(key: String, chart: Chart)
}
