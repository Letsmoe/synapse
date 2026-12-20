#pragma once

#include <vector>

#include "dsp/spectrogram.hpp"
#include "synapse/generator.hpp"

namespace synapse {

// Sustained layers entering the mix, strongest first kept, in start order.
std::vector<Swell> findSwells(const Spectrogram& spectrogram, const BeatGrid& grid);

}  // namespace synapse
