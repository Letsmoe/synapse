#include "analysis/quantize.hpp"

#include <algorithm>
#include <cmath>
#include <map>
#include <optional>
#include <utility>

#include "dsp/numeric.hpp"

namespace synapse {
namespace {

constexpr int BEATS_PER_BAR = 4;

// An onset must land this close to a grid position to be treated as played on
// it. Anything looser turns reverb tails and ghost notes into notes.
constexpr double ABSOLUTE_TOLERANCE_SEC = 0.045;
constexpr double RELATIVE_TOLERANCE = 0.3;

double roundTo(double beatPosition, int subdivision) {
    return dsp::roundHalfUp(beatPosition * subdivision) / subdivision;
}

// Prefers the coarsest grid the onset fits, so a note that could be read as a
// quarter is not written as a sixteenth that happens to line up. Returns 0
// when no subdivision fits.
int coarsestFittingSubdivision(double beatPosition, double beatPeriodSec) {
    for (const int subdivision : SUBDIVISIONS) {
        const double spacingSec = beatPeriodSec / subdivision;
        const double errorBeats = std::abs(beatPosition - roundTo(beatPosition, subdivision));
        const double tolerance = std::min(ABSOLUTE_TOLERANCE_SEC, spacingSec * RELATIVE_TOLERANCE);

        if (errorBeats * beatPeriodSec <= tolerance) {
            return subdivision;
        }
    }

    return 0;
}

bool isWholeNumber(double value) {
    return value == std::floor(value);
}

double metricWeightFor(double beatPosition, int downbeatPhase) {
    const double inBar = dsp::floorModulo(beatPosition - downbeatPhase, BEATS_PER_BAR);

    if (inBar == 0) {
        return 1;
    }

    if (isWholeNumber(inBar)) {
        return 0.85;
    }

    if (isWholeNumber(inBar * 2)) {
        return 0.6;
    }

    return 0.4;
}

GridOnset buildGridOnset(const Onset& onset, const BeatGrid& grid, double rawPosition, int subdivision) {
    const double beatPosition = roundTo(rawPosition, subdivision);

    return GridOnset{
        beatPosition,
        subdivision,
        onset.voice,
        onset.strength,
        onset.pitchNorm,
        onset.sustainSec / grid.beatPeriodSec,
        metricWeightFor(beatPosition, grid.downbeatPhase),
    };
}

std::optional<GridOnset> snapOnset(const Onset& onset, const BeatGrid& grid) {
    const double beatPosition = (onset.timeSec - grid.firstBeatSec) / grid.beatPeriodSec;

    if (beatPosition < 0 || beatPosition > grid.beatCount) {
        return std::nullopt;
    }

    const int subdivision = coarsestFittingSubdivision(beatPosition, grid.beatPeriodSec);

    if (subdivision == 0) {
        return std::nullopt;
    }

    return buildGridOnset(onset, grid, beatPosition, subdivision);
}

// One voice can only play one note per grid position; the loudest hit wins.
// A replaced note keeps the slot of the first hit at its position.
std::vector<GridOnset> dedupe(const std::vector<GridOnset>& onsets) {
    std::map<std::pair<int, double>, std::size_t> slotByVoiceAndPosition;
    std::vector<GridOnset> strongest;

    for (const GridOnset& onset : onsets) {
        const std::pair<int, double> key(static_cast<int>(onset.voice), onset.beatPosition);
        const auto [entry, isNew] = slotByVoiceAndPosition.try_emplace(key, strongest.size());

        if (isNew) {
            strongest.push_back(onset);
            continue;
        }

        if (strongest[entry->second].strength >= onset.strength) {
            continue;
        }

        strongest[entry->second] = onset;
    }

    return strongest;
}

}  // namespace

std::vector<GridOnset> quantizeOnsets(const std::vector<Onset>& onsets, const BeatGrid& grid) {
    std::vector<GridOnset> snapped;

    for (const Onset& onset : onsets) {
        const std::optional<GridOnset> quantized = snapOnset(onset, grid);

        if (!quantized) {
            continue;
        }

        snapped.push_back(*quantized);
    }

    std::vector<GridOnset> deduplicated = dedupe(snapped);

    std::stable_sort(deduplicated.begin(), deduplicated.end(), [](const GridOnset& first, const GridOnset& second) {
        return first.beatPosition < second.beatPosition;
    });

    return deduplicated;
}

}  // namespace synapse
