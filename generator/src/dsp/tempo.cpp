#include "dsp/tempo.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>

#include "dsp/numeric.hpp"

namespace synapse {
namespace {

using dsp::countOf;
using dsp::roundHalfUpToInt;

constexpr double MIN_BPM = 60;
constexpr double MAX_BPM = 200;

// Log-normal tempo preference, the standard remedy for autocorrelation locking
// onto half or double the tempo a listener would tap.
constexpr double PREFERRED_BPM = 130;
constexpr double TEMPO_PRIOR_OCTAVES = 0.9;

struct CombLevel {
    int multiple;
    double weight;
};

// A candidate lag is scored together with the metrical levels above it. Only
// powers of two are summed: including the third multiple lets a lag of one and
// a half beats score well off the real beat, which reads a drum and bass track
// at two thirds of its tempo.
constexpr std::array<CombLevel, 3> COMB_LEVELS = {{
    {1, 1},
    {2, 0.5},
    {4, 0.25},
}};
constexpr int MAX_COMB_MULTIPLE = 4;

// Metrical levels the chosen lag is compared against, how much periodicity a
// level may give up before it stops being a candidate, and the fastest pulse
// still worth reading as the beat.
constexpr std::array<double, 6> METRICAL_FACTORS = {
    1.0 / 3.0, 1.0 / 2.0, 2.0 / 3.0, 3.0 / 2.0, 2.0, 3.0,
};
constexpr double METRICAL_TOLERANCE = 0.8;
constexpr double MAX_TACTUS_BPM = 185;

// The coarse period is a whole number of frames, up to half a frame off: over
// two per cent at the fastest tempos, enough for anything that trusts it to
// drift onto the offbeat within a minute. The grid is searched this far either
// side, coarse steps first.
constexpr double TEMPO_SEARCH_FRACTION = 0.02;
constexpr int COARSE_TEMPO_STEPS = 200;
constexpr double COARSE_PHASE_STEP_FRAMES = 1;
// The fine pass covers one coarse step either side of the coarse winner, in
// steps fine enough to keep the end of a long track within a few milliseconds.
constexpr int FINE_TEMPO_STEPS = 10;
constexpr double FINE_PHASE_STEP_FRAMES = 0.125;

// A grid needs this many beats before its period and phase mean anything.
constexpr int MIN_GRID_BEATS = 8;

struct LagRange {
    int minLag;
    int maxLag;
};

// A constant grid in frames: one beat every slope frames, one of them at intercept.
struct GridLine {
    double slope;
    double intercept;
};

struct ScoredLine {
    GridLine line;
    double score;
};

struct GridCandidates {
    double pivot;
    std::vector<double> slopes;
    std::vector<double> phases;
};

// ── Tempo estimation ────────────────────────────────────────────────────────

std::optional<LagRange> lagRange(const std::vector<float>& novelty, double frameRate) {
    const int minLag = std::max(2, roundHalfUpToInt((frameRate * 60) / MAX_BPM));
    const int maxLag = std::min(countOf(novelty) - 1, roundHalfUpToInt((frameRate * 60) / MIN_BPM));

    if (maxLag <= minLag) {
        return std::nullopt;
    }

    return LagRange{minLag, maxLag};
}

double correlationAtLag(const std::vector<float>& values, int lag) {
    double sum = 0;

    for (int index = 0; index + lag < countOf(values); index++) {
        sum += static_cast<double>(values[index]) * values[index + lag];
    }

    return sum / countOf(values);
}

std::vector<float> autocorrelate(const std::vector<float>& values, int maxLag) {
    std::vector<float> correlation(maxLag + 1, 0.0f);

    for (int lag = 1; lag <= maxLag; lag++) {
        correlation[lag] = static_cast<float>(correlationAtLag(values, lag));
    }

    return correlation;
}

double combScore(const std::vector<float>& correlation, int lag) {
    double score = 0;

    for (const CombLevel& level : COMB_LEVELS) {
        const int index = lag * level.multiple;

        if (index >= countOf(correlation)) {
            break;
        }

        score += correlation[index] * level.weight;
    }

    return score;
}

double bpmForLag(int lag, double frameRate) {
    return (frameRate * 60) / lag;
}

double tempoPrior(double bpm) {
    const double octaves = std::log2(bpm / PREFERRED_BPM) / TEMPO_PRIOR_OCTAVES;

    return std::exp(-0.5 * octaves * octaves);
}

int strongestLag(const std::vector<float>& correlation, const LagRange& range, double frameRate) {
    int bestLag = 0;
    double bestScore = 0;

    for (int lag = range.minLag; lag <= range.maxLag; lag++) {
        const double score = combScore(correlation, lag) * tempoPrior(bpmForLag(lag, frameRate));

        if (score <= bestScore) {
            continue;
        }

        bestScore = score;
        bestLag = lag;
    }

    return bestLag;
}

// Scaling an integer lag lands between two frames, so the neighbours are checked too.
int refineLag(const std::vector<float>& correlation, int lag, const LagRange& range) {
    int bestLag = lag;
    double bestScore = -1;

    for (int candidate = lag - 1; candidate <= lag + 1; candidate++) {
        if (candidate < range.minLag || candidate > range.maxLag) {
            continue;
        }

        if (combScore(correlation, candidate) <= bestScore) {
            continue;
        }

        bestScore = combScore(correlation, candidate);
        bestLag = candidate;
    }

    return bestLag;
}

// The strongest periodicity is usually not the pulse a chart wants. Drum and
// bass correlates hardest at its half-time backbeat, and the beat one and a
// half times too slow correlates nearly as well as the real one. Among the
// metrical levels that are almost as periodic, the fastest readable pulse is
// the one notes should be written against.
int fastestViableLevel(
    const std::vector<float>& correlation,
    int strongest,
    const LagRange& range,
    double frameRate) {
    const double floorScore = combScore(correlation, strongest) * METRICAL_TOLERANCE;
    int chosen = strongest;

    for (const double factor : METRICAL_FACTORS) {
        const int lag = refineLag(correlation, roundHalfUpToInt(strongest * factor), range);

        if (lag >= chosen) {
            continue;
        }

        if (bpmForLag(lag, frameRate) > MAX_TACTUS_BPM) {
            continue;
        }

        if (combScore(correlation, lag) < floorScore) {
            continue;
        }

        chosen = lag;
    }

    return chosen;
}

// Comb-filtered autocorrelation of the novelty curve. Summing a lag with its
// own multiples rewards the metrical level the whole track agrees on, rather
// than whichever single lag happens to correlate best. Returns 0 when no
// period can be found.
int estimateBeatPeriod(const std::vector<float>& novelty, double frameRate) {
    const std::optional<LagRange> range = lagRange(novelty, frameRate);

    if (!range) {
        return 0;
    }

    const std::vector<float> correlation = autocorrelate(novelty, range->maxLag * MAX_COMB_MULTIPLE);
    const int strongest = strongestLag(correlation, *range, frameRate);

    if (strongest == 0) {
        return 0;
    }

    return fastestViableLevel(correlation, strongest, *range, frameRate);
}

// ── Grid search ─────────────────────────────────────────────────────────────

// Clamped, since rounding can put the first beat a hair before frame zero.
double noveltyAt(const std::vector<float>& novelty, double frame) {
    const int lower = std::clamp(static_cast<int>(std::floor(frame)), 0, countOf(novelty) - 1);
    const int upper = std::min(countOf(novelty) - 1, lower + 1);
    const double fraction = frame - lower;

    return static_cast<double>(novelty[lower]) * (1 - fraction) + static_cast<double>(novelty[upper]) * fraction;
}

// Mean rather than total, so a faster grid gains nothing from having more beats.
double gridScore(const GridLine& line, const std::vector<float>& novelty) {
    const int first = static_cast<int>(std::ceil(-line.intercept / line.slope));
    const int last = static_cast<int>(std::floor((countOf(novelty) - 1 - line.intercept) / line.slope));
    double total = 0;

    for (int index = first; index <= last; index++) {
        total += noveltyAt(novelty, line.intercept + index * line.slope);
    }

    return total / std::max(1, last - first + 1);
}

ScoredLine bestPhaseFor(const std::vector<float>& novelty, double slope, const GridCandidates& candidates) {
    ScoredLine best{GridLine{slope, candidates.pivot}, -std::numeric_limits<double>::infinity()};

    for (const double phase : candidates.phases) {
        const GridLine line{slope, candidates.pivot + phase};
        const double score = gridScore(line, novelty);

        if (score <= best.score) {
            continue;
        }

        best = ScoredLine{line, score};
    }

    return best;
}

GridLine bestGridIn(const std::vector<float>& novelty, const GridCandidates& candidates) {
    GridLine best{candidates.slopes.front(), candidates.pivot};
    double bestScore = -std::numeric_limits<double>::infinity();

    for (const double slope : candidates.slopes) {
        const ScoredLine scored = bestPhaseFor(novelty, slope, candidates);

        if (scored.score <= bestScore) {
            continue;
        }

        bestScore = scored.score;
        best = scored.line;
    }

    return best;
}

std::vector<double> stepsAround(double center, double step, int stepsEachSide) {
    std::vector<double> values;

    for (int index = -stepsEachSide; index <= stepsEachSide; index++) {
        values.push_back(center + index * step);
    }

    return values;
}

// The chart carries one tempo, so the grid is the constant one that lands the
// most novelty on its beats over the whole track, found coarse then fine.
// Tracking beats one by one and fitting a line through them instead lets the
// tracker's whole-frame period walk it onto the offbeat, and the fit then
// splits the difference. Phase is measured at the middle of the track, where a
// change of period moves the grid least.
GridLine searchGrid(const std::vector<float>& novelty, int periodFrames) {
    const double pivot = countOf(novelty) / 2.0;
    const double coarseStep = (periodFrames * TEMPO_SEARCH_FRACTION) / COARSE_TEMPO_STEPS;
    const int coarsePhaseSteps = static_cast<int>(std::ceil(periodFrames / 2.0));
    const GridLine coarse = bestGridIn(novelty, GridCandidates{
        pivot,
        stepsAround(periodFrames, coarseStep, COARSE_TEMPO_STEPS),
        stepsAround(0, COARSE_PHASE_STEP_FRAMES, coarsePhaseSteps),
    });
    const int finePhaseSteps = static_cast<int>(COARSE_PHASE_STEP_FRAMES / FINE_PHASE_STEP_FRAMES);

    return bestGridIn(novelty, GridCandidates{
        pivot,
        stepsAround(coarse.slope, coarseStep / FINE_TEMPO_STEPS, FINE_TEMPO_STEPS),
        stepsAround(coarse.intercept - pivot, FINE_PHASE_STEP_FRAMES, finePhaseSteps),
    });
}

// The grid is found around the middle of the track, so it is walked back to
// its first beat.
double wrapIntoFirstPeriod(double offsetSec, double beatPeriodSec) {
    double firstBeatSec = std::fmod(offsetSec, beatPeriodSec);

    if (firstBeatSec < 0) {
        firstBeatSec += beatPeriodSec;
    }

    return firstBeatSec;
}

std::optional<BeatGrid> gridFromLine(const GridLine& line, double frameRate, double durationSec) {
    const double beatPeriodSec = line.slope / frameRate;

    if (!std::isfinite(beatPeriodSec) || beatPeriodSec <= 0) {
        return std::nullopt;
    }

    const double firstBeatSec = wrapIntoFirstPeriod(line.intercept / frameRate, beatPeriodSec);
    const double beatCount = std::floor((durationSec - firstBeatSec) / beatPeriodSec);

    return BeatGrid{
        60 / beatPeriodSec,
        beatPeriodSec,
        firstBeatSec,
        static_cast<int>(std::max(0.0, beatCount)),
        0,
    };
}

}  // namespace

std::optional<BeatGrid> trackBeats(const std::vector<float>& novelty, double frameRate, double durationSec) {
    const int periodFrames = estimateBeatPeriod(novelty, frameRate);

    if (periodFrames <= 0 || countOf(novelty) < periodFrames * MIN_GRID_BEATS) {
        return std::nullopt;
    }

    return gridFromLine(searchGrid(novelty, periodFrames), frameRate, durationSec);
}

}  // namespace synapse
