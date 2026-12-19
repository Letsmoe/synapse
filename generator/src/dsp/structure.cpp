#include "dsp/structure.hpp"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <limits>

#include "dsp/numeric.hpp"

namespace synapse {
namespace {

using dsp::countOf;

constexpr int COARSE_BAND_COUNT = 16;

// Half width of the checkerboard kernel that turns the self-similarity matrix
// into a boundary novelty curve.
constexpr int KERNEL_BEATS = 8;

constexpr int BEATS_PER_BAR = 4;
constexpr int MIN_SECTION_BARS = 4;
constexpr double REPEAT_SIMILARITY = 0.93;

// A beat quieter than this share of the median beat counts as silence. A bar
// that runs into silence only says where the music starts, and its jump from
// silence to sound would outweigh every real bar line.
constexpr double AUDIBLE_SHARE = 0.25;

struct BeatFeatures {
    // COARSE_BAND_COUNT values per beat, L2 normalised for cosine similarity.
    std::vector<float> shape;
    // Summed band energy per beat, scaled so the loudest beat is 1.
    std::vector<float> loudness;
    int beatCount;
};

// ── Beat-synchronous features ───────────────────────────────────────────────

int beatStartFrame(const Spectrogram& spectrogram, const BeatGrid& grid, int beat) {
    const double timeSec = grid.firstBeatSec + beat * grid.beatPeriodSec;
    const int frame = dsp::roundHalfUpToInt(timeSec * spectrogram.frameRate);

    return std::max(0, std::min(spectrogram.frameCount, frame));
}

void addFrameToCoarseBands(const Spectrogram& spectrogram, int frame, std::vector<float>& shape, int offset) {
    const double bandsPerGroup = static_cast<double>(spectrogram.bandCount) / COARSE_BAND_COUNT;

    for (int band = 0; band < spectrogram.bandCount; band++) {
        const int group = std::min(COARSE_BAND_COUNT - 1, static_cast<int>(std::floor(band / bandsPerGroup)));

        shape[offset + group] += bandValue(spectrogram, frame, band);
    }
}

void scaleRange(std::vector<float>& values, int offset, int length, double factor) {
    for (int index = 0; index < length; index++) {
        values[offset + index] = static_cast<float>(values[offset + index] * factor);
    }
}

double sumRange(const std::vector<float>& values, int offset, int length) {
    double total = 0;

    for (int index = 0; index < length; index++) {
        total += values[offset + index];
    }

    return total;
}

double sumOfSquares(const std::vector<float>& values, int offset, int length) {
    double total = 0;

    for (int index = 0; index < length; index++) {
        total += static_cast<double>(values[offset + index]) * values[offset + index];
    }

    return total;
}

void normalizeRangeToUnitLength(std::vector<float>& values, int offset, int length) {
    const double magnitude = std::sqrt(sumOfSquares(values, offset, length));

    if (magnitude <= 0) {
        return;
    }

    scaleRange(values, offset, length, 1 / magnitude);
}

void averageFramesIntoBeat(const Spectrogram& spectrogram, int from, int to, BeatFeatures& features, int beat) {
    const int offset = beat * COARSE_BAND_COUNT;
    const int frameCount = std::max(1, to - from);

    for (int frame = from; frame < to; frame++) {
        addFrameToCoarseBands(spectrogram, frame, features.shape, offset);
    }

    scaleRange(features.shape, offset, COARSE_BAND_COUNT, 1.0 / frameCount);
    features.loudness[beat] = static_cast<float>(sumRange(features.shape, offset, COARSE_BAND_COUNT));
    normalizeRangeToUnitLength(features.shape, offset, COARSE_BAND_COUNT);
}

void normalizeLoudness(std::vector<float>& loudness) {
    float peak = 0;

    for (const float value : loudness) {
        peak = std::max(peak, value);
    }

    if (peak <= 0) {
        return;
    }

    for (float& value : loudness) {
        value /= peak;
    }
}

BeatFeatures computeBeatFeatures(const Spectrogram& spectrogram, const BeatGrid& grid) {
    const int beatCount = grid.beatCount;
    BeatFeatures features;
    features.shape.assign(static_cast<std::size_t>(beatCount) * COARSE_BAND_COUNT, 0.0f);
    features.loudness.assign(beatCount, 0.0f);
    features.beatCount = beatCount;

    for (int beat = 0; beat < beatCount; beat++) {
        const int from = beatStartFrame(spectrogram, grid, beat);
        const int to = beatStartFrame(spectrogram, grid, beat + 1);

        averageFramesIntoBeat(spectrogram, from, to, features, beat);
    }

    normalizeLoudness(features.loudness);

    return features;
}

double beatSimilarity(const BeatFeatures& features, int first, int second) {
    const int firstOffset = first * COARSE_BAND_COUNT;
    const int secondOffset = second * COARSE_BAND_COUNT;
    double dot = 0;

    for (int index = 0; index < COARSE_BAND_COUNT; index++) {
        dot += static_cast<double>(features.shape[firstOffset + index]) * features.shape[secondOffset + index];
    }

    return dot;
}

// ── Boundaries ──────────────────────────────────────────────────────────────

double rowSimilarity(const BeatFeatures& features, int beat, int startSecond) {
    double total = 0;

    for (int offset = 0; offset < KERNEL_BEATS; offset++) {
        total += beatSimilarity(features, beat, startSecond + offset);
    }

    return total;
}

// Mean similarity between every beat of one KERNEL_BEATS block and every beat of another.
double blockSimilarity(const BeatFeatures& features, int startFirst, int startSecond) {
    double total = 0;

    for (int offset = 0; offset < KERNEL_BEATS; offset++) {
        total += rowSimilarity(features, startFirst + offset, startSecond);
    }

    return total / (KERNEL_BEATS * KERNEL_BEATS);
}

double checkerboardAt(const BeatFeatures& features, int beat) {
    const int before = beat - KERNEL_BEATS;
    const double sameSide = blockSimilarity(features, before, before) + blockSimilarity(features, beat, beat);
    const double acrossSides = blockSimilarity(features, before, beat);

    return std::max(0.0, sameSide / 2 - acrossSides);
}

std::vector<float> computeBoundaryNovelty(const BeatFeatures& features) {
    std::vector<float> novelty(features.beatCount, 0.0f);

    for (int beat = KERNEL_BEATS; beat < features.beatCount - KERNEL_BEATS; beat++) {
        novelty[beat] = static_cast<float>(checkerboardAt(features, beat));
    }

    return novelty;
}

double meanOf(const std::vector<float>& values) {
    double total = 0;

    for (const float value : values) {
        total += value;
    }

    return total / std::max(1, countOf(values));
}

std::vector<int> pickNoveltyPeaks(const std::vector<float>& novelty, int minimumGap) {
    const double threshold = meanOf(novelty) * 1.4;
    std::vector<int> peaks;

    for (int beat = 1; beat < countOf(novelty) - 1; beat++) {
        if (novelty[beat] < threshold) {
            continue;
        }

        if (novelty[beat] < novelty[beat - 1] || novelty[beat] < novelty[beat + 1]) {
            continue;
        }

        if (!peaks.empty() && beat - peaks.back() < minimumGap) {
            continue;
        }

        peaks.push_back(beat);
    }

    return peaks;
}

// Sections that start mid-bar read as mistakes, so boundaries move to a downbeat.
int snapToBarStart(int beat, const BeatGrid& grid) {
    const int sinceDownbeat = beat - grid.downbeatPhase;
    const int bars = dsp::roundHalfUpToInt(static_cast<double>(sinceDownbeat) / BEATS_PER_BAR);

    return std::max(0, grid.downbeatPhase + bars * BEATS_PER_BAR);
}

std::vector<int> dedupeBoundaries(std::vector<int> boundaries, int minimumGap) {
    std::sort(boundaries.begin(), boundaries.end());
    boundaries.erase(std::unique(boundaries.begin(), boundaries.end()), boundaries.end());

    std::vector<int> kept = {boundaries.front()};

    for (int index = 1; index < countOf(boundaries); index++) {
        if (boundaries[index] - kept.back() < minimumGap) {
            continue;
        }

        kept.push_back(boundaries[index]);
    }

    kept.back() = boundaries.back();

    return kept;
}

// Foote's checkerboard novelty: a boundary is a beat where everything before it
// resembles itself, everything after resembles itself, and the two halves do
// not resemble each other.
std::vector<int> findBoundaries(const BeatFeatures& features, const BeatGrid& grid) {
    const std::vector<float> novelty = computeBoundaryNovelty(features);
    const int minimumGap = MIN_SECTION_BARS * BEATS_PER_BAR;
    std::vector<int> boundaries = {0};

    for (const int beat : pickNoveltyPeaks(novelty, minimumGap)) {
        boundaries.push_back(snapToBarStart(beat, grid));
    }

    boundaries.push_back(features.beatCount);

    return dedupeBoundaries(boundaries, minimumGap);
}

// ── Sections and repeats ────────────────────────────────────────────────────

double meanLoudness(const BeatFeatures& features, int startBeat, int endBeat) {
    double total = 0;

    for (int beat = startBeat; beat < endBeat; beat++) {
        total += features.loudness[beat];
    }

    return total / std::max(1, endBeat - startBeat);
}

std::vector<Section> buildSections(const std::vector<int>& boundaries, const BeatFeatures& features) {
    std::vector<Section> sections;

    for (int index = 0; index + 1 < countOf(boundaries); index++) {
        const int startBeat = boundaries[index];
        const int endBeat = boundaries[index + 1];

        sections.push_back(Section{startBeat, endBeat, meanLoudness(features, startBeat, endBeat), -1});
    }

    return sections;
}

int sectionLength(const Section& section) {
    return section.endBeat - section.startBeat;
}

// The last section of a track runs to wherever the audio ends, so an exact
// length match would rule out the very repeats that matter most.
bool lengthsAreComparable(const Section& first, const Section& second) {
    return std::abs(sectionLength(first) - sectionLength(second)) <= BEATS_PER_BAR;
}

double sectionSimilarity(const BeatFeatures& features, const Section& first, const Section& second) {
    const int length = std::min(sectionLength(first), sectionLength(second));
    double total = 0;

    for (int offset = 0; offset < length; offset++) {
        total += beatSimilarity(features, first.startBeat + offset, second.startBeat + offset);
    }

    return total / std::max(1, length);
}

int findEarlierMatch(const std::vector<Section>& sections, int index, const BeatFeatures& features) {
    const Section& section = sections[index];

    for (int earlier = 0; earlier < index; earlier++) {
        if (sections[earlier].repeatOfIndex >= 0) {
            continue;
        }

        if (!lengthsAreComparable(sections[earlier], section)) {
            continue;
        }

        if (sectionSimilarity(features, sections[earlier], section) < REPEAT_SIMILARITY) {
            continue;
        }

        return earlier;
    }

    return -1;
}

// A section that sounds like an earlier one of the same length gets that
// section's chart copied onto it, so a returning chorus plays the same notes.
void markRepeats(std::vector<Section>& sections, const BeatFeatures& features) {
    for (int index = 1; index < countOf(sections); index++) {
        sections[index].repeatOfIndex = findEarlierMatch(sections, index, features);
    }
}

Section wholeTrackSection(const BeatFeatures& features) {
    return Section{0, features.beatCount, 1, -1};
}

// ── Downbeat ────────────────────────────────────────────────────────────────

// Mean band values over each beat, beat-major.
struct BeatSpectra {
    std::vector<double> values;
    int beatCount;
    int bandCount;
};

void addFrameInto(const Spectrogram& spectrogram, int frame, std::vector<double>& values, int offset) {
    for (int band = 0; band < spectrogram.bandCount; band++) {
        values[offset + band] += bandValue(spectrogram, frame, band);
    }
}

void averageBeatSpectrum(const Spectrogram& spectrogram, const BeatGrid& grid, int beat, BeatSpectra& spectra) {
    const int from = beatStartFrame(spectrogram, grid, beat);
    const int to = beatStartFrame(spectrogram, grid, beat + 1);
    const int offset = beat * spectra.bandCount;
    const int frameCount = std::max(1, to - from);

    for (int frame = from; frame < to; frame++) {
        addFrameInto(spectrogram, frame, spectra.values, offset);
    }

    for (int band = 0; band < spectra.bandCount; band++) {
        spectra.values[offset + band] /= frameCount;
    }
}

BeatSpectra computeBeatSpectra(const Spectrogram& spectrogram, const BeatGrid& grid) {
    BeatSpectra spectra{
        std::vector<double>(static_cast<size_t>(grid.beatCount) * spectrogram.bandCount, 0.0),
        grid.beatCount,
        spectrogram.bandCount,
    };

    for (int beat = 0; beat < grid.beatCount; beat++) {
        averageBeatSpectrum(spectrogram, grid, beat, spectra);
    }

    return spectra;
}

double beatValue(const BeatSpectra& spectra, int beat, int band) {
    return spectra.values[beat * spectra.bandCount + band];
}

double spectrumTotal(const BeatSpectra& spectra, int beat) {
    double total = 0;

    for (int band = 0; band < spectra.bandCount; band++) {
        total += beatValue(spectra, beat, band);
    }

    return total;
}

double medianOf(std::vector<double> values) {
    if (values.empty()) {
        return 0;
    }

    std::sort(values.begin(), values.end());

    return values[values.size() / 2];
}

std::vector<bool> audibleBeats(const BeatSpectra& spectra) {
    std::vector<double> loudness;

    for (int beat = 0; beat < spectra.beatCount; beat++) {
        loudness.push_back(spectrumTotal(spectra, beat));
    }

    const double threshold = medianOf(loudness) * AUDIBLE_SHARE;
    std::vector<bool> audible;

    for (const double value : loudness) {
        audible.push_back(value >= threshold);
    }

    return audible;
}

bool barIsAudible(const std::vector<bool>& audible, int barStart) {
    for (int beat = barStart; beat < barStart + BEATS_PER_BAR; beat++) {
        if (!audible[beat]) {
            return false;
        }
    }

    return true;
}

double distanceBetweenHalves(const BeatSpectra& spectra, int barStart) {
    double sumOfSquares = 0;

    for (int band = 0; band < spectra.bandCount; band++) {
        const double firstHalf = (beatValue(spectra, barStart, band) + beatValue(spectra, barStart + 1, band)) / 2;
        const double secondHalf = (beatValue(spectra, barStart + 2, band) + beatValue(spectra, barStart + 3, band)) / 2;
        const double difference = firstHalf - secondHalf;

        sumOfSquares += difference * difference;
    }

    return std::sqrt(sumOfSquares);
}

// Infinite when no whole bar at this phase is audible.
double meanDistanceBetweenHalves(const BeatSpectra& spectra, const std::vector<bool>& audible, int phase) {
    double total = 0;
    int barCount = 0;

    for (int start = phase; start + BEATS_PER_BAR <= spectra.beatCount; start += BEATS_PER_BAR) {
        if (!barIsAudible(audible, start)) {
            continue;
        }

        total += distanceBetweenHalves(spectra, start);
        barCount++;
    }

    if (barCount == 0) {
        return std::numeric_limits<double>::infinity();
    }

    return total / barCount;
}

}  // namespace

std::vector<Section> findSections(const Spectrogram& spectrogram, const BeatGrid& grid) {
    const BeatFeatures features = computeBeatFeatures(spectrogram, grid);

    if (features.beatCount < MIN_SECTION_BARS * BEATS_PER_BAR * 2) {
        return {wholeTrackSection(features)};
    }

    const std::vector<int> boundaries = findBoundaries(features, grid);
    std::vector<Section> sections = buildSections(boundaries, features);

    markRepeats(sections, features);

    return sections;
}

// The phase where a bar's two halves sound most alike. Chords and the
// arrangement change on bar lines, so the halves of one bar share them while
// halves either side of a bar line do not. Nothing is assumed about which drum
// lands on the downbeat.
int findDownbeatPhase(const Spectrogram& spectrogram, const BeatGrid& grid) {
    const BeatSpectra spectra = computeBeatSpectra(spectrogram, grid);
    const std::vector<bool> audible = audibleBeats(spectra);
    int bestPhase = 0;
    double bestDistance = std::numeric_limits<double>::infinity();

    for (int phase = 0; phase < BEATS_PER_BAR; phase++) {
        const double distance = meanDistanceBetweenHalves(spectra, audible, phase);

        if (distance >= bestDistance) {
            continue;
        }

        bestDistance = distance;
        bestPhase = phase;
    }

    return bestPhase;
}

}  // namespace synapse
