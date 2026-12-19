#pragma once

#include <array>
#include <vector>

#include "synapse/generator.hpp"

namespace synapse {

// Denominators a beat may be divided by, tried coarsest first.
inline constexpr std::array<int, 4> SUBDIVISIONS = {1, 2, 3, 4};

// Locks onsets to the beat grid and drops the ones that fit no grid position.
// One voice can only play one note per grid position, so the loudest hit wins.
// Output is ordered by beat position.
std::vector<GridOnset> quantizeOnsets(const std::vector<Onset>& onsets, const BeatGrid& grid);

}  // namespace synapse
