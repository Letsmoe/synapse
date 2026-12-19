#pragma once

#include "chart/select.hpp"
#include "synapse/generator.hpp"

namespace synapse {

inline constexpr int TIME_BASE = 480;
inline constexpr int TICKS_PER_SLOT = TIME_BASE / SLOTS_PER_BEAT;

// A bar, or half a bar for fast songs.
int beatsPerPageFor(double bpm);

// Where the scan line turns, in slots from the first beat. Regular pages start
// on the earliest bar or half-bar line a page of their length turns on, so
// every turn lands on one. Before it a lead-in page runs bottom to top from the
// start of the track, at whatever speed reaches the top exactly on that line.
struct PageTurns {
    // The start of the track: zero, or before the first beat.
    double leadInSlot;
    // Where the first regular page starts.
    int firstPageSlot;
    int slotsPerPage;
};

PageTurns pageTurnsOf(const BeatGrid& grid);

// Ticks count from the start of the track, slots from the first beat.
int offsetTicksOf(const BeatGrid& grid);

double secondsPerTick(double bpm);

// Where the scan line stands when it reaches a slot: 0 is the top edge of the
// playfield, 1 the bottom. Notes are static and the beam sweeps, so this is
// also where the note is drawn, and two notes sharing a y are drawn on top of
// each other however far apart in time they are.
//
// Pages alternate direction, which means the beam folds back at every page
// boundary. Time is therefore not a proxy for distance up the screen: two
// notes either side of a fold are seconds apart and at the very same height.
double scanYAt(int slot, const PageTurns& turns);

struct ScanYRange {
    double from;
    double to;
};

// The band of playfield a note covers; a hold tail may run through a fold.
ScanYRange scanYRange(int fromSlot, int toSlot, const PageTurns& turns);

// Distance between two bands, zero once they touch.
double scanYGap(const ScanYRange& first, const ScanYRange& second);

}  // namespace synapse
