#include <vector>

#include "analysis/quantize.hpp"
#include "dsp/loudness.hpp"
#include "dsp/onsets.hpp"
#include "dsp/spectrogram.hpp"
#include "dsp/structure.hpp"
#include "dsp/swells.hpp"
#include "dsp/tempo.hpp"
#include "synapse/generator.hpp"

namespace synapse {
namespace {

AudioAnalysis emptyAnalysis(double durationSec) {
    return AudioAnalysis{durationSec, std::nullopt, {}, {}, {}, {}};
}

}  // namespace

// Everything about the track that does not depend on the difficulty. It is
// derived once and reused for every difficulty, which is what makes switching
// difficulty instant.
AudioAnalysis analyzeAudio(const std::vector<float>& mono, double sampleRate) {
    const double durationSec = mono.size() / sampleRate;
    const Spectrogram spectrogram = computeSpectrogram(mono, sampleRate);

    if (spectrogram.frameCount == 0) {
        return emptyAnalysis(durationSec);
    }

    const OnsetDetection detection = detectOnsets(spectrogram);
    std::optional<BeatGrid> grid = trackBeats(detection.novelty, detection.frameRate, durationSec);

    if (!grid) {
        return emptyAnalysis(durationSec);
    }

    grid->downbeatPhase = findDownbeatPhase(spectrogram, *grid);

    return AudioAnalysis{
        durationSec,
        grid,
        quantizeOnsets(detection.onsets, *grid),
        findSections(spectrogram, *grid),
        findSwells(spectrogram, *grid),
        measureLoudness(spectrogram, *grid),
    };
}

}  // namespace synapse
