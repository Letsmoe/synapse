#pragma once

#include <oboe/Oboe.h>

#include <atomic>
#include <memory>
#include <mutex>
#include <vector>

#include "track_renderer.h"

namespace synapse {

struct PlaybackClock {
    double renderedPositionSeconds;
    double outputLatencySeconds;
};

class RenderCallback;
class DisconnectCallback;

// Plays one track through a low-latency Oboe output stream and reopens the
// stream when its device disconnects. Create with std::make_shared: the
// disconnect handler holds a weak reference to the player.
class OboePlayer : public std::enable_shared_from_this<OboePlayer> {
public:
    OboePlayer(std::vector<float> stereoFrames, int sourceSampleRate);
    ~OboePlayer();

    oboe::Result openStream();
    void close();

    TrackRenderer& renderer();
    PlaybackClock readClock();

private:
    friend class DisconnectCallback;

    void reopenAfterDisconnect();
    oboe::Result openAndStartStream();
    std::shared_ptr<oboe::AudioStream> currentStream();
    void setCurrentStream(std::shared_ptr<oboe::AudioStream> stream);
    double estimateOutputLatencySeconds(const std::shared_ptr<oboe::AudioStream>& stream,
                                        int64_t framesWritten);

    TrackRenderer renderer_;
    std::shared_ptr<RenderCallback> renderCallback_;
    std::shared_ptr<DisconnectCallback> disconnectCallback_;

    // Serializes opening, closing and reopening; never taken on the clock path.
    std::mutex lifecycleMutex_;
    bool closed_ = false;

    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> stream_;

    std::atomic<double> lastOutputLatencySeconds_{0.0};
};

}  // namespace synapse
