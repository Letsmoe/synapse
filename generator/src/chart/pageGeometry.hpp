#pragma once

#include "chart/select.hpp"

namespace synapse {

inline constexpr int BEATS_PER_PAGE = 4;
inline constexpr int SLOTS_PER_PAGE = SLOTS_PER_BEAT * BEATS_PER_PAGE;

// The page a slot is on; slots before the first beat are on negative pages.
int pageOfSlot(int slot);

// Where the scan line stands when it reaches a slot: 0 is the top edge of the
// playfield, 1 the bottom. Notes are static and the beam sweeps, so this is
// also where the note is drawn, and two notes sharing a y are drawn on top of
// each other however far apart in time they are.
//
// Pages alternate direction, which means the beam folds back at every page
// boundary. Time is therefore not a proxy for distance up the screen: two
// notes either side of a fold are seconds apart and at the very same height.
double scanYAt(int slot);

struct ScanYRange {
    double from;
    double to;
};

// The band of playfield a note covers; a hold tail may run through a fold.
ScanYRange scanYRange(int fromSlot, int toSlot);

// Distance between two bands, zero once they touch.
double scanYGap(const ScanYRange& first, const ScanYRange& second);

}  // namespace synapse
