#pragma once

#include <vector>

#include "synapse/generator.hpp"

namespace synapse {

inline constexpr Difficulty ALL_DIFFICULTIES[] = {
    Difficulty::Easy, Difficulty::Normal, Difficulty::Hard, Difficulty::Expert, Difficulty::Chaos,
};

// What separates one difficulty from the next. Difficulty is expressed as which
// layers of the music get mapped and how finely, not as a random pattern level:
// an easy chart is the kick drum on the beat, a hard chart adds the snare and
// the hats, and only the top difficulties chase sixteenths and triplets.
struct DifficultySpec {
    std::vector<Voice> voices;
    std::vector<int> allowedSubdivisions;
    // Density target the ranked selection aims at, before section scaling.
    double targetNotesPerSecond;
    double minNoteIntervalSec;
    int maxNotesPerTick;
    bool allowHolds;
    // Ceiling on the share of a section's notes that may be holds.
    double holdShare;
    bool allowDrags;
    // Fewest notes of a steady stream that one sweep takes; shorter runs stay taps.
    int minDragNotes;
    // Ceiling on the share of a section's note budget that drag nodes may take.
    double dragShare;
    // Combined strength a grid position needs before it widens into a chord.
    double chordStrength;
    // Ceiling on the share of a section's slots that may play as chords.
    double chordShare;
    // Whether pages may turn faster in loud sections and slower in quiet ones.
    bool changesPageSpeed;
    // Whether a bridge glides: long, slow drags across whole pages rather than taps.
    bool glidesBridges;
};

const DifficultySpec& specForDifficulty(Difficulty difficulty);

const char* difficultyName(Difficulty difficulty);

}  // namespace synapse
