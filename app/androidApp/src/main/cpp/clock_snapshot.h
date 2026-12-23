#pragma once

#include <atomic>
#include <cstdint>

namespace synapse {

struct ClockState {
    int64_t framesWritten = 0;
    double sourcePositionFrames = 0.0;
};

// Single-writer seqlock: the audio callback publishes without blocking and
// any thread reads a consistent pair.
class ClockSnapshot {
public:
    void publish(const ClockState& state) {
        const uint32_t current = sequence_.load(std::memory_order_relaxed);
        sequence_.store(current + 1, std::memory_order_relaxed);
        std::atomic_thread_fence(std::memory_order_release);
        framesWritten_.store(state.framesWritten, std::memory_order_relaxed);
        sourcePositionFrames_.store(state.sourcePositionFrames, std::memory_order_relaxed);
        sequence_.store(current + 2, std::memory_order_release);
    }

    ClockState read() const {
        while (true) {
            const uint32_t before = sequence_.load(std::memory_order_acquire);
            ClockState state;
            state.framesWritten = framesWritten_.load(std::memory_order_relaxed);
            state.sourcePositionFrames = sourcePositionFrames_.load(std::memory_order_relaxed);
            std::atomic_thread_fence(std::memory_order_acquire);
            const uint32_t after = sequence_.load(std::memory_order_relaxed);
            if (before == after && (before % 2) == 0) {
                return state;
            }
        }
    }

private:
    std::atomic<uint32_t> sequence_{0};
    std::atomic<int64_t> framesWritten_{0};
    std::atomic<double> sourcePositionFrames_{0.0};
};

}  // namespace synapse
