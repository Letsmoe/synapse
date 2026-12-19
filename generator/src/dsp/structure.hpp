#pragma once

#include <vector>

#include "dsp/spectrogram.hpp"
#include "synapse/generator.hpp"

namespace synapse {

// Splits the track into musically homogeneous sections. Sections are what let
// the generator reuse a chunk of chart when the music itself repeats, which is
// the difference between a chart that reads as authored and one that reads as
// noise.
std::vector<Section> findSections(const Spectrogram& spectrogram, const BeatGrid& grid);

// Beat index modulo four that starts the bar.
int findDownbeatPhase(const Spectrogram& spectrogram, const BeatGrid& grid);

}  // namespace synapse
