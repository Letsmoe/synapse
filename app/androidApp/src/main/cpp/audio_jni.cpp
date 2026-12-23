#include <jni.h>

#include <algorithm>
#include <memory>
#include <vector>

#include "oboe_player.h"

// Bound to com.letsmoe.synapse.audio.NativeAudioBridge. A handle is the
// address of a heap-allocated shared_ptr<OboePlayer>.

namespace {

using PlayerPointer = std::shared_ptr<synapse::OboePlayer>;

constexpr size_t COPY_CHUNK_FRAMES = 1 << 16;
constexpr int CLOCK_VALUE_COUNT = 2;

PlayerPointer& playerFrom(jlong handle) {
    return *reinterpret_cast<PlayerPointer*>(handle);
}

void throwIllegalState(JNIEnv* env, const char* message) {
    jclass exceptionClass = env->FindClass("java/lang/IllegalStateException");
    env->ThrowNew(exceptionClass, message);
}

// Copies the Java samples into stereo frames without a second full-size buffer.
std::vector<float> readStereoFrames(JNIEnv* env, jfloatArray samples, jint channelCount,
                                    size_t frameCount) {
    std::vector<float> stereoFrames(frameCount * 2);
    std::vector<float> chunk(COPY_CHUNK_FRAMES * channelCount);

    for (size_t firstFrame = 0; firstFrame < frameCount; firstFrame += COPY_CHUNK_FRAMES) {
        const size_t chunkFrames = std::min(COPY_CHUNK_FRAMES, frameCount - firstFrame);
        env->GetFloatArrayRegion(samples, static_cast<jsize>(firstFrame * channelCount),
                                 static_cast<jsize>(chunkFrames * channelCount), chunk.data());
        synapse::convertToStereo(chunk.data(), chunkFrames, channelCount,
                                 stereoFrames.data() + firstFrame * 2);
    }

    return stereoFrames;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativeCreate(
    JNIEnv* env, jobject, jfloatArray samples, jint channelCount, jint sampleRate, jint frameCountValue) {
    const size_t frameCount = static_cast<size_t>(frameCountValue);
    if (frameCount == 0) {
        throwIllegalState(env, "Cannot play an empty track");
        return 0;
    }

    auto player = std::make_shared<synapse::OboePlayer>(
        readStereoFrames(env, samples, channelCount, frameCount), sampleRate);

    const oboe::Result result = player->openStream();
    if (result != oboe::Result::OK) {
        throwIllegalState(env, oboe::convertToText(result));
        return 0;
    }

    return reinterpret_cast<jlong>(new PlayerPointer(std::move(player)));
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativeRelease(
    JNIEnv*, jobject, jlong handle) {
    PlayerPointer* pointer = reinterpret_cast<PlayerPointer*>(handle);
    (*pointer)->close();
    delete pointer;
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativePlay(
    JNIEnv*, jobject, jlong handle) {
    playerFrom(handle)->renderer().play();
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativePause(
    JNIEnv*, jobject, jlong handle) {
    playerFrom(handle)->renderer().pause();
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativeResume(
    JNIEnv*, jobject, jlong handle) {
    playerFrom(handle)->renderer().resume();
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativeStop(
    JNIEnv*, jobject, jlong handle) {
    playerFrom(handle)->renderer().stop();
}

JNIEXPORT void JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativeSetVolume(
    JNIEnv*, jobject, jlong handle, jfloat volume) {
    playerFrom(handle)->renderer().setVolume(volume);
}

JNIEXPORT jboolean JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativeIsPlaying(
    JNIEnv*, jobject, jlong handle) {
    return playerFrom(handle)->renderer().isPlaying();
}

// Writes {renderedPositionSeconds, outputLatencySeconds} into [clockValues].
JNIEXPORT void JNICALL Java_com_letsmoe_synapse_audio_NativeAudioBridge_nativeReadClock(
    JNIEnv* env, jobject, jlong handle, jdoubleArray clockValues) {
    const synapse::PlaybackClock clock = playerFrom(handle)->readClock();
    const jdouble values[CLOCK_VALUE_COUNT] = {clock.renderedPositionSeconds,
                                               clock.outputLatencySeconds};

    env->SetDoubleArrayRegion(clockValues, 0, CLOCK_VALUE_COUNT, values);
}

}  // extern "C"
