#include "dsp/onsets.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>

#include "dsp/numeric.hpp"

namespace synapse {
namespace {

using dsp::countOf;

// The three percussive registers a chart maps separately. A single broadband
// envelope cannot tell a kick from a hi-hat, and without that distinction the
// generator has no basis for choosing note types or lanes.
constexpr int VOICE_COUNT = 3;
constexpr std::array<double, VOICE_COUNT> VOICE_UPPER_HZ = {
    200,
    2000,
    std::numeric_limits<double>::infinity(),
};

// SuperFlux parameters: the spectral difference is taken against a frame two
// steps back, after a maximum filter across neighbouring bands.
constexpr int FLUX_LAG_FRAMES = 2;
constexpr int MAX_FILTER_RADIUS = 1;

// Peak picking. The threshold follows a local median so that quiet passages
// still yield onsets and a loud drop does not swamp everything around it.
constexpr double MEDIAN_WINDOW_SEC = 0.1;
constexpr double MEDIAN_FACTOR = 1.7;
constexpr double STATIC_THRESHOLD = 0.05;
constexpr double LOCAL_MAX_RADIUS_SEC = 0.03;
constexpr double MIN_ONSET_GAP_SEC = 0.045;

constexpr double NORMALIZATION_PERCENTILE = 0.98;
constexpr double SUSTAIN_DECAY_FRACTION = 0.4;
constexpr double MAX_SUSTAIN_SEC = 4;

using PerVoice = std::array<std::vector<float>, VOICE_COUNT>;

struct VoiceCurves {
    PerVoice flux;
    PerVoice centroid;
    PerVoice energy;
    int frameCount;
    double frameRate;
};

struct VoicePitchRange {
    std::array<float, VOICE_COUNT> lowest;
    std::array<float, VOICE_COUNT> highest;
};

// ── Novelty curves ──────────────────────────────────────────────────────────

VoiceCurves allocateCurves(int frameCount, double frameRate) {
    VoiceCurves curves;
    curves.frameCount = frameCount;
    curves.frameRate = frameRate;

    for (int voice = 0; voice < VOICE_COUNT; voice++) {
        curves.flux[voice].assign(frameCount, 0.0f);
        curves.centroid[voice].assign(frameCount, 0.0f);
        curves.energy[voice].assign(frameCount, 0.0f);
    }

    return curves;
}

int voiceIndexForHz(double hz) {
    for (int index = 0; index < VOICE_COUNT; index++) {
        if (hz < VOICE_UPPER_HZ[index]) {
            return index;
        }
    }

    return VOICE_COUNT - 1;
}

std::vector<int> mapBandsToVoices(const Spectrogram& spectrogram) {
    std::vector<int> bandVoice(spectrogram.bandCount);

    for (int band = 0; band < spectrogram.bandCount; band++) {
        bandVoice[band] = voiceIndexForHz(spectrogram.bandCenterHz[band]);
    }

    return bandVoice;
}

double bandLogHz(const Spectrogram& spectrogram, int band) {
    return std::log2(static_cast<double>(spectrogram.bandCenterHz[band]));
}

VoicePitchRange findVoicePitchRange(const Spectrogram& spectrogram, const std::vector<int>& bandVoice) {
    VoicePitchRange range;
    range.lowest.fill(std::numeric_limits<float>::infinity());
    range.highest.fill(-std::numeric_limits<float>::infinity());

    for (int band = 0; band < spectrogram.bandCount; band++) {
        const int voice = bandVoice[band];
        const double logHz = bandLogHz(spectrogram, band);

        range.lowest[voice] = static_cast<float>(std::min(static_cast<double>(range.lowest[voice]), logHz));
        range.highest[voice] = static_cast<float>(std::max(static_cast<double>(range.highest[voice]), logHz));
    }

    return range;
}

// Position of each band inside its own voice's range, 0..1 on a log axis.
std::vector<float> mapBandsToVoicePitch(const Spectrogram& spectrogram, const std::vector<int>& bandVoice) {
    const VoicePitchRange range = findVoicePitchRange(spectrogram, bandVoice);
    std::vector<float> pitch(spectrogram.bandCount, 0.0f);

    for (int band = 0; band < spectrogram.bandCount; band++) {
        const int voice = bandVoice[band];
        const double span = static_cast<double>(range.highest[voice]) - range.lowest[voice];
        const double logHz = bandLogHz(spectrogram, band);

        if (span <= 0) {
            continue;
        }

        pitch[band] = static_cast<float>((logHz - range.lowest[voice]) / span);
    }

    return pitch;
}

float maxFilteredBand(const Spectrogram& spectrogram, int frame, int band) {
    const int from = std::max(0, band - MAX_FILTER_RADIUS);
    const int to = std::min(spectrogram.bandCount - 1, band + MAX_FILTER_RADIUS);
    float peak = 0;

    for (int neighbour = from; neighbour <= to; neighbour++) {
        peak = std::max(peak, bandValue(spectrogram, frame, neighbour));
    }

    return peak;
}

// Half-wave rectified spectral difference against the maximum-filtered frame
// FLUX_LAG_FRAMES back. The maximum filter is what stops vibrato and pitch
// slides from registering as new hits.
void computeFluxRow(const Spectrogram& spectrogram, int frame, std::vector<float>& into) {
    const int previous = frame - FLUX_LAG_FRAMES;

    for (int band = 0; band < spectrogram.bandCount; band++) {
        const double reference = maxFilteredBand(spectrogram, previous, band);
        const double difference = bandValue(spectrogram, frame, band) - reference;

        into[band] = static_cast<float>(std::max(0.0, difference));
    }
}

void accumulateFrame(
    VoiceCurves& curves,
    const Spectrogram& spectrogram,
    const std::vector<int>& bandVoice,
    const std::vector<float>& bandPitch,
    const std::vector<float>& fluxRow,
    int frame) {
    for (int band = 0; band < spectrogram.bandCount; band++) {
        const int voice = bandVoice[band];

        dsp::addInto(curves.flux[voice][frame], fluxRow[band]);
        dsp::addInto(curves.centroid[voice][frame], static_cast<double>(fluxRow[band]) * bandPitch[band]);
        dsp::addInto(curves.energy[voice][frame], bandValue(spectrogram, frame, band));
    }
}

void divideCentroidByFlux(std::vector<float>& centroid, const std::vector<float>& flux) {
    for (int frame = 0; frame < countOf(centroid); frame++) {
        if (flux[frame] <= 0) {
            continue;
        }

        centroid[frame] /= flux[frame];
    }
}

float percentileOf(const std::vector<float>& values, double fraction) {
    if (values.empty()) {
        return 0;
    }

    std::vector<float> sorted = values;
    const int index = std::max(0, static_cast<int>(std::floor(fraction * (countOf(sorted) - 1))));

    std::nth_element(sorted.begin(), sorted.begin() + index, sorted.end());

    return sorted[index];
}

void normalizeByPercentile(std::vector<float>& values, double fraction) {
    const float reference = percentileOf(values, fraction);

    if (reference <= 0) {
        return;
    }

    for (float& value : values) {
        value = std::min(1.0f, value / reference);
    }
}

// Turns the accumulated centroid sums into means and scales the flux to 0..1.
void finishCurves(VoiceCurves& curves) {
    for (int voice = 0; voice < VOICE_COUNT; voice++) {
        divideCentroidByFlux(curves.centroid[voice], curves.flux[voice]);
        normalizeByPercentile(curves.flux[voice], NORMALIZATION_PERCENTILE);
    }
}

VoiceCurves computeVoiceCurves(const Spectrogram& spectrogram) {
    const std::vector<int> bandVoice = mapBandsToVoices(spectrogram);
    const std::vector<float> bandPitch = mapBandsToVoicePitch(spectrogram, bandVoice);
    VoiceCurves curves = allocateCurves(spectrogram.frameCount, spectrogram.frameRate);
    std::vector<float> fluxRow(spectrogram.bandCount);

    for (int frame = FLUX_LAG_FRAMES; frame < spectrogram.frameCount; frame++) {
        computeFluxRow(spectrogram, frame, fluxRow);
        accumulateFrame(curves, spectrogram, bandVoice, bandPitch, fluxRow, frame);
    }

    finishCurves(curves);

    return curves;
}

std::vector<float> combineNovelty(const VoiceCurves& curves) {
    std::vector<float> novelty(curves.frameCount);

    for (int frame = 0; frame < curves.frameCount; frame++) {
        const double weightedFlux = static_cast<double>(curves.flux[0][frame]) * 1.2 +
                                    curves.flux[1][frame] +
                                    static_cast<double>(curves.flux[2][frame]) * 0.8;

        novelty[frame] = static_cast<float>(weightedFlux);
    }

    return novelty;
}

// ── Peak picking ────────────────────────────────────────────────────────────

bool isLocalMaximum(const std::vector<float>& curve, int frame, int radius) {
    const int from = std::max(0, frame - radius);
    const int to = std::min(countOf(curve) - 1, frame + radius);

    for (int neighbour = from; neighbour <= to; neighbour++) {
        if (curve[neighbour] > curve[frame]) {
            return false;
        }
    }

    return true;
}

float medianAround(const std::vector<float>& curve, int frame, int radius) {
    const int from = std::max(0, frame - radius);
    const int to = std::min(countOf(curve) - 1, frame + radius);
    std::vector<float> window(curve.begin() + from, curve.begin() + to + 1);
    const auto middle = window.begin() + window.size() / 2;

    std::nth_element(window.begin(), middle, window.end());

    return *middle;
}

bool isPeakAt(const std::vector<float>& curve, int frame, int medianRadius, int localRadius) {
    if (curve[frame] <= STATIC_THRESHOLD) {
        return false;
    }

    if (!isLocalMaximum(curve, frame, localRadius)) {
        return false;
    }

    const double median = medianAround(curve, frame, medianRadius);

    return curve[frame] > median * MEDIAN_FACTOR + STATIC_THRESHOLD;
}

std::vector<int> pickPeaks(const std::vector<float>& curve, double frameRate) {
    const int medianRadius = std::max(1, dsp::roundHalfUpToInt(MEDIAN_WINDOW_SEC * frameRate));
    const int localRadius = std::max(1, dsp::roundHalfUpToInt(LOCAL_MAX_RADIUS_SEC * frameRate));
    const int minimumGap = std::max(1, dsp::roundHalfUpToInt(MIN_ONSET_GAP_SEC * frameRate));
    std::vector<int> peaks;

    for (int frame = 0; frame < countOf(curve); frame++) {
        if (!isPeakAt(curve, frame, medianRadius, localRadius)) {
            continue;
        }

        if (!peaks.empty() && frame - peaks.back() < minimumGap) {
            continue;
        }

        peaks.push_back(frame);
    }

    return peaks;
}

// How long the voice keeps ringing after the hit, which decides hold length.
double measureSustain(const std::vector<float>& energy, int frame, double frameRate) {
    const double decayFloor = energy[frame] * SUSTAIN_DECAY_FRACTION;
    const int limit = std::min(countOf(energy) - 1, frame + dsp::roundHalfUpToInt(MAX_SUSTAIN_SEC * frameRate));

    for (int ahead = frame + 1; ahead <= limit; ahead++) {
        if (energy[ahead] >= decayFloor) {
            continue;
        }

        return (ahead - frame) / frameRate;
    }

    return (limit - frame) / frameRate;
}

std::vector<Onset> collectVoiceOnsets(const VoiceCurves& curves, int voiceIndex) {
    const std::vector<float>& flux = curves.flux[voiceIndex];
    std::vector<Onset> onsets;

    for (const int frame : pickPeaks(flux, curves.frameRate)) {
        onsets.push_back(Onset{
            frame / curves.frameRate,
            static_cast<Voice>(voiceIndex),
            flux[frame],
            curves.centroid[voiceIndex][frame],
            measureSustain(curves.energy[voiceIndex], frame, curves.frameRate),
        });
    }

    return onsets;
}

}  // namespace

OnsetDetection detectOnsets(const Spectrogram& spectrogram) {
    const VoiceCurves curves = computeVoiceCurves(spectrogram);
    OnsetDetection detection;

    for (int voiceIndex = 0; voiceIndex < VOICE_COUNT; voiceIndex++) {
        const std::vector<Onset> voiceOnsets = collectVoiceOnsets(curves, voiceIndex);

        detection.onsets.insert(detection.onsets.end(), voiceOnsets.begin(), voiceOnsets.end());
    }

    std::stable_sort(detection.onsets.begin(), detection.onsets.end(), [](const Onset& first, const Onset& second) {
        return first.timeSec < second.timeSec;
    });

    detection.novelty = combineNovelty(curves);
    detection.frameRate = curves.frameRate;

    return detection;
}

}  // namespace synapse
