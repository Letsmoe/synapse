package com.letsmoe.synapse.chart.model

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import com.letsmoe.synapse.audio.TrackSource
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.time.TimeSource

private const val LOG_TAG = "SynapseModel"
private const val MODEL_ASSET_DIRECTORY = "model"

/** Which exported graphs ship: the int8 ones, see `go-task model:app`. Part of the model version, since float and int8 charts differ. */
private const val GRAPH_VARIANT = "_int8"
private const val HASH_BUFFER_BYTES = 1 shl 16
private const val CONTENT_KEY_HEX_LENGTH = 32

/** Prefill reads a whole prompt at once, so it gains from a few threads; a single decoder step does not. */
private const val PREFILL_THREADS = 2

/**
 * The chart model shipped as APK assets (copied there by `go-task model:app`), run with ONNX Runtime.
 * The manifest and the sessions load on first use and are kept for the app's lifetime.
 */
class AndroidChartModelPlatform(private val context: Context) : ChartModelPlatform {
    private val manifest by lazy { parseModelManifest(readAsset("manifest.json").decodeToString(), GRAPH_VARIANT) }

    override val spec: ModelSpec by lazy { manifest.spec }

    override val runtime: ChartModelRuntime by lazy { loadRuntime() }

    override val parallelism: Int = Runtime.getRuntime().availableProcessors()

    override val chartCache: ChartCache = FileChartCache(File(context.cacheDir, "charts"))

    override fun layOutChart(notes: List<ModelNote>, durationSeconds: Double): Chart {
        return layOutModelNotes(notes, spec.audio.framesPerSecond, durationSeconds)
    }

    /** SHA-256 of the file's bytes, so a renamed or re-picked copy of a song finds its cached charts. */
    override suspend fun contentKey(source: TrackSource): String {
        return withContext(Dispatchers.IO) { sha256Hex(source) }
    }

    override fun logTiming(message: String) {
        Log.i(LOG_TAG, message)
    }

    private fun sha256Hex(source: TrackSource): String {
        val digest = MessageDigest.getInstance("SHA-256")
        source.openStream().use { input -> digestStream(input, digest) }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }.take(CONTENT_KEY_HEX_LENGTH)
    }

    private fun digestStream(input: InputStream, digest: MessageDigest) {
        val buffer = ByteArray(HASH_BUFFER_BYTES)
        var read = input.read(buffer)
        while (read >= 0) {
            digest.update(buffer, 0, read)
            read = input.read(buffer)
        }
    }

    private fun loadRuntime(): ChartModelRuntime {
        val started = TimeSource.Monotonic.markNow()
        val environment = OrtEnvironment.getEnvironment()
        val sessions = ModelSessions(
            encoder = createSession(environment, "encoder", 1),
            decoderPrefill = createSession(environment, "decoder_prefill", PREFILL_THREADS),
            decoderStep = createSession(environment, "decoder_step", 1),
        )
        logTiming("model sessions loaded in ${started.elapsedNow().inWholeMilliseconds} ms")
        return OnnxChartModelRuntime(environment, sessions, spec, manifest.crossAttentionShape)
    }

    private fun createSession(environment: OrtEnvironment, graphName: String, threads: Int): OrtSession {
        val options = OrtSession.SessionOptions()
        options.setIntraOpNumThreads(threads)
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        return environment.createSession(readAsset("$graphName$GRAPH_VARIANT.onnx"), options)
    }

    private fun readAsset(name: String): ByteArray {
        return context.assets.open("$MODEL_ASSET_DIRECTORY/$name").use { stream -> stream.readBytes() }
    }
}

/**
 * One text file per chart. A write goes to a temporary file first, so a crash never leaves a
 * truncated chart behind; an unreadable or undecodable file counts as missing.
 */
private class FileChartCache(private val directory: File) : ChartCache {
    override fun read(key: String): Chart? {
        val file = File(directory, "$key.chart")
        if (!file.exists()) {
            return null
        }
        try {
            return ChartCodec.decode(file.readText())
        } catch (failure: IllegalArgumentException) {
            Log.w(LOG_TAG, "Ignoring damaged cached chart ${file.name}", failure)
            return null
        }
    }

    /** A chart that cannot be cached is still usable, so a failed write is only logged. */
    override fun write(key: String, chart: Chart) {
        try {
            directory.mkdirs()
            val temporary = File(directory, "$key.chart.tmp")
            temporary.writeText(ChartCodec.encode(chart))
            temporary.renameTo(File(directory, "$key.chart"))
        } catch (failure: IOException) {
            Log.w(LOG_TAG, "Could not cache chart $key", failure)
        }
    }
}
