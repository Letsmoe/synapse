#include "dsp/tempo.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>

#include "dsp/numeric.hpp"

namespace synapse {
namespace {

using dsp::countOf;
using dsp::roundHalfUp;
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

// Weight of the spacing penalty in the beat tracker relative to onset strength.
constexpr double BEAT_TIGHTNESS = 120;

// How far off the fitted line a tracked beat may sit before it is treated as a
// tracking mistake rather than as evidence about the tempo.
constexpr double OUTLIER_FRACTION = 0.25;

constexpr int MIN_TRACKED_BEATS = 8;
constexpr int MIN_FIT_BEATS = 4;
constexpr int BEATS_PER_BAR = 4;
constexpr double DOWNBEAT_MATCH_SEC = 0.07;

struct LagRange {
    int minLag;
    int maxLag;
};

struct FittedLine {
    double slope;
    double intercept;
};

struct Predecessor {
    int frame;
    double score;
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

// ── Beat tracking ───────────────────────────────────────────────────────────

double spacingPenalty(int gapFrames, int periodFrames) {
    const double deviation = std::log(static_cast<double>(gapFrames) / periodFrames);

    return -BEAT_TIGHTNESS * deviation * deviation;
}

Predecessor bestPredecessor(const std::vector<float>& cumulative, int frame, int periodFrames) {
    const int earliest = std::max(0, frame - roundHalfUpToInt(periodFrames * 2.0));
    const int latest = frame - roundHalfUpToInt(periodFrames * 0.5);
    int bestFrame = -1;
    double bestScore = 0;

    for (int candidate = earliest; candidate <= latest; candidate++) {
        const double score = cumulative[candidate] + spacingPenalty(frame - candidate, periodFrames);

        if (bestFrame >= 0 && score <= bestScore) {
            continue;
        }

        bestScore = score;
        bestFrame = candidate;
    }

    return Predecessor{bestFrame, std::max(0.0, bestScore)};
}

// Starts the backtrace from the best score in the final stretch of the track.
int lastStrongFrame(const std::vector<float>& cumulative, int periodFrames) {
    const int from = std::max(0, countOf(cumulative) - roundHalfUpToInt(periodFrames * 2.0));
    int bestFrame = -1;
    double bestScore = -std::numeric_limits<double>::infinity();

    for (int frame = from; frame < countOf(cumulative); frame++) {
        if (cumulative[frame] <= bestScore) {
            continue;
        }

        bestScore = cumulative[frame];
        bestFrame = frame;
    }

    return bestFrame;
}

std::vector<double> backtrace(
    const std::vector<float>& cumulative,
    const std::vector<int>& predecessor,
    int periodFrames) {
    std::vector<double> beats;
    int frame = lastStrongFrame(cumulative, periodFrames);

    while (frame >= 0) {
        beats.push_back(frame);
        frame = predecessor[frame];
    }

    std::reverse(beats.begin(), beats.end());

    return beats;
}

// Dynamic programming beat tracker. Picks the sequence of frames that both
// lands on strong onsets and keeps a near-constant spacing, which is far more
// robust than scoring a fixed grid at every candidate phase.
std::vector<double> traceBeats(const std::vector<float>& novelty, int periodFrames) {
    std::vector<float> cumulative(novelty.size(), 0.0f);
    std::vector<int> predecessor(novelty.size(), -1);

    for (int frame = 0; frame < countOf(novelty); frame++) {
        const Predecessor best = bestPredecessor(cumulative, frame, periodFrames);

        cumulative[frame] = static_cast<float>(novelty[frame] + best.score);
        predecessor[frame] = best.frame;
    }

    return backtrace(cumulative, predecessor, periodFrames);
}

// ── Constant-tempo fit ──────────────────────────────────────────────────────

double average(const std::vector<double>& values) {
    double total = 0;

    for (const double value : values) {
        total += value;
    }

    return total / countOf(values);
}

double medianOf(const std::vector<double>& values) {
    std::vector<double> sorted = values;

    std::sort(sorted.begin(), sorted.end());

    return sorted[sorted.size() / 2];
}

std::vector<double> gapsBetween(const std::vector<double>& beatFrames) {
    std::vector<double> gaps;

    for (int index = 1; index < countOf(beatFrames); index++) {
        gaps.push_back(beatFrames[index] - beatFrames[index - 1]);
    }

    return gaps;
}

// Tracked beats sit on whole frames, so a true period of 34.4 frames shows up
// as a mix of 34s and 35s. Averaging the plausible gaps recovers the fraction,
// which the least squares passes then need only polish; seeding them with a
// whole number instead locks the tempo onto the frame grid.
double robustMeanGap(const std::vector<double>& beatFrames) {
    const std::vector<double> gaps = gapsBetween(beatFrames);
    const double median = medianOf(gaps);
    std::vector<double> plausible;

    for (const double gap : gaps) {
        if (gap >= median * 0.7 && gap <= median * 1.3) {
            plausible.push_back(gap);
        }
    }

    if (plausible.empty()) {
        return median;
    }

    return average(plausible);
}

double beatIndexOf(double frame, const FittedLine& line) {
    return roundHalfUp((frame - line.intercept) / line.slope);
}

double residualOf(double frame, const FittedLine& line) {
    return frame - (line.intercept + beatIndexOf(frame, line) * line.slope);
}

FittedLine fittedFrom(double slope, double meanIndex, double meanFrame) {
    return FittedLine{slope, meanFrame - slope * meanIndex};
}

FittedLine leastSquares(const std::vector<double>& frames, const FittedLine& line) {
    std::vector<double> indices;

    for (const double frame : frames) {
        indices.push_back(beatIndexOf(frame, line));
    }

    const double meanIndex = average(indices);
    const double meanFrame = average(frames);
    double covariance = 0;
    double variance = 0;

    for (int index = 0; index < countOf(frames); index++) {
        covariance += (indices[index] - meanIndex) * (frames[index] - meanFrame);
        variance += (indices[index] - meanIndex) * (indices[index] - meanIndex);
    }

    if (variance <= 0) {
        return line;
    }

    return fittedFrom(covariance / variance, meanIndex, meanFrame);
}

// Numbers each surviving beat by which beat of the line it is, drops the ones
// the line cannot explain, and refits. Numbering rather than counting is what
// lets the fit survive a breakdown where the tracker skipped beats entirely.
FittedLine refineFit(const FittedLine& line, const std::vector<double>& beatFrames) {
    std::vector<double> kept;

    for (const double frame : beatFrames) {
        if (std::abs(residualOf(frame, line)) <= line.slope * OUTLIER_FRACTION) {
            kept.push_back(frame);
        }
    }

    if (countOf(kept) < MIN_FIT_BEATS) {
        return line;
    }

    return leastSquares(kept, line);
}

// The chart format carries one tempo, so the tracked beats are reduced to a
// period and a phase. Both are taken robustly: a least squares fit would let a
// breakdown where the tracker loses the pulse skew the tempo for the whole
// track, and a few per cent of tempo error drifts seconds by the last chorus.
FittedLine fitLine(const std::vector<double>& beatFrames) {
    const FittedLine seed{robustMeanGap(beatFrames), beatFrames.front()};

    return refineFit(refineFit(seed, beatFrames), beatFrames);
}

// The tracker may start mid-track, so the grid is walked back to its first beat.
double wrapIntoFirstPeriod(double offsetSec, double beatPeriodSec) {
    double firstBeatSec = std::fmod(offsetSec, beatPeriodSec);

    if (firstBeatSec < 0) {
        firstBeatSec += beatPeriodSec;
    }

    return firstBeatSec;
}

std::optional<BeatGrid> gridFromLine(const FittedLine& line, double frameRate, double durationSec) {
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

// ── Downbeat ────────────────────────────────────────────────────────────────

double phaseScore(const BeatGrid& grid, const std::vector<Onset>& lowOnsets, int phase) {
    double score = 0;

    for (const Onset& onset : lowOnsets) {
        const double beatPosition = (onset.timeSec - grid.firstBeatSec) / grid.beatPeriodSec;
        const double nearestBeat = roundHalfUp(beatPosition);
        const double errorSec = std::abs(beatPosition - nearestBeat) * grid.beatPeriodSec;

        if (errorSec > DOWNBEAT_MATCH_SEC) {
            continue;
        }

        if (dsp::floorModulo(nearestBeat, BEATS_PER_BAR) != phase) {
            continue;
        }

        score += onset.strength;
    }

    return score;
}

std::vector<Onset> onsetsOfLowVoice(const std::vector<Onset>& onsets) {
    std::vector<Onset> lowOnsets;

    for (const Onset& onset : onsets) {
        if (onset.voice == Voice::Low) {
            lowOnsets.push_back(onset);
        }
    }

    return lowOnsets;
}

// The bar starts where the low register hits hardest, which is the kick.
int findDownbeatPhase(const BeatGrid& grid, const std::vector<Onset>& onsets) {
    const std::vector<Onset> lowOnsets = onsetsOfLowVoice(onsets);
    int bestPhase = 0;
    double bestScore = -1;

    for (int phase = 0; phase < BEATS_PER_BAR; phase++) {
        const double score = phaseScore(grid, lowOnsets, phase);

        if (score <= bestScore) {
            continue;
        }

        bestScore = score;
        bestPhase = phase;
    }

    return bestPhase;
}

}  // namespace

std::optional<BeatGrid> trackBeats(
    const std::vector<float>& novelty,
    double frameRate,
    double durationSec,
    const std::vector<Onset>& onsets) {
    const int periodFrames = estimateBeatPeriod(novelty, frameRate);

    if (periodFrames <= 0) {
        return std::nullopt;
    }

    const std::vector<double> beatFrames = traceBeats(novelty, periodFrames);

    if (countOf(beatFrames) < MIN_TRACKED_BEATS) {
        return std::nullopt;
    }

    const FittedLine line = fitLine(beatFrames);
    std::optional<BeatGrid> grid = gridFromLine(line, frameRate, durationSec);

    if (!grid) {
        return std::nullopt;
    }

    grid->downbeatPhase = findDownbeatPhase(*grid, onsets);

    return grid;
}

}  // namespace synapse
