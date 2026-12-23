#pragma once

#include <vector>

#include "chart/pageGeometry.hpp"
#include "synapse/generator.hpp"

namespace synapse {

inline constexpr int TIME_BASE = 480;
inline constexpr int TICKS_PER_SLOT = TIME_BASE / SLOTS_PER_BEAT;

double secondsPerTick(double bpm);

// Chart ticks of the grid's first beat, where the first regular page starts.
int offsetTicksOf(const BeatGrid& grid);

// A bottom-to-top lead-in page up to the first beat, then pages of BEATS_PER_PAGE
// beats alternating direction until the end of the song.
std::vector<PageEntry> buildPageList(const BeatGrid& grid, double durationSec);

}  // namespace synapse
