// Charts from notes the learned model placed: fit a beat grid to the notes,
// snap near-grid notes onto it, and lay them out with the same collision
// geometry the procedural generator uses.

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <iterator>
#include <optional>
#include <utility>
#include <vector>

#include "chart/chart.hpp"
#include "chart/layout.hpp"
#include "chart/mathHelpers.hpp"
#include "chart/noteTempo.hpp"
#include "chart/pageGeometry.hpp"
#include "chart/patterns.hpp"
#include "synapse/generator.hpp"

namespace synapse {

namespace {

using detail::roundHalfUpToInt;

// Model x spans 0..1; drawn notes need a margin to stay fully on screen.
constexpr double PLAYFIELD_MIN_X = 0.08;
constexpr double PLAYFIELD_MAX_X = 0.92;

// A note within this distance of a grid slot is moved onto it.
constexpr double SNAP_TOLERANCE_SEC = 0.025;

constexpr double NUDGE_STEP = 0.04;
// Right and left in turn, so enough to cross the whole playfield either way.
constexpr int NUDGE_STEPS = 42;

// Slack for a run whose outermost note sits exactly on the playfield's edge.
constexpr double ROUNDING_TOLERANCE = 1e-9;

// A run that finds no room as it is gets narrowed or widened, then flipped (negative). Tried in this order.
constexpr double RUN_STRETCHES[] = {1, 0.85, 1.2, 0.7, -1, -0.85, -1.2, -0.7};

// Holds shorter than this many beats are hard to tell from taps and become taps.
// Slightly under one beat, so a one-beat hold survives the model's 50 ms duration steps.
constexpr double MINIMUM_HOLD_BEATS = 0.9;

// Chain nodes sit a sixteenth apart.
constexpr int CHAIN_NODE_SPACING_SLOTS = 3;

struct TimedSlot {
    int slot;
    int tick;
};

double playfieldX(double modelX) {
    const double clamped = std::min(1.0, std::max(0.0, modelX));

    return PLAYFIELD_MIN_X + clamped * (PLAYFIELD_MAX_X - PLAYFIELD_MIN_X);
}

double clampToPlayfield(double x) {
    return std::min(PLAYFIELD_MAX_X, std::max(PLAYFIELD_MIN_X, x));
}

double slotSec(int slot, const BeatGrid& grid) {
    return grid.firstBeatSec + static_cast<double>(slot) / SLOTS_PER_BEAT * grid.beatPeriodSec;
}

// The slot is used for layout geometry; the tick is the note's time in the
// chart, on the grid when the note is close to it and exact otherwise.
TimedSlot timedSlotOf(double timeSec, const BeatGrid& grid) {
    const int slot = roundHalfUpToInt((timeSec - grid.firstBeatSec) / grid.beatPeriodSec * SLOTS_PER_BEAT);

    if (std::abs(slotSec(slot, grid) - timeSec) <= SNAP_TOLERANCE_SEC) {
        return TimedSlot{.slot = slot, .tick = offsetTicksOf(grid) + slot * TICKS_PER_SLOT};
    }

    return TimedSlot{.slot = slot, .tick = roundHalfUpToInt(timeSec / secondsPerTick(grid.bpm))};
}

int durationSlotsOf(double durationSec, const BeatGrid& grid) {
    return std::max(0, roundHalfUpToInt(durationSec / grid.beatPeriodSec * SLOTS_PER_BEAT));
}

// x along a chain's path at `fraction` of its length, interpolated between the
// evenly spaced path points.
double pathXAt(const ModelNote& note, double fraction) {
    if (note.pathX.size() < 2) {
        return note.x;
    }

    const double position = fraction * static_cast<double>(note.pathX.size() - 1);
    const size_t lower = std::min(static_cast<size_t>(position), note.pathX.size() - 2);
    const double weight = position - static_cast<double>(lower);

    return note.pathX[lower] * (1 - weight) + note.pathX[lower + 1] * weight;
}

std::vector<DragNode> chainNodes(const ModelNote& note, int headSlot, int durationSlots) {
    const int nodeCount = std::max(2, durationSlots / CHAIN_NODE_SPACING_SLOTS);
    std::vector<DragNode> nodes;

    for (int node = 1; node <= nodeCount; node++) {
        const double fraction = static_cast<double>(node) / nodeCount;
        const int slot = headSlot + roundHalfUpToInt(fraction * std::max(durationSlots, nodeCount));
        nodes.push_back(DragNode{.slot = slot, .x = playfieldX(pathXAt(note, fraction))});
    }

    return nodes;
}

// The layout's view of a note; flicks take the room of a tap.
PlacedNote placedNoteOf(const ModelNote& note, int slot, const BeatGrid& grid) {
    PlacedNote placed = {.slot = slot, .kind = NoteKind::Tap, .xs = {playfieldX(note.x)}, .durationSlots = 0, .dragNodes = {}};
    const int durationSlots = durationSlotsOf(note.durationSec, grid);

    if (note.type == NoteType::Hold && durationSlots > 0) {
        placed.kind = NoteKind::Hold;
        placed.durationSlots = durationSlots;
    }

    if (note.type == NoteType::Chain) {
        placed.kind = NoteKind::Drag;
        placed.xs = {playfieldX(pathXAt(note, 0))};
        placed.dragNodes = chainNodes(note, slot, durationSlots);
    }

    return placed;
}

PlacedNote shiftedSideways(const PlacedNote& note, double offset) {
    PlacedNote shifted = note;

    for (double& x : shifted.xs) {
        x = clampToPlayfield(x + offset);
    }

    for (DragNode& node : shifted.dragNodes) {
        node.x = clampToPlayfield(node.x + offset);
    }

    return shifted;
}

// The offset of the given nudge: none first, then alternately right and left in growing steps.
double nudgeOffset(int step) {
    const double distance = NUDGE_STEP * ((step + 1) / 2);

    return distance * detail::signOf((step % 2) - 0.5);
}

std::optional<PlacedNote> nudgeIntoRoom(const PlacedNote& wanted, const BeatGrid& grid, const LayoutState& state) {
    for (int step = 0; step <= NUDGE_STEPS; step++) {
        const PlacedNote candidate = shiftedSideways(wanted, nudgeOffset(step));

        if (placedFits(candidate, grid, state)) return candidate;
    }

    return std::nullopt;
}

// ── Runs ────────────────────────────────────────────────────────────────────

double middleOf(const std::vector<PlacedNote>& run) {
    double left = PLAYFIELD_MAX_X;
    double right = PLAYFIELD_MIN_X;

    for (const PlacedNote& note : run) {
        left = std::min(left, note.xs.front());
        right = std::max(right, note.xs.front());
    }

    return (left + right) / 2;
}

// The run stretched about its middle and shifted, or nothing if that takes it off the playfield.
std::optional<std::vector<PlacedNote>> reshapedRun(const std::vector<PlacedNote>& run, double stretch, double offset) {
    const double middle = middleOf(run);
    std::vector<PlacedNote> reshaped;

    for (const PlacedNote& note : run) {
        const double x = middle + (note.xs.front() - middle) * stretch + offset;
        if (std::abs(clampToPlayfield(x) - x) > ROUNDING_TOLERANCE) return std::nullopt;
        reshaped.push_back(shiftedSideways(note, x - note.xs.front()));
    }

    return reshaped;
}

// Whether every note clears what is on screen, the run's own earlier notes included.
bool runFits(const std::vector<PlacedNote>& run, const BeatGrid& grid, LayoutState state) {
    for (const PlacedNote& note : run) {
        if (!placedFits(note, grid, state)) return false;
        rememberPlaced(note, grid, state);
    }

    return true;
}

std::optional<std::vector<PlacedNote>> shiftRunIntoRoom(const std::vector<PlacedNote>& wanted, double stretch, const BeatGrid& grid, const LayoutState& state) {
    for (int step = 0; step <= NUDGE_STEPS; step++) {
        std::optional<std::vector<PlacedNote>> candidate = reshapedRun(wanted, stretch, nudgeOffset(step));

        if (candidate.has_value() && runFits(candidate.value(), grid, state)) return candidate;
    }

    return std::nullopt;
}

// Moves the run as one piece, so its shape survives. Nothing when no variant of it finds room.
std::optional<std::vector<PlacedNote>> nudgeRunIntoRoom(const std::vector<PlacedNote>& wanted, const BeatGrid& grid, const LayoutState& state) {
    for (const double stretch : RUN_STRETCHES) {
        std::optional<std::vector<PlacedNote>> candidate = shiftRunIntoRoom(wanted, stretch, grid, state);

        if (candidate.has_value()) return candidate;
    }

    return std::nullopt;
}

// ── Chart notes ─────────────────────────────────────────────────────────────

ChartNote chainChartNote(const PlacedNote& placed, int headTick, const BeatGrid& grid) {
    ChartNote chartNote = {.id = 0, .type = NoteType::Chain, .tick = 0, .duration = 0, .x = 0, .nodes = {}};
    chartNote.nodes.push_back({headTick, 0, placed.xs.front()});

    for (const DragNode& node : placed.dragNodes) {
        chartNote.nodes.push_back({offsetTicksOf(grid) + node.slot * TICKS_PER_SLOT, 0, node.x});
    }

    return chartNote;
}

ChartNote chartNoteOf(const ModelNote& note, const PlacedNote& placed, int tick, const BeatGrid& grid) {
    if (placed.kind == NoteKind::Drag) {
        return chainChartNote(placed, tick, grid);
    }

    ChartNote chartNote = {.id = 0, .type = note.type, .tick = tick, .duration = 0, .x = placed.xs.front(), .nodes = {}};

    if (placed.kind == NoteKind::Hold) {
        chartNote.duration = placed.durationSlots * TICKS_PER_SLOT;
        return chartNote;
    }

    if (note.type == NoteType::Hold) {
        chartNote.type = NoteType::Tap;
    }

    return chartNote;
}

int startTickOf(const ChartNote& note) {
    if (!note.nodes.empty()) {
        return note.nodes.front().tick;
    }

    return note.tick;
}

std::vector<ModelNote> sortedByTime(std::vector<ModelNote> notes) {
    std::ranges::stable_sort(notes, [](const ModelNote& first, const ModelNote& second) {
        return first.timeSec < second.timeSec;
    });

    return notes;
}

std::vector<ModelNote> withShortHoldsAsTaps(std::vector<ModelNote> notes, const BeatGrid& grid) {
    const double minimumHoldSec = MINIMUM_HOLD_BEATS * grid.beatPeriodSec;

    for (ModelNote& note : notes) {
        if (note.type == NoteType::Hold && note.durationSec < minimumHoldSec) {
            note.type = NoteType::Tap;
            note.durationSec = 0;
        }
    }

    return notes;
}

std::vector<double> timesOf(const std::vector<ModelNote>& notes) {
    std::vector<double> times;

    for (const ModelNote& note : notes) {
        times.push_back(note.timeSec);
    }

    return times;
}

// One entry per model note, in order; empty for a note that found no room.
using PlacedNotes = std::vector<std::optional<PlacedNote>>;

// Where the note at `index` should go: a mirroring note opposite the place its
// calling note was given, any other note where its pattern put it.
PlacedNote wantedNote(const PatternedNotes& patterned, size_t index, const PlacedNotes& placed, const BeatGrid& grid) {
    const ModelNote& note = patterned.notes[index];
    const PlacedNote wanted = placedNoteOf(note, timedSlotOf(note.timeSec, grid).slot, grid);
    const std::optional<size_t> mirroredNote = patterned.links[index].mirroredNote;

    if (!mirroredNote.has_value() || !placed[mirroredNote.value()].has_value()) {
        return wanted;
    }

    const double mirroredX = 1 - placed[mirroredNote.value()]->xs.front();
    return shiftedSideways(wanted, mirroredX - wanted.xs.front());
}

// The end of the run starting at `begin`; `begin + 1` for a note on its own.
size_t linkedRunEnd(const std::vector<PatternLink>& links, size_t begin) {
    size_t end = begin + 1;

    while (end < links.size() && links[end].joinsPrevious) {
        end++;
    }

    return end;
}

void placeSingle(const PlacedNote& wanted, const BeatGrid& grid, LayoutState& state, PlacedNotes& placed) {
    placed.push_back(nudgeIntoRoom(wanted, grid, state));

    if (placed.back().has_value()) rememberPlaced(placed.back().value(), grid, state);
}

// Where a run too big to fit whole is split: at its first page turn, else in the middle.
std::ptrdiff_t splitPointOf(const std::vector<PlacedNote>& run) {
    const int firstPage = pageOfSlot(run.front().slot);
    const auto pageTurn = std::ranges::find_if(run, [&](const PlacedNote& note) { return pageOfSlot(note.slot) != firstPage; });

    if (pageTurn != run.end()) {
        return pageTurn - run.begin();
    }

    return std::ssize(run) / 2;
}

// Keeps the run whole if it can, else the largest parts of it that find room.
void placeRun(const std::vector<PlacedNote>& wanted, const BeatGrid& grid, LayoutState& state, PlacedNotes& placed) {
    if (wanted.size() == 1) {
        placeSingle(wanted.front(), grid, state, placed);
        return;
    }

    const std::optional<std::vector<PlacedNote>> run = nudgeRunIntoRoom(wanted, grid, state);

    if (!run.has_value()) {
        const auto splitPoint = wanted.begin() + splitPointOf(wanted);
        placeRun({wanted.begin(), splitPoint}, grid, state, placed);
        placeRun({splitPoint, wanted.end()}, grid, state, placed);
        return;
    }

    for (const PlacedNote& note : run.value()) {
        placed.push_back(note);
        rememberPlaced(note, grid, state);
    }
}

PlacedNotes placeAll(const PatternedNotes& patterned, const BeatGrid& grid) {
    LayoutState state = newLayoutState();
    PlacedNotes placed;

    while (placed.size() < patterned.notes.size()) {
        const size_t end = linkedRunEnd(patterned.links, placed.size());
        std::vector<PlacedNote> wanted;

        for (size_t index = placed.size(); index < end; index++) {
            wanted.push_back(wantedNote(patterned, index, placed, grid));
        }

        placeRun(wanted, grid, state, placed);
    }

    return placed;
}

std::vector<ChartNote> layOutAll(const PatternedNotes& patterned, const BeatGrid& grid) {
    const PlacedNotes placed = placeAll(patterned, grid);
    std::vector<ChartNote> chartNotes;

    for (size_t index = 0; index < placed.size(); index++) {
        if (!placed[index].has_value()) continue;
        const ModelNote& note = patterned.notes[index];
        chartNotes.push_back(chartNoteOf(note, placed[index].value(), timedSlotOf(note.timeSec, grid).tick, grid));
    }

    return chartNotes;
}

// Twice the tempo halves how long a page lasts, which gives a dense passage
// twice the height of screen per second.
BeatGrid doubleTimeOf(const BeatGrid& grid) {
    return BeatGrid{
        .bpm = grid.bpm * 2,
        .beatPeriodSec = grid.beatPeriodSec / 2,
        .firstBeatSec = grid.firstBeatSec,
        .beatCount = grid.beatCount * 2,
        .downbeatPhase = grid.downbeatPhase,
    };
}

struct LaidOutChart {
    BeatGrid grid;
    std::vector<ChartNote> notes;
};

// Dense charts drop notes that find no room on screen; of the fitted grid and
// its double time, the one that keeps more notes wins, the slower on a tie.
LaidOutChart layOutOnRoomierGrid(const PatternedNotes& patterned, const BeatGrid& grid) {
    LaidOutChart normal = {.grid = grid, .notes = layOutAll(patterned, grid)};

    if (normal.notes.size() == patterned.notes.size()) {
        return normal;
    }

    LaidOutChart doubled = {.grid = doubleTimeOf(grid), .notes = layOutAll(patterned, doubleTimeOf(grid))};

    if (doubled.notes.size() > normal.notes.size()) {
        return doubled;
    }

    return normal;
}

}  // namespace

Chart buildChartFromNotes(const std::vector<ModelNote>& notes, double durationSec) {
    const std::vector<ModelNote> ordered = sortedByTime(notes);
    const BeatGrid grid = gridFromNoteTimes(timesOf(ordered), durationSec);
    const PatternedNotes patterned = withPatternedPlacement(withShortHoldsAsTaps(ordered, grid), grid);
    LaidOutChart laidOut = layOutOnRoomierGrid(patterned, grid);

    std::ranges::stable_sort(laidOut.notes, [](const ChartNote& first, const ChartNote& second) {
        return startTickOf(first) < startTickOf(second);
    });

    for (size_t index = 0; index < laidOut.notes.size(); index++) {
        laidOut.notes[index].id = static_cast<int>(index);
    }

    return Chart{
        .bpm = laidOut.grid.bpm,
        .timeBase = TIME_BASE,
        .length = durationSec,
        .startOffsetTime = 0,
        .noteList = std::move(laidOut.notes),
        .pageList = buildPageList(laidOut.grid, durationSec),
    };
}

}  // namespace synapse
