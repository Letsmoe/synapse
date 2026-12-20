#pragma once

#include <vector>

#include "dsp/spectrogram.hpp"
#include "synapse/generator.hpp"

namespace synapse {

// How much is going on at each beat, from 0 in the track's quiet passages to 1
// in its loud ones.
std::vector<double> measureLoudness(const Spectrogram& spectrogram, const BeatGrid& grid);

// Mean level over every band and frame of each beat.
std::vector<double> beatLevels(const Spectrogram& spectrogram, const BeatGrid& grid);

int beatStartFrame(const Spectrogram& spectrogram, const BeatGrid& grid, int beat);

double percentileOf(std::vector<double> values, double share);

}  // namespace synapse
