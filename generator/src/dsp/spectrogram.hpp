#pragma once

#include <vector>

namespace synapse {

// Log-magnitude spectrogram on a log-frequency band scale. Rows are frames,
// columns are bands, stored flat because a four minute track produces tens of
// thousands of frames.
struct Spectrogram {
    std::vector<float> data;
    int frameCount;
    int bandCount;
    std::vector<float> bandCenterHz;
    double frameRate;
};

inline float bandValue(const Spectrogram& spectrogram, int frame, int band) {
    return spectrogram.data[frame * spectrogram.bandCount + band];
}

Spectrogram computeSpectrogram(const std::vector<float>& mono, double sampleRate);

}  // namespace synapse
