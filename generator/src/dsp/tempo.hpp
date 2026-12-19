#pragma once

#include <optional>
#include <vector>

#include "synapse/generator.hpp"

namespace synapse {

// Returns no grid when the novelty curve carries no usable periodicity.
std::optional<BeatGrid> trackBeats(
    const std::vector<float>& novelty,
    double frameRate,
    double durationSec,
    const std::vector<Onset>& onsets);

}  // namespace synapse
