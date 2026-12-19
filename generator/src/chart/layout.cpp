#include "chart/layout.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <optional>

#include "chart/mathHelpers.hpp"

namespace synapse {

namespace {

// Notes are drawn at x * screenWidth with a fixed pixel radius, so a note body
// spans a larger share of the playfield on a narrow screen. The margins keep a
// note body fully on screen.
constexpr double PLAYFIELD_MIN_X = 0.08;
constexpr double PLAYFIELD_MAX_X = 0.92;
// Half-widths of what gets drawn, as a share of the playfield. Two things
// clear each other once they are the sum of their half-widths apart, so two
// note bodies need a full body between them and a hold tail, being a narrow
// slab, needs much less.
constexpr double NOTE_HALF_WIDTH = 0.1;
constexpr double HOLD_TAIL_HALF_WIDTH = 0.03;
// Drag nodes are drawn smaller than a tap, so they clear their neighbours at a
// smaller distance. Nodes of the same drag are one gesture and are exempt from
// each other.
constexpr double CHAIN_HALF_WIDTH = NOTE_HALF_WIDTH * 0.62;

// Members of a chord are drawn at the same height, so they need the same
// clearance from each other as any other pair of bodies.
constexpr double CHORD_GAP = NOTE_HALF_WIDTH * 2;

// A note body and its shadow stand about this tall, as a share of the
// playfield. Two notes closer than this vertically need horizontal clearance;
// in between, the two bodies trace an ellipse, which is what requiredGap solves.
constexpr double NOTE_HEIGHT = 0.17;

// Seconds a note is on screen around its own hit time. Two notes further apart
// than this never share the screen, so they may sit at the same height.
constexpr double CO_VISIBLE_SEC = 1.3;

// Candidate anchors are tried outwards from the wanted position in these steps.
constexpr double NUDGE_STEP = 0.04;
constexpr int NUDGE_STEPS = 20;

constexpr double MIN_TRAVEL = 0.1;

// A slow sweep across bars keeps a repetitive section from parking in one spot
// without making any single step unpredictable.
constexpr double DRIFT_PERIOD_BARS = 8;
constexpr double DRIFT_AMPLITUDE = 0.12;
constexpr int SLOTS_PER_BAR = SLOTS_PER_BEAT * 4;

constexpr double DRAG_NODE_PULL_TOWARDS_PITCH = 0.6;

struct VoiceRegion {
    double from;
    double to;
};

struct SlotSpan {
    int fromSlot;
    int toSlot;
};

// Each register gets its own stretch of the playfield, so the kick keeps coming
// from one side and the hats from the other. Within its stretch a note's exact
// position follows the pitch of the sound, which turns a rising melody into a
// rising sweep across the screen.
VoiceRegion voiceRegion(Voice voice) {
    switch (voice) {
        case Voice::Low:
            return {0.1, 0.45};
        case Voice::Mid:
            return {0.25, 0.75};
        case Voice::High:
            return {0.55, 0.9};
    }

    return {0.25, 0.75};
}

double clampToPlayfield(double x) {
    return std::min(PLAYFIELD_MAX_X, std::max(PLAYFIELD_MIN_X, x));
}

double clamp01(double value) {
    if (!std::isfinite(value)) {
        return 0.5;
    }

    return std::min(1.0, std::max(0.0, value));
}

double secondsBetweenSlots(double slotCount, const BeatGrid& grid) {
    return (slotCount / SLOTS_PER_BEAT) * grid.beatPeriodSec;
}

// ── Note geometry ───────────────────────────────────────────────────────────

double chordOffset(int member, int chordSize) {
    return (member - (chordSize - 1) / 2.0) * CHORD_GAP;
}

double chordHalfWidth(int chordSize) {
    return ((chordSize - 1) / 2.0) * CHORD_GAP;
}

std::vector<double> spreadChord(double anchor, int chordSize) {
    std::vector<double> positions;

    for (int member = 0; member < chordSize; member++) {
        positions.push_back(clampToPlayfield(anchor + chordOffset(member, chordSize)));
    }

    return positions;
}

// Keeps the whole chord on screen rather than squashing its outer members.
double clampAnchor(double anchor, int chordSize) {
    const double half = chordHalfWidth(chordSize);

    return std::min(PLAYFIELD_MAX_X - half, std::max(PLAYFIELD_MIN_X + half, anchor));
}

int endSlotOf(const PlacedNote& note) {
    if (!note.dragNodes.empty()) {
        return note.dragNodes.back().slot;
    }

    return note.slot + note.durationSlots;
}

int endSlotOfEvent(const NoteEvent& event) {
    if (!event.dragNodeSlots.empty()) {
        return event.slot + event.dragNodeSlots.back();
    }

    return event.slot + event.durationSlots;
}

// Where the hand ends up once the note is finished.
double restingX(const PlacedNote& note) {
    if (!note.dragNodes.empty()) {
        return note.dragNodes.back().x;
    }

    return note.xs.back();
}

// Triangle wave over bars: predictable to read, but never static.
double driftAt(int slot) {
    const double bars = static_cast<double>(slot) / SLOTS_PER_BAR;
    const double phase = detail::positiveModulo(bars / DRIFT_PERIOD_BARS, 1);

    return (1 - 2 * std::abs(2 * phase - 1)) * DRIFT_AMPLITUDE * 0.5;
}

double targetXFor(Voice voice, double pitchNorm, int slot) {
    const VoiceRegion region = voiceRegion(voice);
    const double withinRegion = region.from + clamp01(pitchNorm) * (region.to - region.from);

    return clampToPlayfield(withinRegion + driftAt(slot));
}

// Caps how far the hand moves between notes. The allowance grows with the gap
// since the last note ended, so a burst stays local, a note after a rest may
// cross the field, and a note after a long hold is measured from the release.
double withinReach(
    double target,
    int slot,
    const DifficultySpec& spec,
    const BeatGrid& grid,
    const LayoutState& state) {
    const double gapSeconds = secondsBetweenSlots(slot - state.previousSlot, grid);
    const double allowance = std::max(MIN_TRAVEL, spec.handSpeedPerSecond * gapSeconds);
    const double travel = target - state.previousX;

    if (std::abs(travel) <= allowance) {
        return clampToPlayfield(target);
    }

    return clampToPlayfield(state.previousX + detail::signOf(travel) * allowance);
}

// ── Overlap ─────────────────────────────────────────────────────────────────

bool sharesTheScreen(const Occupancy& taken, const SlotSpan& span, const BeatGrid& grid) {
    const int slotGap = std::max({0, taken.fromSlot - span.toSlot, span.fromSlot - taken.toSlot});

    return secondsBetweenSlots(slotGap, grid) < CO_VISIBLE_SEC;
}

// Horizontal clearance a note needs from something already drawn, at a given
// vertical separation. Level with it they must be a full pair of half-widths
// apart; a note body's height above it they may share an x.
double requiredGap(double heightGap, double halfWidth, const Occupancy& taken) {
    const double closeness = 1 - (heightGap / NOTE_HEIGHT) * (heightGap / NOTE_HEIGHT);

    return (halfWidth + taken.halfWidth) * std::sqrt(std::max(0.0, closeness));
}

// Negative when some note already on screen sits too close to this position.
double worstClearance(
    double x,
    double half,
    const SlotSpan& span,
    double halfWidth,
    const BeatGrid& grid,
    const LayoutState& state) {
    const ScanYRange scanY = scanYRange(span.fromSlot, span.toSlot, pageTurnsOf(grid));
    double worst = std::numeric_limits<double>::infinity();

    for (const Occupancy& taken : state.occupied) {
        if (!sharesTheScreen(taken, span, grid)) continue;

        const double heightGap = scanYGap(taken.scanY, scanY);

        if (heightGap >= NOTE_HEIGHT) continue;

        const double clearance = std::abs(taken.x - x) - half - requiredGap(heightGap, halfWidth, taken);

        worst = std::min(worst, clearance);
    }

    return worst;
}

// The wanted position first, then alternating outwards from it.
std::vector<double> candidateAnchors(double anchor, int chordSize) {
    std::vector<double> anchors = {clampAnchor(anchor, chordSize)};

    for (int step = 1; step <= NUDGE_STEPS; step++) {
        anchors.push_back(clampAnchor(anchor + step * NUDGE_STEP, chordSize));
        anchors.push_back(clampAnchor(anchor - step * NUDGE_STEP, chordSize));
    }

    return anchors;
}

// Two notes drawn on top of each other are unreadable and unhittable, so the
// anchor moves to the nearest position that clears every note still on screen
// around it. This overrides the reach budget, which is a comfort heuristic
// rather than a correctness one.
std::optional<double> avoidOverlap(
    double anchor,
    const NoteEvent& event,
    const BeatGrid& grid,
    const LayoutState& state) {
    const SlotSpan span = {event.slot, endSlotOfEvent(event)};
    const double half = chordHalfWidth(event.chordSize);

    for (const double candidate : candidateAnchors(anchor, event.chordSize)) {
        if (worstClearance(candidate, half, span, NOTE_HALF_WIDTH, grid, state) >= 0) {
            return candidate;
        }
    }

    return std::nullopt;
}

// The nearest position at which one drawn thing clears everything around it.
std::optional<double> clearPosition(
    double wanted,
    int slot,
    double halfWidth,
    const BeatGrid& grid,
    const LayoutState& state) {
    const SlotSpan span = {slot, slot};

    for (const double candidate : candidateAnchors(wanted, 1)) {
        if (worstClearance(candidate, 0, span, halfWidth, grid, state) >= 0) {
            return candidate;
        }
    }

    return std::nullopt;
}

bool nodeFits(const DragNode& node, const BeatGrid& grid, const LayoutState& state) {
    const SlotSpan span = {node.slot, node.slot};

    return worstClearance(node.x, 0, span, CHAIN_HALF_WIDTH, grid, state) >= 0;
}

// ── Occupancy ───────────────────────────────────────────────────────────────

void registerHoldTail(const PlacedNote& note, const PageTurns& turns, LayoutState& state) {
    if (note.durationSlots <= 0) {
        return;
    }

    const int endSlot = note.slot + note.durationSlots;

    state.occupied.push_back({
        .fromSlot = note.slot,
        .toSlot = endSlot,
        .scanY = scanYRange(note.slot, endSlot, turns),
        .x = note.xs.front(),
        .halfWidth = HOLD_TAIL_HALF_WIDTH,
    });
}

// A note claims a body-sized patch where it sits. A hold claims that patch too,
// plus the narrow slab its tail runs down.
void registerOccupancy(const PlacedNote& note, const BeatGrid& grid, LayoutState& state) {
    const PageTurns turns = pageTurnsOf(grid);
    const ScanYRange headY = scanYRange(note.slot, note.slot, turns);

    for (const double x : note.xs) {
        state.occupied.push_back({note.slot, note.slot, headY, x, NOTE_HALF_WIDTH});
    }

    registerHoldTail(note, turns, state);

    for (const DragNode& node : note.dragNodes) {
        const ScanYRange nodeY = scanYRange(node.slot, node.slot, turns);

        state.occupied.push_back({node.slot, node.slot, nodeY, node.x, CHAIN_HALF_WIDTH});
    }
}

void pruneOccupancy(int slot, const BeatGrid& grid, LayoutState& state) {
    const double windowSlots = (CO_VISIBLE_SEC / grid.beatPeriodSec) * SLOTS_PER_BEAT;

    std::erase_if(state.occupied, [&](const Occupancy& taken) {
        return taken.toSlot < slot - windowSlots;
    });
}

// ── Drags ───────────────────────────────────────────────────────────────────

// Drag nodes stay near the head so the sweep reads as one gesture.
double dragNodeX(const VoiceRegion& region, double pitchNorm, double headX) {
    const double fromPitch = region.from + clamp01(pitchNorm) * (region.to - region.from);

    return clampToPlayfield(headX + (fromPitch - headX) * DRAG_NODE_PULL_TOWARDS_PITCH);
}

std::optional<DragNode> placeDragNode(
    const NoteEvent& event,
    size_t index,
    const VoiceRegion& region,
    double headX,
    const BeatGrid& grid,
    const LayoutState& state) {
    const int slot = event.slot + event.dragNodeSlots[index];
    const double wanted = dragNodeX(region, event.dragNodePitch[index], headX);
    const std::optional<double> x = clearPosition(wanted, slot, CHAIN_HALF_WIDTH, grid, state);

    if (!x.has_value()) {
        return std::nullopt;
    }

    return DragNode{slot, x.value()};
}

// Returns nothing when a node has nowhere clear to go. The sweep is one
// gesture, so a chart with a node buried under another note is worse than no
// sweep.
std::optional<std::vector<DragNode>> placeDragNodes(
    const NoteEvent& event,
    double headX,
    const BeatGrid& grid,
    const LayoutState& state) {
    std::vector<DragNode> nodes;

    if (event.kind != NoteKind::Drag) {
        return nodes;
    }

    const VoiceRegion region = voiceRegion(event.voice);

    for (size_t index = 0; index < event.dragNodeSlots.size(); index++) {
        const std::optional<DragNode> node = placeDragNode(event, index, region, headX, grid, state);

        if (!node.has_value()) {
            return std::nullopt;
        }

        nodes.push_back(node.value());
    }

    return nodes;
}

// ── Placement ───────────────────────────────────────────────────────────────

std::optional<PlacedNote> buildPlacedNote(
    const NoteEvent& event,
    double anchor,
    const BeatGrid& grid,
    const LayoutState& state) {
    std::optional<std::vector<DragNode>> dragNodes = placeDragNodes(event, anchor, grid, state);

    if (!dragNodes.has_value()) {
        return std::nullopt;
    }

    return PlacedNote{
        .slot = event.slot,
        .kind = event.kind,
        .xs = spreadChord(anchor, event.chordSize),
        .durationSlots = event.durationSlots,
        .dragNodes = std::move(dragNodes.value()),
    };
}

// Returns nothing when the playfield has no room left around this moment. A
// note drawn under another one cannot be read or hit, so dropping it is better
// than placing it.
std::optional<PlacedNote> placeEvent(
    const NoteEvent& event,
    const DifficultySpec& spec,
    const BeatGrid& grid,
    LayoutState& state) {
    const double target = targetXFor(event.voice, event.pitchNorm, event.slot);
    const double reachable = withinReach(target, event.slot, spec, grid, state);
    const std::optional<double> anchor = avoidOverlap(reachable, event, grid, state);

    if (!anchor.has_value()) {
        return std::nullopt;
    }

    std::optional<PlacedNote> note = buildPlacedNote(event, anchor.value(), grid, state);

    if (!note.has_value()) {
        return std::nullopt;
    }

    rememberPlaced(note.value(), grid, state);

    return note;
}

}  // namespace

LayoutState newLayoutState() {
    return LayoutState{.previousX = 0.5, .previousSlot = -SLOTS_PER_BAR, .occupied = {}};
}

std::vector<PlacedNote> placeEvents(
    const std::vector<NoteEvent>& events,
    const DifficultySpec& spec,
    const BeatGrid& grid,
    LayoutState& state) {
    std::vector<PlacedNote> placed;

    for (const NoteEvent& event : events) {
        std::optional<PlacedNote> note = placeEvent(event, spec, grid, state);

        if (!note.has_value()) continue;

        placed.push_back(std::move(note.value()));
    }

    return placed;
}

void rememberPlaced(const PlacedNote& note, const BeatGrid& grid, LayoutState& state) {
    registerOccupancy(note, grid, state);
    pruneOccupancy(note.slot, grid, state);

    state.previousX = restingX(note);
    state.previousSlot = endSlotOf(note);
}

bool placedFits(const PlacedNote& note, const BeatGrid& grid, const LayoutState& state) {
    const SlotSpan span = {note.slot, endSlotOf(note)};

    for (const double x : note.xs) {
        if (worstClearance(x, 0, span, NOTE_HALF_WIDTH, grid, state) < 0) {
            return false;
        }
    }

    for (const DragNode& node : note.dragNodes) {
        if (!nodeFits(node, grid, state)) {
            return false;
        }
    }

    return true;
}

}  // namespace synapse
