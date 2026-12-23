#include "track_renderer.h"

#include <algorithm>
#include <utility>

namespace synapse {

namespace {

constexpr double GAIN_RAMP_SECONDS = 0.005;
constexpr int STEREO_CHANNELS = 2;

// Catmull-Rom spline through the four neighbouring samples.
float catmullRom(float before, float current, float next, float after, float fraction) {
    const float slope = next - before;
    const float curvature = 2.0f * before - 5.0f * current + 4.0f * next - after;
    const float jerk = 3.0f * (current - next) + after - before;
    return current + 0.5f * fraction * (slope + fraction * (curvature + fraction * jerk));
}

}  // namespace

void convertToStereo(const float* interleaved, size_t frameCount, int channelCount, float* stereo) {
    for (size_t frameIndex = 0; frameIndex < frameCount; frameIndex++) {
        const float* frame = interleaved + frameIndex * channelCount;
        const int rightChannel = std::min(1, channelCount - 1);

        stereo[frameIndex * STEREO_CHANNELS] = frame[0];
        stereo[frameIndex * STEREO_CHANNELS + 1] = frame[rightChannel];
    }
}

TrackRenderer::TrackRenderer(std::vector<float> stereoFrames, int sourceSampleRate)
    : stereoFrames_(std::move(stereoFrames)),
      sourceSampleRate_(sourceSampleRate),
      sourceFrameCount_(static_cast<int64_t>(stereoFrames_.size() / STEREO_CHANNELS)) {
    prepareForStream(sourceSampleRate);
}

void TrackRenderer::prepareForStream(int outputSampleRate) {
    sourceFramesPerOutputFrame_ = static_cast<double>(sourceSampleRate_) / outputSampleRate;
    gainStepPerFrame_ = static_cast<float>(1.0 / (GAIN_RAMP_SECONDS * outputSampleRate));
    framesWritten_ = 0;
    gain_ = 0.0f;
    clockSnapshot_.publish({0, position_});
}

void TrackRenderer::play() {
    restartRequested_.store(true);
}

void TrackRenderer::pause() {
    playing_.store(false);
}

void TrackRenderer::resume() {
    playing_.store(true);
}

void TrackRenderer::stop() {
    rewindWhenSilent_.store(true);
    playing_.store(false);
}

void TrackRenderer::setVolume(float volume) {
    volume_.store(volume);
}

bool TrackRenderer::isPlaying() const {
    return playing_.load() || restartRequested_.load();
}

int TrackRenderer::sourceSampleRate() const {
    return sourceSampleRate_;
}

int64_t TrackRenderer::sourceFrameCount() const {
    return sourceFrameCount_;
}

ClockState TrackRenderer::clockState() const {
    return clockSnapshot_.read();
}

void TrackRenderer::render(float* output, int32_t frameCount) {
    applyRequests();

    for (int32_t frameIndex = 0; frameIndex < frameCount; frameIndex++) {
        renderFrame(output + frameIndex * STEREO_CHANNELS);
    }

    framesWritten_ += frameCount;
    clockSnapshot_.publish({framesWritten_, position_});
}

void TrackRenderer::applyRequests() {
    if (restartRequested_.exchange(false)) {
        position_ = 0.0;
        gain_ = volume_.load();
        rewindWhenSilent_.store(false);
        playing_.store(true);
    }

    const bool silent = !playing_.load() && gain_ == 0.0f;
    if (silent && rewindWhenSilent_.exchange(false)) {
        position_ = 0.0;
    }
}

void TrackRenderer::renderFrame(float* output) {
    advanceGain();

    const bool audible = gain_ > 0.0f;
    const bool hasAudio = position_ < static_cast<double>(sourceFrameCount_);
    if (!audible || !hasAudio) {
        output[0] = 0.0f;
        output[1] = 0.0f;
        return;
    }

    output[0] = interpolate(position_, 0) * gain_;
    output[1] = interpolate(position_, 1) * gain_;
    position_ += sourceFramesPerOutputFrame_;

    if (position_ >= static_cast<double>(sourceFrameCount_)) {
        playing_.store(false);
    }
}

void TrackRenderer::advanceGain() {
    const float target = playing_.load() ? volume_.load() : 0.0f;

    if (gain_ < target) {
        gain_ = std::min(gain_ + gainStepPerFrame_, target);
    } else if (gain_ > target) {
        gain_ = std::max(gain_ - gainStepPerFrame_, target);
    }
}

float TrackRenderer::interpolate(double position, int channel) const {
    const int64_t frameIndex = static_cast<int64_t>(position);
    const float fraction = static_cast<float>(position - static_cast<double>(frameIndex));
    if (fraction == 0.0f) {
        return frameValue(frameIndex, channel);
    }

    return catmullRom(
        frameValue(frameIndex - 1, channel),
        frameValue(frameIndex, channel),
        frameValue(frameIndex + 1, channel),
        frameValue(frameIndex + 2, channel),
        fraction);
}

float TrackRenderer::frameValue(int64_t frameIndex, int channel) const {
    const int64_t clampedIndex = std::clamp<int64_t>(frameIndex, 0, sourceFrameCount_ - 1);
    return stereoFrames_[static_cast<size_t>(clampedIndex) * STEREO_CHANNELS + channel];
}

}  // namespace synapse
