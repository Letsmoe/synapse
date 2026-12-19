#include "dsp/spectrogram.hpp"

#include <algorithm>
#include <cmath>
#include <numbers>

#include "dsp/fft.hpp"
#include "dsp/numeric.hpp"

namespace synapse {
namespace {

using dsp::countOf;

constexpr int FFT_SIZE = 1024;
constexpr double TARGET_FRAME_RATE = 100;
constexpr double MAX_ANALYSIS_RATE = 24000;

// Log-spaced filterbank matching the SuperFlux onset detector: filters centred
// on musical pitches so that vibrato and slight detuning do not read as onsets.
constexpr int FILTERS_PER_OCTAVE = 24;
constexpr double LOWEST_BAND_HZ = 27.5;
constexpr double HIGHEST_BAND_HZ = 11000;

struct ReducedAudio {
    std::vector<float> samples;
    double sampleRate;
};

struct FilterBank {
    int bandCount;
    std::vector<float> centerHz;
    std::vector<int> startBin;
    std::vector<std::vector<float>> weights;
};

// ── Downsampling ────────────────────────────────────────────────────────────

std::vector<float> halveSampleRate(const std::vector<float>& samples) {
    const int sampleCount = countOf(samples);
    std::vector<float> halved(sampleCount / 2);

    for (int index = 0; index < countOf(halved); index++) {
        const int center = index * 2;
        const double previous = samples[std::max(0, center - 1)];
        const double next = samples[std::min(sampleCount - 1, center + 1)];

        halved[index] = static_cast<float>(previous * 0.25 + samples[center] * 0.5 + next * 0.25);
    }

    return halved;
}

// Onsets carry no information above ~11 kHz, so the signal is halved until it
// is cheap enough to transform. Each halving is preceded by a three tap low
// pass, without which cymbals alias down into the drum bands.
ReducedAudio reduceSampleRate(const std::vector<float>& mono, double sampleRate) {
    ReducedAudio reduced{mono, sampleRate};

    while (reduced.sampleRate > MAX_ANALYSIS_RATE) {
        reduced.samples = halveSampleRate(reduced.samples);
        reduced.sampleRate /= 2;
    }

    return reduced;
}

// ── Filter bank ─────────────────────────────────────────────────────────────

std::vector<double> buildLogSpacedEdges(double lowestHz, double highestHz) {
    const double stepRatio = std::pow(2.0, 1.0 / FILTERS_PER_OCTAVE);
    std::vector<double> edges;

    for (double hz = lowestHz; hz <= highestHz; hz *= stepRatio) {
        edges.push_back(hz);
    }

    return edges;
}

float triangleWeight(double hz, double lowHz, double centerHz, double highHz) {
    if (hz <= lowHz || hz >= highHz) {
        return 0;
    }

    if (hz <= centerHz) {
        return static_cast<float>((hz - lowHz) / (centerHz - lowHz));
    }

    return static_cast<float>((highHz - hz) / (highHz - centerHz));
}

void normalizeToUnitSum(std::vector<float>& weights) {
    double total = 0;

    for (const float weight : weights) {
        total += weight;
    }

    if (total <= 0) {
        return;
    }

    for (float& weight : weights) {
        weight = static_cast<float>(weight / total);
    }
}

void addTriangularFilter(
    FilterBank& bank,
    int band,
    const std::vector<double>& edges,
    double binWidthHz) {
    const int lowBin = static_cast<int>(std::floor(edges[band] / binWidthHz));
    const int highBin = static_cast<int>(std::ceil(edges[band + 2] / binWidthHz));
    const double centerHz = edges[band + 1];
    std::vector<float> weights(std::max(1, highBin - lowBin + 1));

    for (int offset = 0; offset < countOf(weights); offset++) {
        const double binHz = (lowBin + offset) * binWidthHz;

        weights[offset] = triangleWeight(binHz, edges[band], centerHz, edges[band + 2]);
    }

    normalizeToUnitSum(weights);
    bank.startBin[band] = lowBin;
    bank.weights.push_back(std::move(weights));
}

FilterBank buildFilterBank(double sampleRate) {
    const double nyquist = sampleRate / 2;
    const double topHz = std::min(HIGHEST_BAND_HZ, nyquist * 0.95);
    const std::vector<double> edges = buildLogSpacedEdges(LOWEST_BAND_HZ, topHz);
    const int bandCount = std::max(0, countOf(edges) - 2);
    const double binWidthHz = nyquist / (FFT_SIZE / 2);

    FilterBank bank;
    bank.bandCount = bandCount;
    bank.centerHz.assign(bandCount, 0.0f);
    bank.startBin.assign(bandCount, 0);

    for (int band = 0; band < bandCount; band++) {
        bank.centerHz[band] = static_cast<float>(edges[band + 1]);
        addTriangularFilter(bank, band, edges, binWidthHz);
    }

    return bank;
}

double filterEnergy(const std::vector<float>& magnitude, int startBin, const std::vector<float>& weights) {
    double energy = 0;

    for (int offset = 0; offset < countOf(weights); offset++) {
        const int bin = startBin + offset;

        if (bin < 0 || bin >= countOf(magnitude)) {
            continue;
        }

        energy += static_cast<double>(magnitude[bin]) * weights[offset];
    }

    return energy;
}

void applyFilterBank(
    const std::vector<float>& magnitude,
    const FilterBank& bank,
    std::vector<float>& into,
    int rowStart) {
    for (int band = 0; band < bank.bandCount; band++) {
        const double energy = filterEnergy(magnitude, bank.startBin[band], bank.weights[band]);

        into[rowStart + band] = static_cast<float>(std::log10(1 + energy * 100));
    }
}

// ── Framing ─────────────────────────────────────────────────────────────────

int countFrames(int sampleCount, int hopSize) {
    if (sampleCount < FFT_SIZE) {
        return 0;
    }

    return (sampleCount - 1) / hopSize + 1;
}

std::vector<float> buildHannWindow(int size) {
    std::vector<float> window(size);

    for (int index = 0; index < size; index++) {
        window[index] = static_cast<float>(0.5 - 0.5 * std::cos((2 * std::numbers::pi * index) / size));
    }

    return window;
}

// A centred window hangs off both ends of the track, where it reads silence.
float sampleOrSilence(const std::vector<float>& samples, int index) {
    if (index < 0 || index >= countOf(samples)) {
        return 0.0f;
    }

    return samples[index];
}

// Every consumer reads frame f as time f / frameRate, so the window is centred
// there. A window starting at that time puts every onset half a window early.
void applyWindow(
    const std::vector<float>& samples,
    int center,
    const std::vector<float>& window,
    std::vector<float>& into) {
    const int start = center - countOf(window) / 2;

    for (int index = 0; index < countOf(window); index++) {
        into[index] = static_cast<float>(static_cast<double>(sampleOrSilence(samples, start + index)) * window[index]);
    }
}

void fillSpectrogram(
    Spectrogram& spectrogram,
    const std::vector<float>& samples,
    int hopSize,
    const FilterBank& filterBank) {
    const FastFourierTransform transform(FFT_SIZE);
    const std::vector<float> window = buildHannWindow(FFT_SIZE);
    std::vector<float> real(FFT_SIZE);
    std::vector<float> imaginary(FFT_SIZE);
    std::vector<float> magnitude(FFT_SIZE / 2 + 1);

    for (int frame = 0; frame < spectrogram.frameCount; frame++) {
        applyWindow(samples, frame * hopSize, window, real);
        std::fill(imaginary.begin(), imaginary.end(), 0.0f);
        transform.forward(real, imaginary);
        transform.magnitudes(real, imaginary, magnitude);
        applyFilterBank(magnitude, filterBank, spectrogram.data, frame * spectrogram.bandCount);
    }
}

}  // namespace

Spectrogram computeSpectrogram(const std::vector<float>& mono, double sampleRate) {
    const ReducedAudio reduced = reduceSampleRate(mono, sampleRate);
    const int hopSize = std::max(1, dsp::roundHalfUpToInt(reduced.sampleRate / TARGET_FRAME_RATE));
    const FilterBank filterBank = buildFilterBank(reduced.sampleRate);
    const int frameCount = countFrames(countOf(reduced.samples), hopSize);

    Spectrogram spectrogram;
    spectrogram.data.assign(static_cast<std::size_t>(frameCount) * filterBank.bandCount, 0.0f);
    spectrogram.frameCount = frameCount;
    spectrogram.bandCount = filterBank.bandCount;
    spectrogram.bandCenterHz = filterBank.centerHz;
    spectrogram.frameRate = reduced.sampleRate / hopSize;

    fillSpectrogram(spectrogram, reduced.samples, hopSize, filterBank);

    return spectrogram;
}

}  // namespace synapse
