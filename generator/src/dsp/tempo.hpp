#pragma once

#include <optional>
#include <vector>

#include "synapse/generator.hpp"

namespace synapse {

// Returns no grid when the novelty curve carries no usable periodicity. The
// downbeat is left at 0 for the caller to find, since it needs the spectrogram.
std::optional<BeatGrid> trackBeats(const std::vector<float>& novelty, double frameRate, double durationSec);

}  // namespace synapse
