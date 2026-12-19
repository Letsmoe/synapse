#pragma once

#include <vector>

#include "chart/difficulty.hpp"
#include "synapse/generator.hpp"

namespace synapse {

// Every grid position is a whole number of twelfths, the common denominator of 1/3 and 1/4.
inline constexpr int SLOTS_PER_BEAT = 12;

inline constexpr double MIN_HOLD_BEATS = 0.75;

// A hold ties up a hand until it releases, and releasing then tapping again
// takes longer than tapping twice, so this floor applies at every difficulty.
// Without it back to back holds are unplayable at the faster settings.
inline constexpr double HOLD_RELEASE_SEC = 0.18;

enum class NoteKind { Tap, Hold, Drag };

struct NoteEvent {
    int slot;
    NoteKind kind;
    Voice voice;
    double strength;
    double pitchNorm;
    // Hold length in slots; zero for taps and drags.
    int durationSlots;
    int chordSize;
    // Slot offsets of the drag's trailing nodes, relative to slot.
    std::vector<int> dragNodeSlots;
    std::vector<double> dragNodePitch;
};

struct SectionEvents {
    Section section;
    std::vector<NoteEvent> events;
};

std::vector<SectionEvents> selectEvents(
    const std::vector<GridOnset>& quantized,
    const std::vector<Section>& sections,
    const DifficultySpec& spec,
    const BeatGrid& grid);

double holdClearanceSlots(const DifficultySpec& spec, const BeatGrid& grid);

}  // namespace synapse
