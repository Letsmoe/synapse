#pragma once

#include <vector>

#include "synapse/generator.hpp"

namespace synapse {

// Every grid position is a whole number of twelfths, the common denominator of 1/3 and 1/4.
inline constexpr int SLOTS_PER_BEAT = 12;

inline constexpr int TIME_BASE = 480;
inline constexpr int TICKS_PER_SLOT = TIME_BASE / SLOTS_PER_BEAT;

// A page spans a bar. Fast songs turn the page every half bar instead, so the
// scan line keeps pace with the music rather than crawling through a bar.
inline constexpr int BAR_PAGE_BEATS = 4;
inline constexpr int HALF_BAR_PAGE_BEATS = 2;

int beatsPerPageFor(double bpm);

struct PageStretch {
    int fromSlot;
    // The index of the stretch's first page.
    int firstPage;
    int slotsPerPage;
};

// Where the scan line turns, in slots from the first beat. Regular pages start
// on the earliest bar or half-bar line a page of their length turns on, so
// every turn lands on one. Before it a lead-in page runs bottom to top from the
// start of the track, at whatever speed reaches the top exactly on that line.
struct PageTurns {
    // The start of the track: zero, or before the first beat.
    double leadInSlot;
    // Where the first regular page starts.
    int firstPageSlot;
    // Runs of pages of one length, in order; the first starts at firstPageSlot.
    std::vector<PageStretch> stretches;
};

// From fromBeat on, pages last beatsPerPage beats.
struct PageSpeed {
    int fromBeat;
    int beatsPerPage;
};

// The beat grid a chart is laid out on, with the pages the scan line turns on.
struct PagedGrid : BeatGrid {
    PageTurns turns;
};

PageTurns pageTurnsOf(const BeatGrid& grid);

// Pages at each speed from its beat on. The first speed sets the first page;
// each later one takes over on the first bar line at or after its beat, which
// pages of every length turn on.
PageTurns pageTurnsWith(const BeatGrid& grid, const std::vector<PageSpeed>& speeds);

// The first bar line at or after a beat.
int barLineFrom(int beat, const BeatGrid& grid);

// The lead-in counts as page -1, which like every odd page runs upwards.
int pageOfSlot(int slot, const PageTurns& turns);

// How long the page a slot falls on lasts; the lead-in counts as a page of the first length.
int slotsPerPageAt(int slot, const PageTurns& turns);

// The scan line runs top to bottom on even pages, bottom to top on odd ones and the lead-in.
int scanDirectionOf(int page);

// Consecutive slots grouped by the page they fall on.
std::vector<std::vector<int>> slotsByPage(const std::vector<int>& slots, const PageTurns& turns);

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
