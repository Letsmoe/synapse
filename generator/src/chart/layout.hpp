#pragma once

#include <array>
#include <optional>
#include <vector>

#include "chart/pageGeometry.hpp"
#include "chart/select.hpp"
#include "synapse/generator.hpp"

namespace synapse {

enum class Hand { Left = 0, Right = 1 };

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

// Where a hand last played, and the cluster it is building there.
struct HandState {
    // Negative infinity until the hand first plays.
    double lastSlot;
    // Where the hand let go of its last note: a tap's spot, a hold's, a drag's last node.
    double lastX;
    // When it let go: a tap's slot, a hold's end, a drag's last node.
    double letGoSlot;
    std::optional<Voice> lastVoice;
    int clusterSize;
    // Which way along the screen a stair is heading: 1 right, -1 left.
    double clusterDirection;
    int clusterCount;
};

// A hand tied up by a drag or a single hold, from its first slot to its last.
struct BusyHand {
    int fromSlot;
    int toSlot;
    Hand hand;
};

// Through a build-up the free hand plays one long cluster: a column stacked
// in one spot, or a ladder stepping across its half and back. Build-ups take
// the two by turns.
struct BuildUp {
    int fromSlot;
    int toSlot;
    bool isLadder;
};

// Placement carries across section boundaries so the hands never teleport.
struct LayoutState {
    std::vector<Occupancy> occupied;
    // Indexed by Hand.
    std::array<HandState, 2> hands;
    std::vector<BusyHand> busyHands;
    std::vector<BuildUp> buildUps;
    int dragCount;
    // Nonzero while a repeated section is laid out afresh. It swaps the hands
    // and moves the clusters, so the repeat plays differently from its source.
    int variation;
    // Which sweep family the song's first section starts from.
    int songStyle;
    // The section being laid out, which turns the sweep family.
    int sectionIndex;
    // Slots of every note the track is to play, for a drag to see how soon its hand may be wanted again.
    std::vector<int> upcomingSlots;
};

LayoutState newLayoutState(int songStyle);

// Notes with no room left around their moment are dropped from the result.
std::vector<PlacedNote> placeEvents(const std::vector<NoteEvent>& events, const PagedGrid& grid, LayoutState& state);

void rememberPlaced(const PlacedNote& note, const PagedGrid& grid, LayoutState& state);

// Whether an already placed note still clears everything around it. A replayed
// section keeps the notes of its source verbatim, so its first bar can land on
// top of whatever the previous section ended with.
bool placedFits(const PlacedNote& note, const PagedGrid& grid, const LayoutState& state);

bool isOnRight(double x);

// Mirrored about the centre line; 1 - 0.92 rounds to just short of the left edge, so it is clamped back on.
double mirroredX(double x);

// Where the screen is crowded, each hand's cluster of taps that does not line
// up in one column becomes one short drag, straightened from its first tap to
// its last where that line is clear and slow enough to slide, else through the
// taps where they are. Takes the whole chart's notes in time order, holds
// already trimmed, so each line clears what comes after it as well as what
// came before.
std::vector<PlacedNote> chainCrowdedClusters(const std::vector<PlacedNote>& notes, const PagedGrid& grid, double holdClearanceSlots);

// A build-up is held by the kick's hand, so the other hand keeps its taps where they were.
Hand buildUpHand(int slot, const PagedGrid& grid, int variation);

// Lays out a build-up hold at the edge of its hand's side ahead of every other
// note, so the notes leading into it make way for its tail rather than the
// other way round. Leaves the hand's clusters alone: it is idle until then.
std::optional<PlacedNote> reserveHold(const NoteEvent& event, Hand hand, const PagedGrid& grid, LayoutState& state);

// Reserves an already laid out hold, as a mirrored replay brings it back; false if it no longer fits.
bool reservePlaced(const PlacedNote& note, const PagedGrid& grid, LayoutState& state);

}  // namespace synapse
