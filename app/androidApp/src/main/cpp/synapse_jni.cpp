#include <jni.h>

#include <vector>

#include "synapse/generator_c.h"

// Bound to com.letsmoe.synapse.chart.NativeChartBridge. Charts cross the
// boundary as flat primitive arrays that the Kotlin side reassembles.

namespace {

constexpr int INTS_PER_NOTE = 5;
constexpr int INTS_PER_PAGE = 3;
constexpr int HEADER_VALUE_COUNT = 4;

void throwIllegalState(JNIEnv* env, SynapseStatus status) {
    jclass exceptionClass = env->FindClass("java/lang/IllegalStateException");
    env->ThrowNew(exceptionClass, synapse_status_message(status));
}

jintArray toIntArray(JNIEnv* env, const std::vector<jint>& values) {
    jintArray array = env->NewIntArray(static_cast<jsize>(values.size()));
    if (array == nullptr) {
        return nullptr;
    }

    env->SetIntArrayRegion(array, 0, static_cast<jsize>(values.size()), values.data());
    return array;
}

jdoubleArray toDoubleArray(JNIEnv* env, const std::vector<jdouble>& values) {
    jdoubleArray array = env->NewDoubleArray(static_cast<jsize>(values.size()));
    if (array == nullptr) {
        return nullptr;
    }

    env->SetDoubleArrayRegion(array, 0, static_cast<jsize>(values.size()), values.data());
    return array;
}

const SynapseChart* chartFrom(jlong chartPointer) {
    return reinterpret_cast<const SynapseChart*>(chartPointer);
}

std::vector<jdouble> copyDoubles(JNIEnv* env, jdoubleArray array) {
    std::vector<jdouble> values(static_cast<size_t>(env->GetArrayLength(array)));
    env->GetDoubleArrayRegion(array, 0, static_cast<jsize>(values.size()), values.data());
    return values;
}

std::vector<jint> copyInts(JNIEnv* env, jintArray array) {
    std::vector<jint> values(static_cast<size_t>(env->GetArrayLength(array)));
    env->GetIntArrayRegion(array, 0, static_cast<jsize>(values.size()), values.data());
    return values;
}

// Chains' path x values are packed in note order; pathCounts says how many belong to each note.
std::vector<SynapseModelNote> modelNotes(
    const std::vector<jdouble>& times,
    const std::vector<jint>& types,
    const std::vector<jdouble>& xs,
    const std::vector<jdouble>& durations,
    const std::vector<jint>& pathCounts,
    const std::vector<jdouble>& pathXs) {
    std::vector<SynapseModelNote> notes(times.size());
    size_t pathOffset = 0;

    for (size_t index = 0; index < notes.size(); index++) {
        const double* path = nullptr;
        if (pathCounts[index] > 0) {
            path = pathXs.data() + pathOffset;
        }
        notes[index] = SynapseModelNote{times[index], types[index], xs[index], durations[index], path, pathCounts[index]};
        pathOffset += static_cast<size_t>(pathCounts[index]);
    }

    return notes;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeAnalyze(
    JNIEnv* env, jobject, jfloatArray monoSamples, jdouble sampleRate) {
    const jsize sampleCount = env->GetArrayLength(monoSamples);
    jfloat* samples = env->GetFloatArrayElements(monoSamples, nullptr);
    if (samples == nullptr) {
        return 0;
    }

    SynapseAnalysis* analysis = nullptr;
    const SynapseStatus status =
        synapse_analyze(samples, static_cast<size_t>(sampleCount), sampleRate, &analysis);
    env->ReleaseFloatArrayElements(monoSamples, samples, JNI_ABORT);

    if (status != SYNAPSE_STATUS_OK) {
        throwIllegalState(env, status);
        return 0;
    }

    return reinterpret_cast<jlong>(analysis);
}

JNIEXPORT jlong JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeBuildChart(
    JNIEnv* env, jobject, jlong analysisPointer, jint difficultyOrdinal) {
    SynapseChart* chart = nullptr;
    const SynapseStatus status = synapse_build_chart(
        reinterpret_cast<const SynapseAnalysis*>(analysisPointer),
        static_cast<SynapseDifficulty>(difficultyOrdinal),
        &chart);

    if (status != SYNAPSE_STATUS_OK) {
        throwIllegalState(env, status);
        return 0;
    }

    return reinterpret_cast<jlong>(chart);
}

JNIEXPORT jlong JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeBuildChartFromNotes(
    JNIEnv* env, jobject, jdoubleArray timesSec, jintArray types, jdoubleArray xs, jdoubleArray durationsSec,
    jintArray pathCounts, jdoubleArray pathXs, jdouble songDurationSec) {
    const std::vector<jdouble> timeValues = copyDoubles(env, timesSec);
    const std::vector<jint> typeValues = copyInts(env, types);
    const std::vector<jdouble> xValues = copyDoubles(env, xs);
    const std::vector<jdouble> durationValues = copyDoubles(env, durationsSec);
    const std::vector<jint> pathCountValues = copyInts(env, pathCounts);
    const std::vector<jdouble> pathXValues = copyDoubles(env, pathXs);
    const std::vector<SynapseModelNote> notes =
        modelNotes(timeValues, typeValues, xValues, durationValues, pathCountValues, pathXValues);

    SynapseChart* chart = nullptr;
    const SynapseStatus status =
        synapse_build_chart_from_notes(notes.data(), notes.size(), songDurationSec, &chart);

    if (status != SYNAPSE_STATUS_OK) {
        throwIllegalState(env, status);
        return 0;
    }

    return reinterpret_cast<jlong>(chart);
}

JNIEXPORT jdoubleArray JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeChartHeader(
    JNIEnv* env, jobject, jlong chartPointer) {
    const SynapseChart* chart = chartFrom(chartPointer);
    std::vector<jdouble> header(HEADER_VALUE_COUNT);

    header[0] = chart->bpm;
    header[1] = chart->time_base;
    header[2] = chart->length;
    header[3] = chart->start_offset_time;

    return toDoubleArray(env, header);
}

JNIEXPORT jintArray JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeChartNoteInts(
    JNIEnv* env, jobject, jlong chartPointer) {
    const SynapseChart* chart = chartFrom(chartPointer);
    std::vector<jint> values;
    values.reserve(static_cast<size_t>(chart->note_count) * INTS_PER_NOTE);

    for (int32_t index = 0; index < chart->note_count; index++) {
        const SynapseNote& note = chart->notes[index];

        values.insert(values.end(), {note.id, note.type, note.tick, note.duration, note.node_count});
    }

    return toIntArray(env, values);
}

JNIEXPORT jdoubleArray JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeChartNoteXs(
    JNIEnv* env, jobject, jlong chartPointer) {
    const SynapseChart* chart = chartFrom(chartPointer);
    std::vector<jdouble> values;
    values.reserve(static_cast<size_t>(chart->note_count));

    for (int32_t index = 0; index < chart->note_count; index++) {
        values.push_back(chart->notes[index].x);
    }

    return toDoubleArray(env, values);
}

JNIEXPORT jintArray JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeChartNodeInts(
    JNIEnv* env, jobject, jlong chartPointer) {
    const SynapseChart* chart = chartFrom(chartPointer);
    std::vector<jint> values;

    for (int32_t noteIndex = 0; noteIndex < chart->note_count; noteIndex++) {
        const SynapseNote& note = chart->notes[noteIndex];

        for (int32_t nodeIndex = 0; nodeIndex < note.node_count; nodeIndex++) {
            values.insert(values.end(), {note.nodes[nodeIndex].tick, note.nodes[nodeIndex].duration});
        }
    }

    return toIntArray(env, values);
}

JNIEXPORT jdoubleArray JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeChartNodeXs(
    JNIEnv* env, jobject, jlong chartPointer) {
    const SynapseChart* chart = chartFrom(chartPointer);
    std::vector<jdouble> values;

    for (int32_t noteIndex = 0; noteIndex < chart->note_count; noteIndex++) {
        const SynapseNote& note = chart->notes[noteIndex];

        for (int32_t nodeIndex = 0; nodeIndex < note.node_count; nodeIndex++) {
            values.push_back(note.nodes[nodeIndex].x);
        }
    }

    return toDoubleArray(env, values);
}

JNIEXPORT jintArray JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeChartPageInts(
    JNIEnv* env, jobject, jlong chartPointer) {
    const SynapseChart* chart = chartFrom(chartPointer);
    std::vector<jint> values;
    values.reserve(static_cast<size_t>(chart->page_count) * INTS_PER_PAGE);

    for (int32_t index = 0; index < chart->page_count; index++) {
        const SynapsePage& page = chart->pages[index];

        values.insert(values.end(), {page.start_tick, page.end_tick, page.scan_line_direction});
    }

    return toIntArray(env, values);
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeFreeAnalysis(
    JNIEnv*, jobject, jlong analysisPointer) {
    synapse_analysis_free(reinterpret_cast<SynapseAnalysis*>(analysisPointer));
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_chart_NativeChartBridge_nativeFreeChart(
    JNIEnv*, jobject, jlong chartPointer) {
    synapse_chart_free(reinterpret_cast<SynapseChart*>(chartPointer));
}

}  // extern "C"
