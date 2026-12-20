#include "chart/pageGeometry.hpp"

#include <algorithm>
#include <cmath>
#include <optional>
#include <utility>
#include <vector>

#include "chart/mathHelpers.hpp"

namespace synapse {

namespace {

constexpr double HALF_BAR_PAGES_ABOVE_BPM = 150;

bool runsDownward(int page) {
    return detail::positiveModulo(page, 2) == 0;
}

const PageStretch& stretchAt(int slot, const PageTurns& turns) {
    const PageStretch* found = &turns.stretches.front();

    for (const PageStretch& stretch : turns.stretches) {
        if (stretch.fromSlot <= slot) found = &stretch;
    }

    return *found;
}

void addStretch(std::vector<PageStretch>& stretches, int fromSlot, int slotsPerPage) {
    const PageStretch& last = stretches.back();

    if (fromSlot <= last.fromSlot || slotsPerPage == last.slotsPerPage) {
        return;
    }

    const int firstPage = last.firstPage + (fromSlot - last.fromSlot) / last.slotsPerPage;

    stretches.push_back(PageStretch{.fromSlot = fromSlot, .firstPage = firstPage, .slotsPerPage = slotsPerPage});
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

int barLineFrom(int beat, const BeatGrid& grid) {
    const int bars = static_cast<int>(std::ceil(static_cast<double>(beat - grid.downbeatPhase) / BAR_PAGE_BEATS));

    return grid.downbeatPhase + bars * BAR_PAGE_BEATS;
}

int pageOfSlot(int slot, const PageTurns& turns) {
    if (slot < turns.firstPageSlot) {
        return -1;
    }

    const PageStretch& stretch = stretchAt(slot, turns);

    return stretch.firstPage + (slot - stretch.fromSlot) / stretch.slotsPerPage;
}

int slotsPerPageAt(int slot, const PageTurns& turns) {
    return stretchAt(slot, turns).slotsPerPage;
}

int scanDirectionOf(int page) {
    if (runsDownward(page)) {
        return -1;
    }

    return 1;
}

std::vector<std::vector<int>> slotsByPage(const std::vector<int>& slots, const PageTurns& turns) {
    std::vector<std::vector<int>> groups;
    std::optional<int> lastPage;

    for (const int slot : slots) {
        const int page = pageOfSlot(slot, turns);

        if (lastPage != page) groups.emplace_back();

        groups.back().push_back(slot);
        lastPage = page;
    }

    return groups;
}

int beatsPerPageFor(double bpm) {
    if (bpm > HALF_BAR_PAGES_ABOVE_BPM) {
        return HALF_BAR_PAGE_BEATS;
    }

    return BAR_PAGE_BEATS;
}

PageTurns pageTurnsOf(const BeatGrid& grid) {
    return pageTurnsWith(grid, {PageSpeed{.fromBeat = 0, .beatsPerPage = beatsPerPageFor(grid.bpm)}});
}

PageTurns pageTurnsWith(const BeatGrid& grid, const std::vector<PageSpeed>& speeds) {
    const int firstBeatsPerPage = speeds.front().beatsPerPage;
    const int firstPageSlot = (grid.downbeatPhase % firstBeatsPerPage) * SLOTS_PER_BEAT;
    std::vector<PageStretch> stretches = {
        PageStretch{.fromSlot = firstPageSlot, .firstPage = 0, .slotsPerPage = firstBeatsPerPage * SLOTS_PER_BEAT},
    };

    for (std::size_t index = 1; index < speeds.size(); index++) {
        addStretch(stretches, barLineFrom(speeds[index].fromBeat, grid) * SLOTS_PER_BEAT, speeds[index].beatsPerPage * SLOTS_PER_BEAT);
    }

    return PageTurns{
        .leadInSlot = -static_cast<double>(offsetTicksOf(grid)) / TICKS_PER_SLOT,
        .firstPageSlot = firstPageSlot,
        .stretches = std::move(stretches),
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

    const PageStretch& stretch = stretchAt(slot, turns);
    const int pageInStretch = (slot - stretch.fromSlot) / stretch.slotsPerPage;
    const double phase =
        static_cast<double>(slot - stretch.fromSlot - pageInStretch * stretch.slotsPerPage) / stretch.slotsPerPage;

    if (runsDownward(stretch.firstPage + pageInStretch)) {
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
