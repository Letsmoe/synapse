package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.Difficulty
import org.json.JSONArray
import org.json.JSONObject

/** Shapes of the cross-attention cache the encoder hands to the decoder: (layers, 1, heads, positions, head width). */
internal class CrossAttentionShape(decoderLayers: Int, heads: Int, encoderPositions: Int, headWidth: Int) {
    val dimensions = longArrayOf(decoderLayers.toLong(), 1, heads.toLong(), encoderPositions.toLong(), headWidth.toLong())
}

/** The parts of the training export's manifest.json that the app uses. */
internal class ModelManifest(val spec: ModelSpec, val crossAttentionShape: CrossAttentionShape)

/** [graphVariant] names the shipped graphs (e.g. "_int8") and becomes part of the model version. */
internal fun parseModelManifest(text: String, graphVariant: String): ModelManifest {
    val root = JSONObject(text)
    val spec = ModelSpec(
        modelVersion = root.getString("model_version") + graphVariant,
        audio = audioSpec(root.getJSONObject("audio")),
        windows = windowSpec(root.getJSONObject("windows")),
        tokens = tokenSpec(root.getJSONObject("tokens")),
        onsetPeaks = onsetPeakSpec(root.getJSONObject("onset_peaks")),
        temperature = root.getDouble("temperature"),
        difficultyStars = difficultyStars(root.getJSONObject("difficulty_stars")),
    )
    return ModelManifest(spec, crossAttentionShape(root.getJSONObject("model"), root.getJSONObject("windows")))
}

private fun audioSpec(audio: JSONObject): ModelAudioSpec {
    return ModelAudioSpec(
        sampleRate = audio.getInt("sample_rate"),
        hopLength = audio.getInt("hop_length"),
        fftSize = audio.getInt("fft_size"),
        melBands = audio.getInt("mel_bands"),
        framesPerSecond = audio.getInt("frames_per_second"),
        silenceValue = audio.getDouble("silence_value").toFloat(),
    )
}

private fun windowSpec(windows: JSONObject): ModelWindowSpec {
    return ModelWindowSpec(
        windowFrames = windows.getInt("window_frames"),
        marginFrames = windows.getInt("margin_frames"),
        encoderInputFrames = windows.getInt("encoder_input_frames"),
        maxSequenceTokens = windows.getInt("max_sequence_tokens"),
        promptBudgetTokens = windows.getInt("prompt_budget_tokens"),
    )
}

private fun tokenSpec(tokens: JSONObject): ModelTokenSpec {
    return ModelTokenSpec(
        bos = tokens.getInt("bos"),
        eos = tokens.getInt("eos"),
        sep = tokens.getInt("sep"),
        difficultyBase = tokens.getInt("difficulty_base"),
        difficultyBuckets = tokens.getInt("difficulty_buckets"),
        pastTimeBase = tokens.getInt("past_time_base"),
        timeBase = tokens.getInt("time_base"),
        tap = tokens.getInt("tap"),
        flick = tokens.getInt("flick"),
        hold = tokens.getInt("hold"),
        chain = tokens.getInt("chain"),
        xBase = tokens.getInt("x_base"),
        xBins = tokens.getInt("x_bins"),
        durationBase = tokens.getInt("duration_base"),
        durationStepFrames = tokens.getInt("duration_step_frames"),
        maxDurationSteps = tokens.getInt("max_duration_steps"),
    )
}

private fun onsetPeakSpec(onsetPeaks: JSONObject): OnsetPeakSpec {
    return OnsetPeakSpec(
        threshold = onsetPeaks.getDouble("threshold").toFloat(),
        minGapFrames = onsetPeaks.getInt("min_gap_frames"),
        floor = onsetPeaks.getDouble("floor").toFloat(),
        minNoteRateShare = onsetPeaks.getDouble("min_note_rate_share"),
        maxNoteRateShare = onsetPeaks.getDouble("max_note_rate_share"),
        noteSpacingShare = onsetPeaks.getDouble("note_spacing_share"),
        humanNoteRates = noteRatePoints(onsetPeaks.getJSONArray("human_note_rates")),
    )
}

/** Each entry is [star rating, notes per second]. */
private fun noteRatePoints(points: JSONArray): List<NoteRatePoint> {
    return (0 until points.length()).map { index ->
        val point = points.getJSONArray(index)
        NoteRatePoint(point.getDouble(0), point.getDouble(1))
    }
}

/** Manifest keys are the lower-case difficulty names. */
private fun difficultyStars(stars: JSONObject): Map<Difficulty, Double> {
    return Difficulty.entries.associateWith { difficulty -> stars.getDouble(difficulty.name.lowercase()) }
}

private fun crossAttentionShape(model: JSONObject, windows: JSONObject): CrossAttentionShape {
    val width = model.getInt("width")
    val heads = model.getInt("heads")
    return CrossAttentionShape(model.getInt("decoder_layers"), heads, windows.getInt("encoder_positions"), width / heads)
}
