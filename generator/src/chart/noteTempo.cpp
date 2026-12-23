#include "chart/noteTempo.hpp"

#include <algorithm>
#include <cmath>

#include "chart/mathHelpers.hpp"
#include "chart/pageGeometry.hpp"

namespace synapse {

namespace {

using detail::positiveModulo;

constexpr double MIN_SEARCH_BPM = 60;
constexpr double MAX_SEARCH_BPM = 240;
constexpr double COARSE_STEP_BPM = 0.25;
constexpr double FINE_RANGE_BPM = 0.3;
constexpr double FINE_STEP_BPM = 0.005;

// A note counts as on the grid within this distance of a grid line.
constexpr double ON_GRID_TOLERANCE_SEC = 0.02;
constexpr int SUBDIVISIONS_PER_BEAT = 4;
constexpr int PHASE_BINS = 32;

// A page of BEATS_PER_PAGE beats lasts 1.3 to 2.7 seconds in this range.
constexpr double MIN_PAGE_BPM = 90;
constexpr double MAX_PAGE_BPM = 180;
constexpr int BEATS_PER_BAR = 4;

constexpr size_t MIN_NOTES_TO_FIT = 8;
constexpr double FALLBACK_BPM = 120;

struct GridFit {
    double bpm;
    // Where the sixteenth grid lies, as an offset within one sixteenth.
    double phaseSec;
    double score;
};

double circularDistance(double value, double target, double period) {
    const double difference = positiveModulo(value - target, period);

    return std::min(difference, period - difference);
}

int countNear(const std::vector<double>& timesSec, double phaseSec, double periodSec) {
    int count = 0;

    for (const double timeSec : timesSec) {
        if (circularDistance(timeSec, phaseSec, periodSec) <= ON_GRID_TOLERANCE_SEC) {
            count++;
        }
    }

    return count;
}

// The phase is the centre of the most populated of PHASE_BINS bins.
double densestPhase(const std::vector<double>& timesSec, double periodSec) {
    std::vector<int> bins(PHASE_BINS, 0);

    for (const double timeSec : timesSec) {
        const int bin = static_cast<int>(positiveModulo(timeSec, periodSec) / periodSec * PHASE_BINS);
        bins[std::min(bin, PHASE_BINS - 1)]++;
    }

    const auto densest = std::ranges::max_element(bins);
    const double binIndex = static_cast<double>(std::distance(bins.begin(), densest));

    return (binIndex + 0.5) / PHASE_BINS * periodSec;
}

double signedOffset(double value, double target, double period) {
    const double difference = positiveModulo(value - target, period);

    if (difference > period / 2) {
        return difference - period;
    }

    return difference;
}

struct GridLine {
    double periodSec;
    double phaseSec;
};

// Least-squares fit of time = phase + index * period over the notes within
// tolerance of the current grid, each numbered by its nearest grid line. A
// coarse search only pins the tempo to within its tolerance; the fit uses every
// note at once and lands on the tempo itself.
GridLine leastSquaresGrid(const std::vector<double>& timesSec, GridLine grid) {
    double indexSum = 0;
    double timeSum = 0;
    double indexSquareSum = 0;
    double indexTimeSum = 0;
    int count = 0;

    for (const double timeSec : timesSec) {
        const double index = std::round((timeSec - grid.phaseSec) / grid.periodSec);
        if (std::abs(timeSec - grid.phaseSec - index * grid.periodSec) > ON_GRID_TOLERANCE_SEC) continue;

        indexSum += index;
        timeSum += timeSec;
        indexSquareSum += index * index;
        indexTimeSum += index * timeSec;
        count++;
    }

    const double denominator = count * indexSquareSum - indexSum * indexSum;
    if (count < 2 || denominator <= 0) {
        return grid;
    }

    const double periodSec = (count * indexTimeSum - indexSum * timeSum) / denominator;
    return GridLine{.periodSec = periodSec, .phaseSec = (timeSum - periodSec * indexSum) / count};
}

// Share of notes on the sixteenth grid, minus the share a grid that fine would
// catch by chance; without the correction the finest grid would always win.
GridFit fitAt(const std::vector<double>& timesSec, double bpm) {
    const double sixteenthSec = 60 / bpm / SUBDIVISIONS_PER_BEAT;
    const double phaseSec = densestPhase(timesSec, sixteenthSec);
    const double onGridShare = static_cast<double>(countNear(timesSec, phaseSec, sixteenthSec)) / timesSec.size();
    const double chanceShare = std::min(1.0, 2 * ON_GRID_TOLERANCE_SEC / sixteenthSec);

    return GridFit{.bpm = bpm, .phaseSec = phaseSec, .score = onGridShare - chanceShare};
}

GridFit bestFitBetween(const std::vector<double>& timesSec, double fromBpm, double toBpm, double stepBpm) {
    GridFit best = fitAt(timesSec, fromBpm);

    for (double bpm = fromBpm + stepBpm; bpm <= toBpm; bpm += stepBpm) {
        const GridFit fit = fitAt(timesSec, bpm);

        if (fit.score > best.score) {
            best = fit;
        }
    }

    return best;
}

// Halving or doubling keeps every grid line of the fitted tempo on the new
// grid's sixteenths or quarter notes, so the fit stays valid.
double foldIntoPageRange(double bpm) {
    while (bpm < MIN_PAGE_BPM) {
        bpm *= 2;
    }

    while (bpm >= MAX_PAGE_BPM) {
        bpm /= 2;
    }

    return bpm;
}

// Of the fitted grid lines one beat apart, the one most notes start on.
double mostPopulatedOffset(const std::vector<double>& timesSec, double phaseSec, double stepSec, int stepCount, double periodSec) {
    double bestPhaseSec = phaseSec;
    int bestCount = -1;

    for (int step = 0; step < stepCount; step++) {
        const double candidateSec = phaseSec + step * stepSec;
        const int count = countNear(timesSec, candidateSec, periodSec);

        if (count > bestCount) {
            bestCount = count;
            bestPhaseSec = candidateSec;
        }
    }

    return positiveModulo(bestPhaseSec, periodSec);
}

BeatGrid gridOf(double bpm, double firstBeatSec, double durationSec) {
    const double beatPeriodSec = 60 / bpm;

    return BeatGrid{
        .bpm = bpm,
        .beatPeriodSec = beatPeriodSec,
        .firstBeatSec = firstBeatSec,
        .beatCount = static_cast<int>(std::floor((durationSec - firstBeatSec) / beatPeriodSec)),
        .downbeatPhase = 0,
    };
}

}  // namespace

BeatGrid gridFromNoteTimes(const std::vector<double>& noteTimesSec, double durationSec) {
    if (noteTimesSec.size() < MIN_NOTES_TO_FIT) {
        return gridOf(FALLBACK_BPM, 0, durationSec);
    }

    const GridFit coarse = bestFitBetween(noteTimesSec, MIN_SEARCH_BPM, MAX_SEARCH_BPM, COARSE_STEP_BPM);
    const GridFit fine = bestFitBetween(noteTimesSec, coarse.bpm - FINE_RANGE_BPM, coarse.bpm + FINE_RANGE_BPM, FINE_STEP_BPM);
    GridLine sixteenths = {.periodSec = 60 / fine.bpm / SUBDIVISIONS_PER_BEAT, .phaseSec = fine.phaseSec};
    sixteenths = leastSquaresGrid(noteTimesSec, leastSquaresGrid(noteTimesSec, sixteenths));

    const double bpm = foldIntoPageRange(60 / sixteenths.periodSec / SUBDIVISIONS_PER_BEAT);
    const double beatSec = 60 / bpm;
    const int sixteenthsPerBeat = std::max(1, static_cast<int>(std::lround(beatSec / sixteenths.periodSec)));
    const double phaseSec = positiveModulo(sixteenths.phaseSec, sixteenths.periodSec);
    const double beatPhaseSec = mostPopulatedOffset(noteTimesSec, phaseSec, sixteenths.periodSec, sixteenthsPerBeat, beatSec);
    const double barPhaseSec = mostPopulatedOffset(noteTimesSec, beatPhaseSec, beatSec, BEATS_PER_BAR, beatSec * BEATS_PER_BAR);

    return gridOf(bpm, barPhaseSec, durationSec);
}

}  // namespace synapse
