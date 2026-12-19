#pragma once

#include <vector>

#include "dsp/spectrogram.hpp"
#include "synapse/generator.hpp"

namespace synapse {

struct OnsetDetection {
    std::vector<Onset> onsets;
    // Combined novelty curve, the input the tempo tracker works from.
    std::vector<float> novelty;
    double frameRate;
};

OnsetDetection detectOnsets(const Spectrogram& spectrogram);

}  // namespace synapse
