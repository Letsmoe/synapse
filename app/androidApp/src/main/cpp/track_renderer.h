#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <vector>

#include "clock_snapshot.h"

namespace synapse {

// Writes interleaved stereo frames from an in-memory track, resampling on the
// fly when the output rate differs from the track rate. render() is the only
// real-time entry point; every other method may be called from any thread.
class TrackRenderer {
public:
    TrackRenderer(std::vector<float> stereoFrames, int sourceSampleRate);

    // Must not be called while render() can run.
    void prepareForStream(int outputSampleRate);

    void render(float* output, int32_t frameCount);

    // Rewinds to the start and plays at full gain.
    void play();
    void pause();
    void resume();
    // Fades out, then rewinds.
    void stop();
    void setVolume(float volume);

    bool isPlaying() const;
    int sourceSampleRate() const;
    int64_t sourceFrameCount() const;
    ClockState clockState() const;

private:
    float interpolate(double position, int channel) const;
    float frameValue(int64_t frameIndex, int channel) const;
    void applyRequests();
    void renderFrame(float* output);
    void advanceGain();

    std::vector<float> stereoFrames_;
    int sourceSampleRate_;
    int64_t sourceFrameCount_;

    double sourceFramesPerOutputFrame_ = 1.0;
    float gainStepPerFrame_ = 1.0f;

    // Audio thread state.
    double position_ = 0.0;
    float gain_ = 0.0f;
    int64_t framesWritten_ = 0;

    std::atomic<bool> playing_{false};
    std::atomic<bool> restartRequested_{false};
    std::atomic<bool> rewindWhenSilent_{false};
    std::atomic<float> volume_{1.0f};

    ClockSnapshot clockSnapshot_;
};

// Reads [frameCount] interleaved frames of [channelCount] channels and writes
// them as stereo: mono is duplicated and channels beyond the second dropped.
void convertToStereo(const float* interleaved, size_t frameCount, int channelCount, float* stereo);

}  // namespace synapse
