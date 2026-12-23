#include "oboe_player.h"

#include <android/log.h>

#include <chrono>
#include <ctime>
#include <thread>
#include <utility>

namespace synapse {

namespace {

constexpr const char* LOG_TAG = "SynapseAudio";
constexpr int REOPEN_ATTEMPTS = 5;
constexpr std::chrono::milliseconds REOPEN_RETRY_DELAY(200);
constexpr int BURSTS_PER_BUFFER = 2;
constexpr double NANOSECONDS_PER_SECOND = 1e9;
constexpr double MAXIMUM_PLAUSIBLE_LATENCY_SECONDS = 1.0;

int64_t monotonicNanoseconds() {
    timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return static_cast<int64_t>(now.tv_sec) * 1000000000LL + now.tv_nsec;
}

const char* sharingModeName(oboe::SharingMode sharingMode) {
    if (sharingMode == oboe::SharingMode::Exclusive) {
        return "exclusive";
    }
    return "shared";
}

const char* performanceModeName(oboe::PerformanceMode performanceMode) {
    if (performanceMode == oboe::PerformanceMode::LowLatency) {
        return "low latency";
    }
    return "not low latency";
}

}  // namespace

class RenderCallback : public oboe::AudioStreamDataCallback {
public:
    explicit RenderCallback(TrackRenderer& renderer) : renderer_(renderer) {}

    void attachStream(oboe::AudioStream& stream) {
        latencyTuner_ = std::make_unique<oboe::LatencyTuner>(stream);
    }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* audioData,
                                          int32_t frameCount) override {
        renderer_.render(static_cast<float*>(audioData), frameCount);
        latencyTuner_->tune();
        return oboe::DataCallbackResult::Continue;
    }

private:
    TrackRenderer& renderer_;
    std::unique_ptr<oboe::LatencyTuner> latencyTuner_;
};

class DisconnectCallback : public oboe::AudioStreamErrorCallback {
public:
    explicit DisconnectCallback(std::weak_ptr<OboePlayer> player) : player_(std::move(player)) {}

    void onErrorAfterClose(oboe::AudioStream*, oboe::Result error) override {
        if (error != oboe::Result::ErrorDisconnected) {
            __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Stream failed: %s",
                                oboe::convertToText(error));
            return;
        }

        std::shared_ptr<OboePlayer> player = player_.lock();
        if (player != nullptr) {
            player->reopenAfterDisconnect();
        }
    }

private:
    std::weak_ptr<OboePlayer> player_;
};

OboePlayer::OboePlayer(std::vector<float> stereoFrames, int sourceSampleRate)
    : renderer_(std::move(stereoFrames), sourceSampleRate),
      renderCallback_(std::make_shared<RenderCallback>(renderer_)) {}

OboePlayer::~OboePlayer() {
    close();
}

TrackRenderer& OboePlayer::renderer() {
    return renderer_;
}

oboe::Result OboePlayer::openStream() {
    disconnectCallback_ = std::make_shared<DisconnectCallback>(weak_from_this());

    std::lock_guard<std::mutex> lifecycleLock(lifecycleMutex_);
    return openAndStartStream();
}

void OboePlayer::close() {
    std::lock_guard<std::mutex> lifecycleLock(lifecycleMutex_);
    closed_ = true;

    std::shared_ptr<oboe::AudioStream> stream = currentStream();
    setCurrentStream(nullptr);
    if (stream != nullptr) {
        stream->close();
    }
}

oboe::Result OboePlayer::openAndStartStream() {
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setChannelConversionAllowed(true)
        ->setUsage(oboe::Usage::Game)
        ->setContentType(oboe::ContentType::Music)
        ->setDataCallback(renderCallback_)
        ->setErrorCallback(disconnectCallback_);

    std::shared_ptr<oboe::AudioStream> stream;
    const oboe::Result openResult = builder.openStream(stream);
    if (openResult != oboe::Result::OK) {
        return openResult;
    }

    stream->setBufferSizeInFrames(stream->getFramesPerBurst() * BURSTS_PER_BUFFER);
    renderer_.prepareForStream(stream->getSampleRate());
    renderCallback_->attachStream(*stream);
    lastOutputLatencySeconds_.store(static_cast<double>(stream->getBufferSizeInFrames()) /
                                    stream->getSampleRate());

    const oboe::Result startResult = stream->requestStart();
    if (startResult != oboe::Result::OK) {
        stream->close();
        return startResult;
    }

    setCurrentStream(stream);
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG,
                        "Stream open: %d Hz, burst %d frames, buffer %d frames, %s, %s",
                        stream->getSampleRate(), stream->getFramesPerBurst(),
                        stream->getBufferSizeInFrames(),
                        sharingModeName(stream->getSharingMode()),
                        performanceModeName(stream->getPerformanceMode()));
    return oboe::Result::OK;
}

void OboePlayer::reopenAfterDisconnect() {
    for (int attempt = 0; attempt < REOPEN_ATTEMPTS; attempt++) {
        std::unique_lock<std::mutex> lifecycleLock(lifecycleMutex_);
        if (closed_) {
            return;
        }

        setCurrentStream(nullptr);
        const oboe::Result result = openAndStartStream();
        if (result == oboe::Result::OK) {
            return;
        }

        lifecycleLock.unlock();
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "Reopen attempt %d failed: %s", attempt + 1,
                            oboe::convertToText(result));
        std::this_thread::sleep_for(REOPEN_RETRY_DELAY);
    }
}

std::shared_ptr<oboe::AudioStream> OboePlayer::currentStream() {
    std::lock_guard<std::mutex> streamLock(streamMutex_);
    return stream_;
}

void OboePlayer::setCurrentStream(std::shared_ptr<oboe::AudioStream> stream) {
    std::lock_guard<std::mutex> streamLock(streamMutex_);
    stream_ = std::move(stream);
}

PlaybackClock OboePlayer::readClock() {
    const ClockState state = renderer_.clockState();
    const std::shared_ptr<oboe::AudioStream> stream = currentStream();

    PlaybackClock clock;
    clock.renderedPositionSeconds =
        state.sourcePositionFrames / static_cast<double>(renderer_.sourceSampleRate());
    clock.outputLatencySeconds = estimateOutputLatencySeconds(stream, state.framesWritten);
    return clock;
}

// The newest written frame leaves the speakers at the stream's presentation
// time for that frame; the latency is how far that lies ahead of now.
double OboePlayer::estimateOutputLatencySeconds(const std::shared_ptr<oboe::AudioStream>& stream,
                                                int64_t framesWritten) {
    if (stream == nullptr) {
        return lastOutputLatencySeconds_.load();
    }

    const oboe::ResultWithValue<oboe::FrameTimestamp> timestamp =
        stream->getTimestamp(CLOCK_MONOTONIC);
    if (!timestamp) {
        return lastOutputLatencySeconds_.load();
    }

    const double secondsPerFrame = 1.0 / stream->getSampleRate();
    const double framesAhead = static_cast<double>(framesWritten - timestamp.value().position);
    const double presentationNanoseconds =
        static_cast<double>(timestamp.value().timestamp) + framesAhead * secondsPerFrame * NANOSECONDS_PER_SECOND;
    const double latencySeconds =
        (presentationNanoseconds - static_cast<double>(monotonicNanoseconds())) / NANOSECONDS_PER_SECOND;

    if (latencySeconds < 0.0 || latencySeconds > MAXIMUM_PLAUSIBLE_LATENCY_SECONDS) {
        return lastOutputLatencySeconds_.load();
    }

    lastOutputLatencySeconds_.store(latencySeconds);
    return latencySeconds;
}

}  // namespace synapse
