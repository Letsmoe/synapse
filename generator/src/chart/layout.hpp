#pragma once

#include <vector>

#include "chart/difficulty.hpp"
#include "chart/pageGeometry.hpp"
#include "chart/select.hpp"
#include "synapse/generator.hpp"

namespace synapse {

struct DragNode {
    int slot;
    double x;
};

struct PlacedNote {
    int slot;
    NoteKind kind;
    // One x per member; a chord has several, everything else exactly one.
    std::vector<double> xs;
    int durationSlots;
    std::vector<DragNode> dragNodes;
};

// A patch of playfield that is already taken.
struct Occupancy {
    int fromSlot;
    int toSlot;
    ScanYRange scanY;
    double x;
    double halfWidth;
};

// Placement carries across section boundaries so the hand never teleports.
struct LayoutState {
    double previousX;
    int previousSlot;
    std::vector<Occupancy> occupied;
};

LayoutState newLayoutState();

// Notes with no room left around their moment are dropped from the result.
std::vector<PlacedNote> placeEvents(
    const std::vector<NoteEvent>& events,
    const DifficultySpec& spec,
    const BeatGrid& grid,
    LayoutState& state);

void rememberPlaced(const PlacedNote& note, const BeatGrid& grid, LayoutState& state);

// Whether an already placed note still clears everything around it. A replayed
// section keeps the notes of its source verbatim, so its first bar can land on
// top of whatever the previous section ended with.
bool placedFits(const PlacedNote& note, const BeatGrid& grid, const LayoutState& state);

}  // namespace synapse
