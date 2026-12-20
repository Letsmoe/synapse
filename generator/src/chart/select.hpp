#pragma once

#include <vector>

#include "chart/difficulty.hpp"
#include "chart/pageGeometry.hpp"
#include "synapse/generator.hpp"

namespace synapse {

inline constexpr double MIN_HOLD_BEATS = 0.75;

// A hold ties up a hand until it releases, and releasing then tapping again
// takes longer than tapping twice, so this floor applies at every difficulty.
// Without it back to back holds are unplayable at the faster settings.
inline constexpr double HOLD_RELEASE_SEC = 0.18;

// One hand cannot tap faster than this. It is all the free hand gets under a
// drag or a build-up hold, and what makes a fast run alternate hands.
inline constexpr double ONE_HAND_MIN_SEC = 0.16;

enum class NoteKind { Tap, Hold, Drag };

// How far across the playfield a drag may run: its hand's own half, the whole
// playfield for a lone sweep in a loud passage, or the outer part of its half
// for one of two sweeps played at once.
enum class DragReach { Half, Whole, Pair };

struct NoteEvent {
    int slot;
    NoteKind kind;
    Voice voice;
    double strength;
    // Hold length in slots; zero for taps and drags.
    int durationSlots;
    int chordSize;
    // Slot offsets of the drag's trailing nodes, relative to slot.
    std::vector<int> dragNodeSlots;
    // Pitch within the register, 0..1, at the drag's head and at each node; empty for other notes.
    std::vector<double> dragPitches;
    DragReach reach;
    // Whether the drag glides through a bridge, bowing across every page whatever its nodes.
    bool isGlide;
};

struct SectionEvents {
    Section section;
    // Long holds over a swell, which the layout reserves before anything else.
    std::vector<NoteEvent> buildUps;
    std::vector<NoteEvent> events;
};

// Selection counts pages at the track's steady speed: where chaos turns its
// pages faster or slower, that changes how the chart reads, not what it plays.
std::vector<SectionEvents> selectEvents(
    const std::vector<GridOnset>& quantized,
    const std::vector<Swell>& swells,
    const std::vector<double>& loudness,
    const std::vector<Section>& sections,
    const DifficultySpec& spec,
    const BeatGrid& grid);

// Whether a section is quiet on average: an intro, a bridge or an outro.
bool isCalm(const Section& section, const std::vector<double>& loudness);

// The longest hold from slot that ends on a half-beat line no later than
// longestSlots on, or 0 when that is shorter than MIN_HOLD_BEATS.
int holdSlotsWithin(int slot, double longestSlots);

double holdClearanceSlots(const DifficultySpec& spec, const BeatGrid& grid);

}  // namespace synapse
