#include "dsp/swells.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <optional>

#include "dsp/loudness.hpp"
#include "dsp/numeric.hpp"

namespace synapse {
namespace {

struct Register {
    Voice voice;
    double fromHz;
    double toHz;
};

// The kick and bass return at a drop, so a low register swelling marks the
// end of a build-up rather than one starting.
const Register SWELL_REGISTERS[] = {
    {Voice::Mid, 200, 2000},
    {Voice::High, 2000, std::numeric_limits<double>::infinity()},
};

// A beat's floor is its quietest stretch, which drums decaying between hits
// leave alone and only a sustained sound lifts.
constexpr double FLOOR_PERCENTILE = 0.2;
// The floor before and after a beat is averaged over this many beats.
constexpr int STEP_WINDOW_BEATS = 8;
// How far the floor must step up, as a share of the spread between the
// register's quiet and loud beats across the whole track.
constexpr double MIN_RELATIVE_STEP = 0.5;
constexpr double SPREAD_LOW_PERCENTILE = 0.1;
constexpr double SPREAD_HIGH_PERCENTILE = 0.9;
// The layer lasts while the floor keeps this share of its step.
constexpr double LASTING_FRACTION = 0.5;
constexpr int LASTING_WINDOW_BEATS = 2;
constexpr int MIN_SWELL_BEATS = 8;
// Music must already be playing before the step: the start of a track, or its
// return after a silence, also lifts the floor, and neither is a swell.
constexpr double AUDIBLE_SHARE = 0.5;

struct Candidate {
    Swell swell;
    double relativeStep;
};

// ── Statistics ──────────────────────────────────────────────────────────────

double meanOf(const std::vector<double>& values, int from, int to) {
    double total = 0;

    for (int index = from; index < to; index++) {
        total += values[static_cast<size_t>(index)];
    }

    return total / std::max(1, to - from);
}

double medianOf(const std::vector<double>& values) {
    return percentileOf(values, 0.5);
}

// ── Register floors ─────────────────────────────────────────────────────────

std::vector<int> registerBands(const Spectrogram& spectrogram, const Register& registerRange) {
    std::vector<int> bands;

    for (int band = 0; band < spectrogram.bandCount; band++) {
        const double centreHz = spectrogram.bandCenterHz[static_cast<size_t>(band)];

        if (centreHz >= registerRange.fromHz && centreHz < registerRange.toHz) {
            bands.push_back(band);
        }
    }

    return bands;
}

double bandFloor(const Spectrogram& spectrogram, int band, int from, int to) {
    std::vector<double> levels;

    for (int frame = from; frame < to; frame++) {
        levels.push_back(bandValue(spectrogram, frame, band));
    }

    return percentileOf(levels, FLOOR_PERCENTILE);
}

// Each beat's floor, averaged across the register's bands.
std::vector<double> beatFloors(const Spectrogram& spectrogram, const BeatGrid& grid, const Register& registerRange) {
    const std::vector<int> bands = registerBands(spectrogram, registerRange);
    std::vector<double> floors;

    for (int beat = 0; beat < grid.beatCount; beat++) {
        const int from = beatStartFrame(spectrogram, grid, beat);
        const int to = beatStartFrame(spectrogram, grid, beat + 1);
        double total = 0;

        for (const int band : bands) {
            total += bandFloor(spectrogram, band, from, to);
        }

        floors.push_back(total / std::max(1, dsp::countOf(bands)));
    }

    return floors;
}

// ── Steps ───────────────────────────────────────────────────────────────────

// Zero where either window would run off the track.
double stepAt(const std::vector<double>& floors, int beat) {
    if (beat < STEP_WINDOW_BEATS || beat + STEP_WINDOW_BEATS > dsp::countOf(floors)) {
        return 0;
    }

    return meanOf(floors, beat, beat + STEP_WINDOW_BEATS) - meanOf(floors, beat - STEP_WINDOW_BEATS, beat);
}

int lastingEnd(const std::vector<double>& floors, int startBeat, double threshold) {
    for (int beat = startBeat; beat + LASTING_WINDOW_BEATS <= dsp::countOf(floors); beat++) {
        if (meanOf(floors, beat, beat + LASTING_WINDOW_BEATS) < threshold) {
            return beat;
        }
    }

    return dsp::countOf(floors);
}

// A swell starts where the floor steps up furthest and then stays up.
std::optional<Candidate> swellAt(const std::vector<double>& floors, int beat, double spread, Voice voice) {
    const double step = stepAt(floors, beat);

    if (step < MIN_RELATIVE_STEP * spread) return std::nullopt;
    if (step < stepAt(floors, beat - 1) || step <= stepAt(floors, beat + 1)) return std::nullopt;

    const double before = meanOf(floors, beat - STEP_WINDOW_BEATS, beat);
    const int endBeat = lastingEnd(floors, beat, before + step * LASTING_FRACTION);

    if (endBeat - beat < MIN_SWELL_BEATS) {
        return std::nullopt;
    }

    return Candidate{Swell{beat, endBeat, voice}, step / spread};
}

std::vector<Candidate> registerSwells(
    const std::vector<double>& floors,
    Voice voice,
    const std::vector<double>& loudness,
    double audibleLevel
) {
    const double spread = percentileOf(floors, SPREAD_HIGH_PERCENTILE) - percentileOf(floors, SPREAD_LOW_PERCENTILE);
    std::vector<Candidate> candidates;

    if (spread <= 0) {
        return candidates;
    }

    for (int beat = STEP_WINDOW_BEATS; beat + STEP_WINDOW_BEATS <= dsp::countOf(floors); beat++) {
        const std::optional<Candidate> candidate = swellAt(floors, beat, spread, voice);

        if (!candidate) continue;
        if (meanOf(loudness, beat - STEP_WINDOW_BEATS, beat) < audibleLevel) continue;

        candidates.push_back(*candidate);
    }

    return candidates;
}

bool isNearKept(const std::vector<Swell>& kept, const Swell& swell) {
    return std::any_of(kept.begin(), kept.end(), [&](const Swell& other) {
        return std::abs(other.startBeat - swell.startBeat) < STEP_WINDOW_BEATS;
    });
}

// One layer lifts both registers at once, so swells starting close together
// are one entry: the bigger step speaks for it.
std::vector<Swell> keepApart(std::vector<Candidate> candidates) {
    std::stable_sort(candidates.begin(), candidates.end(), [](const Candidate& first, const Candidate& second) {
        if (first.relativeStep != second.relativeStep) {
            return first.relativeStep > second.relativeStep;
        }

        return first.swell.startBeat < second.swell.startBeat;
    });

    std::vector<Swell> kept;

    for (const Candidate& candidate : candidates) {
        if (isNearKept(kept, candidate.swell)) continue;

        kept.push_back(candidate.swell);
    }

    std::stable_sort(kept.begin(), kept.end(), [](const Swell& first, const Swell& second) {
        return first.startBeat < second.startBeat;
    });

    return kept;
}

}  // namespace

std::vector<Swell> findSwells(const Spectrogram& spectrogram, const BeatGrid& grid) {
    const std::vector<double> loudness = beatLevels(spectrogram, grid);
    const double audibleLevel = medianOf(loudness) * AUDIBLE_SHARE;
    std::vector<Candidate> candidates;

    for (const Register& registerRange : SWELL_REGISTERS) {
        const std::vector<Candidate> found =
            registerSwells(beatFloors(spectrogram, grid, registerRange), registerRange.voice, loudness, audibleLevel);

        candidates.insert(candidates.end(), found.begin(), found.end());
    }

    return keepApart(candidates);
}

}  // namespace synapse
