#include "dsp/loudness.hpp"

#include <algorithm>
#include <cmath>

#include "dsp/numeric.hpp"

namespace synapse {
namespace {

// Loudness is averaged over a bar, since a snare on every other beat would
// otherwise read as the music getting louder and softer by turns.
constexpr int SMOOTHING_BEATS = 4;
// Loudness is ranked against the track itself, whatever its mastering level:
// its quietest tenth reads as 0 and its loudest quarter as 1.
constexpr double QUIET_PERCENTILE = 0.1;
constexpr double LOUD_PERCENTILE = 0.75;
// A track this close to level throughout is loud throughout, rather than its
// slight unevenness being stretched to the full range.
constexpr double MIN_RELATIVE_SPREAD = 0.05;

double meanLevel(const Spectrogram& spectrogram, int from, int to) {
    double total = 0;

    for (int frame = from; frame < to; frame++) {
        for (int band = 0; band < spectrogram.bandCount; band++) {
            total += bandValue(spectrogram, frame, band);
        }
    }

    return total / std::max(1, (to - from) * spectrogram.bandCount);
}

// Each beat's level averaged with its neighbours across a bar centred on it.
std::vector<double> smoothed(const std::vector<double>& levels) {
    const int half = SMOOTHING_BEATS / 2;
    std::vector<double> result;

    for (int beat = 0; beat < dsp::countOf(levels); beat++) {
        const int from = std::max(0, beat - half);
        const int to = std::min(dsp::countOf(levels), beat + half);
        double total = 0;

        for (int index = from; index < to; index++) {
            total += levels[static_cast<size_t>(index)];
        }

        result.push_back(total / (to - from));
    }

    return result;
}

}  // namespace

std::vector<double> measureLoudness(const Spectrogram& spectrogram, const BeatGrid& grid) {
    const std::vector<double> levels = smoothed(beatLevels(spectrogram, grid));
    const double loud = percentileOf(levels, LOUD_PERCENTILE);
    const double spread = std::max(loud - percentileOf(levels, QUIET_PERCENTILE), loud * MIN_RELATIVE_SPREAD);
    std::vector<double> loudness;

    for (const double level : levels) {
        if (spread <= 0) {
            loudness.push_back(1);
            continue;
        }

        loudness.push_back(std::min(1.0, std::max(0.0, 1 - (loud - level) / spread)));
    }

    return loudness;
}

std::vector<double> beatLevels(const Spectrogram& spectrogram, const BeatGrid& grid) {
    std::vector<double> levels;

    for (int beat = 0; beat < grid.beatCount; beat++) {
        const int from = beatStartFrame(spectrogram, grid, beat);
        const int to = beatStartFrame(spectrogram, grid, beat + 1);

        levels.push_back(meanLevel(spectrogram, from, to));
    }

    return levels;
}

int beatStartFrame(const Spectrogram& spectrogram, const BeatGrid& grid, int beat) {
    const double timeSec = grid.firstBeatSec + beat * grid.beatPeriodSec;
    const int frame = dsp::roundHalfUpToInt(timeSec * spectrogram.frameRate);

    return std::max(0, std::min(spectrogram.frameCount, frame));
}

double percentileOf(std::vector<double> values, double share) {
    if (values.empty()) {
        return 0;
    }

    std::sort(values.begin(), values.end());

    const int count = dsp::countOf(values);
    const int index = std::min(count - 1, static_cast<int>(std::floor(count * share)));

    return values[static_cast<size_t>(index)];
}

}  // namespace synapse
