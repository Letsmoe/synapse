#include "chart/pageGeometry.hpp"

#include <algorithm>
#include <cmath>
#include <vector>

#include "chart/mathHelpers.hpp"

namespace synapse {

namespace {

bool runsDownward(int page) {
    return detail::positiveModulo(page, 2) == 0;
}

// The extremes a span reaches are the fold points it passes, and a fold is
// always an edge of the playfield.
std::vector<double> foldEdgesBetween(int fromSlot, int toSlot) {
    const int firstPage = pageOfSlot(fromSlot);
    const int lastPage = pageOfSlot(toSlot);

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

int pageOfSlot(int slot) {
    return static_cast<int>(std::floor(static_cast<double>(slot) / SLOTS_PER_PAGE));
}

double scanYAt(int slot) {
    const int page = pageOfSlot(slot);
    const double phase = static_cast<double>(slot - page * SLOTS_PER_PAGE) / SLOTS_PER_PAGE;

    if (runsDownward(page)) {
        return phase;
    }

    return 1 - phase;
}

ScanYRange scanYRange(int fromSlot, int toSlot) {
    const double start = scanYAt(fromSlot);
    const double end = scanYAt(toSlot);
    ScanYRange range = {.from = std::min(start, end), .to = std::max(start, end)};

    for (const double edge : foldEdgesBetween(fromSlot, toSlot)) {
        range.from = std::min(range.from, edge);
        range.to = std::max(range.to, edge);
    }

    return range;
}

double scanYGap(const ScanYRange& first, const ScanYRange& second) {
    return std::max({0.0, first.from - second.to, second.from - first.to});
}

}  // namespace synapse
