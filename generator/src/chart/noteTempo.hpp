#pragma once

#include <vector>

#include "synapse/generator.hpp"

namespace synapse {

// The beat grid that best explains a set of note times.
//
// Notes a charter (or a model trained on charters) placed sit on the music's
// sixteenth or triplet grid far more consistently than an audio beat tracker
// finds the tempo, so the grid is fitted to the notes: every tempo in range is
// scored by how many notes land on its sixteenth grid, minus how many would land
// there by chance. The winner is then folded into a tempo range where a page of
// BEATS_PER_PAGE beats is comfortably readable, and its bar phase is put where
// most notes start a bar.
//
// With too few notes to fit, the grid falls back to 120 BPM from time zero.
BeatGrid gridFromNoteTimes(const std::vector<double>& noteTimesSec, double durationSec);

}  // namespace synapse
