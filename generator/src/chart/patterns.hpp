#pragma once

#include <cstddef>
#include <optional>
#include <vector>

#include "synapse/generator.hpp"

namespace synapse {

// How a note belongs to the notes around it, so the layout can keep a pattern whole
// when it has to make room.
struct PatternLink {
    // Part of the same run as the note before it.
    bool joinsPrevious = false;
    // The calling note this one is the mirror image of.
    std::optional<size_t> mirroredNote;
};

struct PatternedNotes {
    std::vector<ModelNote> notes;
    // One per note.
    std::vector<PatternLink> links;
};

// Gives the model's x placements the structure a human charter would: pages pair
// up and the second answers the first with its mirror image, evenly spaced runs
// become straight sweeps (stairs when slower), even zigzags or spirals, and
// two-note chords sit symmetric about the centre. Times, types and durations are
// left as they are. `notes` must be sorted by time; x is in the model's 0..1 range.
PatternedNotes withPatternedPlacement(std::vector<ModelNote> notes, const BeatGrid& grid);

}  // namespace synapse
