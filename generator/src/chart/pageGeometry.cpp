#include "chart/pageGeometry.hpp"

#include <algorithm>
#include <cmath>
#include <vector>

#include "chart/mathHelpers.hpp"

namespace synapse {

namespace {

// A page spans a bar. Fast songs turn the page every half bar instead, so the
// scan line keeps pace with the music rather than crawling through a bar.
constexpr int BAR_PAGE_BEATS = 4;
constexpr int HALF_BAR_PAGE_BEATS = 2;
constexpr double HALF_BAR_PAGES_ABOVE_BPM = 150;

// The lead-in counts as page -1, which like every odd page runs upwards.
int pageOfSlot(int slot, const PageTurns& turns) {
    if (slot < turns.firstPageSlot) {
        return -1;
    }

    return static_cast<int>(std::floor(static_cast<double>(slot - turns.firstPageSlot) / turns.slotsPerPage));
}

bool runsDownward(int page) {
    return detail::positiveModulo(page, 2) == 0;
}

// The extremes a span reaches are the fold points it passes, and a fold is
// always an edge of the playfield.
std::vector<double> foldEdgesBetween(int fromSlot, int toSlot, const PageTurns& turns) {
    const int firstPage = pageOfSlot(fromSlot, turns);
    const int lastPage = pageOfSlot(toSlot, turns);

    if (lastPage <= firstPage) {
        return {};
    }

    if (lastPage - firstPage > 1) {
        return {0, 1};
    }

    if (runsDownward(firstPage)) {
        return {1};
    }

    return {0};
}

}  // namespace

int beatsPerPageFor(double bpm) {
    if (bpm > HALF_BAR_PAGES_ABOVE_BPM) {
        return HALF_BAR_PAGE_BEATS;
    }

    return BAR_PAGE_BEATS;
}

PageTurns pageTurnsOf(const BeatGrid& grid) {
    const int beatsPerPage = beatsPerPageFor(grid.bpm);

    return PageTurns{
        .leadInSlot = -static_cast<double>(offsetTicksOf(grid)) / TICKS_PER_SLOT,
        .firstPageSlot = (grid.downbeatPhase % beatsPerPage) * SLOTS_PER_BEAT,
        .slotsPerPage = beatsPerPage * SLOTS_PER_BEAT,
    };
}

int offsetTicksOf(const BeatGrid& grid) {
    return detail::roundHalfUpToInt(grid.firstBeatSec / secondsPerTick(grid.bpm));
}

double secondsPerTick(double bpm) {
    return 60 / (bpm * TIME_BASE);
}

double scanYAt(int slot, const PageTurns& turns) {
    if (slot < turns.firstPageSlot) {
        return 1 - (slot - turns.leadInSlot) / (turns.firstPageSlot - turns.leadInSlot);
    }

    const int page = pageOfSlot(slot, turns);
    const double phase = static_cast<double>(slot - turns.firstPageSlot - page * turns.slotsPerPage) / turns.slotsPerPage;

    if (runsDownward(page)) {
        return phase;
    }

    return 1 - phase;
}

ScanYRange scanYRange(int fromSlot, int toSlot, const PageTurns& turns) {
    const double start = scanYAt(fromSlot, turns);
    const double end = scanYAt(toSlot, turns);
    ScanYRange range = {.from = std::min(start, end), .to = std::max(start, end)};

    for (const double edge : foldEdgesBetween(fromSlot, toSlot, turns)) {
        range.from = std::min(range.from, edge);
        range.to = std::max(range.to, edge);
    }

    return range;
}

double scanYGap(const ScanYRange& first, const ScanYRange& second) {
    return std::max({0.0, first.from - second.to, second.from - first.to});
}

}  // namespace synapse
