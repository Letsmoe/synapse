#include "chart/chart.hpp"

#include <algorithm>
#include <cmath>

#include "chart/difficulty.hpp"
#include "chart/layout.hpp"
#include "chart/mathHelpers.hpp"
#include "chart/select.hpp"

namespace synapse {

namespace {

using detail::roundHalfUpToInt;

constexpr double FALLBACK_BPM = 120;
constexpr int SCAN_DIRECTION_TOP_TO_BOTTOM = -1;
constexpr int SCAN_DIRECTION_BOTTOM_TO_TOP = 1;

}  // namespace

double secondsPerTick(double bpm) {
    return 60 / (bpm * TIME_BASE);
}

int offsetTicksOf(const BeatGrid& grid) {
    return detail::roundHalfUpToInt(grid.firstBeatSec / secondsPerTick(grid.bpm));
}

namespace {

// ── Pages ───────────────────────────────────────────────────────────────────

void appendRegularPages(std::vector<PageEntry>& pages, int fromTick, int totalTicks, int ticksPerPage) {
    int direction = SCAN_DIRECTION_TOP_TO_BOTTOM;

    for (int tick = fromTick; tick < totalTicks; tick += ticksPerPage) {
        pages.push_back({tick, tick + ticksPerPage, direction});

        direction *= -1;
    }
}

}  // namespace

// The lead-in page runs bottom to top so the scan line reaches the top exactly
// on the first beat, where the first regular top to bottom page takes over.
std::vector<PageEntry> buildPageList(const BeatGrid& grid, double durationSec) {
    const int ticksPerPage = TIME_BASE * BEATS_PER_PAGE;
    const int totalTicks = static_cast<int>(std::floor(durationSec / secondsPerTick(grid.bpm)));
    const int offsetTicks = offsetTicksOf(grid);
    std::vector<PageEntry> pages;

    if (offsetTicks > 0) {
        pages.push_back({0, offsetTicks, SCAN_DIRECTION_BOTTOM_TO_TOP});
    }

    appendRegularPages(pages, offsetTicks, totalTicks, ticksPerPage);

    return pages;
}

namespace {

BeatGrid fallbackGrid(double durationSec) {
    const double beatPeriodSec = 60 / FALLBACK_BPM;

    return BeatGrid{
        .bpm = FALLBACK_BPM,
        .beatPeriodSec = beatPeriodSec,
        .firstBeatSec = 0,
        .beatCount = static_cast<int>(std::floor(durationSec / beatPeriodSec)),
        .downbeatPhase = 0,
    };
}

Chart emptyChart(double durationSec) {
    return Chart{
        .bpm = FALLBACK_BPM,
        .timeBase = TIME_BASE,
        .length = durationSec,
        .startOffsetTime = 0,
        .noteList = {},
        .pageList = buildPageList(fallbackGrid(durationSec), durationSec),
    };
}

// ── Sections ────────────────────────────────────────────────────────────────

int lastSlotOf(const PlacedNote& note) {
    if (!note.dragNodes.empty()) {
        return note.dragNodes.back().slot;
    }

    return note.slot + note.durationSlots;
}

PlacedNote shiftNote(const PlacedNote& note, int shiftSlots) {
    PlacedNote shifted = note;

    shifted.slot += shiftSlots;

    for (DragNode& node : shifted.dragNodes) {
        node.slot += shiftSlots;
    }

    return shifted;
}

// The replay is verbatim, so its opening can land on top of whatever the
// previous section ended with. Those few notes are dropped rather than moved,
// which would break the very repetition the replay exists for.
std::vector<PlacedNote> keepFitting(
    const std::vector<PlacedNote>& notes,
    const BeatGrid& grid,
    LayoutState& state) {
    std::vector<PlacedNote> kept;

    for (const PlacedNote& note : notes) {
        if (!placedFits(note, grid, state)) continue;

        rememberPlaced(note, grid, state);
        kept.push_back(note);
    }

    return kept;
}

std::vector<PlacedNote> replaySection(
    const std::vector<PlacedNote>& source,
    const Section& sourceSection,
    const Section& section,
    const BeatGrid& grid,
    LayoutState& state) {
    const int shiftSlots = (section.startBeat - sourceSection.startBeat) * SLOTS_PER_BEAT;
    const int endSlot = section.endBeat * SLOTS_PER_BEAT;
    std::vector<PlacedNote> shifted;

    for (const PlacedNote& note : source) {
        PlacedNote movedNote = shiftNote(note, shiftSlots);

        if (lastSlotOf(movedNote) >= endSlot) continue;

        shifted.push_back(std::move(movedNote));
    }

    return keepFitting(shifted, grid, state);
}

bool hasReplayableSource(const std::vector<std::vector<PlacedNote>>& perSection, int sourceIndex) {
    if (sourceIndex < 0 || sourceIndex >= static_cast<int>(perSection.size())) {
        return false;
    }

    return !perSection[sourceIndex].empty();
}

std::vector<PlacedNote> notesForSection(
    const std::vector<SectionEvents>& sectionEvents,
    size_t index,
    const std::vector<std::vector<PlacedNote>>& perSection,
    const DifficultySpec& spec,
    const BeatGrid& grid,
    LayoutState& state) {
    const SectionEvents& entry = sectionEvents[index];
    const int sourceIndex = entry.section.repeatOfIndex;

    if (hasReplayableSource(perSection, sourceIndex)) {
        const Section& sourceSection = sectionEvents[sourceIndex].section;

        return replaySection(perSection[sourceIndex], sourceSection, entry.section, grid, state);
    }

    return placeEvents(entry.events, spec, grid, state);
}

// Sections the structure analysis marked as repeats replay the notes of the
// section they repeat, shifted onto their own bars. A returning chorus then
// plays exactly what it played the first time, which is what a human charter
// would write and what makes a generated chart readable.
std::vector<PlacedNote> placeAllSections(
    const AudioAnalysis& analysis,
    const BeatGrid& grid,
    const DifficultySpec& spec) {
    const std::vector<SectionEvents> sectionEvents =
        selectEvents(analysis.onsetsOnGrid, analysis.sections, spec, grid);
    LayoutState state = newLayoutState();
    std::vector<std::vector<PlacedNote>> perSection;

    for (size_t index = 0; index < sectionEvents.size(); index++) {
        perSection.push_back(notesForSection(sectionEvents, index, perSection, spec, grid, state));
    }

    std::vector<PlacedNote> placed;

    for (const std::vector<PlacedNote>& notes : perSection) {
        placed.insert(placed.end(), notes.begin(), notes.end());
    }

    return placed;
}

PlacedNote clampHold(PlacedNote note, std::optional<int> nextSlot, double clearance) {
    if (note.kind != NoteKind::Hold || !nextSlot.has_value()) {
        return note;
    }

    const double room = nextSlot.value() - note.slot - clearance;

    if (room < MIN_HOLD_BEATS * SLOTS_PER_BEAT) {
        note.kind = NoteKind::Tap;
        note.durationSlots = 0;

        return note;
    }

    note.durationSlots = std::min(note.durationSlots, static_cast<int>(std::floor(room)));

    return note;
}

// Note selection runs per section, so a hold at the end of one section cannot
// see the first note of the next and a replayed section can land in front of a
// different note than its source did. Tails are therefore trimmed once at the
// end, where the whole chart is visible.
std::vector<PlacedNote> clampHoldTails(
    std::vector<PlacedNote> placed,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    std::ranges::stable_sort(placed, [](const PlacedNote& first, const PlacedNote& second) {
        return first.slot < second.slot;
    });

    const double clearance = holdClearanceSlots(spec, grid);

    for (size_t index = 0; index < placed.size(); index++) {
        std::optional<int> nextSlot;

        if (index + 1 < placed.size()) {
            nextSlot = placed[index + 1].slot;
        }

        placed[index] = clampHold(placed[index], nextSlot, clearance);
    }

    return placed;
}

// ── Chart assembly ──────────────────────────────────────────────────────────

NoteType noteTypeOf(NoteKind kind) {
    switch (kind) {
        case NoteKind::Tap:
            return NoteType::Tap;
        case NoteKind::Hold:
            return NoteType::Hold;
        case NoteKind::Drag:
            return NoteType::Chain;
    }

    return NoteType::Tap;
}

// Only the first member of a chord carries the hold; the rest are taps, since a
// chord of holds would need one finger per member held at once.
ChartNote memberNote(const PlacedNote& note, int tick, double x, size_t member) {
    ChartNote chartNote = {.id = 0, .type = NoteType::Tap, .tick = tick, .duration = 0, .x = x, .nodes = {}};

    if (member > 0) {
        return chartNote;
    }

    chartNote.type = noteTypeOf(note.kind);
    chartNote.duration = note.durationSlots * TICKS_PER_SLOT;

    return chartNote;
}

ChartNote dragNote(const PlacedNote& note, int tick, int offsetTicks) {
    ChartNote chartNote = {.id = 0, .type = NoteType::Chain, .tick = 0, .duration = 0, .x = 0, .nodes = {}};

    chartNote.nodes.push_back({tick, 0, note.xs.front()});

    for (const DragNode& node : note.dragNodes) {
        chartNote.nodes.push_back({offsetTicks + node.slot * TICKS_PER_SLOT, 0, node.x});
    }

    return chartNote;
}

std::vector<ChartNote> toChartNotes(const PlacedNote& note, int offsetTicks) {
    const int tick = offsetTicks + note.slot * TICKS_PER_SLOT;

    if (note.kind == NoteKind::Drag) {
        return {dragNote(note, tick, offsetTicks)};
    }

    std::vector<ChartNote> members;

    for (size_t member = 0; member < note.xs.size(); member++) {
        members.push_back(memberNote(note, tick, note.xs[member], member));
    }

    return members;
}

int startTickOf(const ChartNote& note) {
    if (!note.nodes.empty()) {
        return note.nodes.front().tick;
    }

    return note.tick;
}

std::vector<ChartNote> toNoteList(const std::vector<PlacedNote>& placed, int offsetTicks) {
    std::vector<ChartNote> notes;

    for (const PlacedNote& note : placed) {
        const std::vector<ChartNote> members = toChartNotes(note, offsetTicks);

        notes.insert(notes.end(), members.begin(), members.end());
    }

    std::ranges::stable_sort(notes, [](const ChartNote& first, const ChartNote& second) {
        return startTickOf(first) < startTickOf(second);
    });

    for (size_t index = 0; index < notes.size(); index++) {
        notes[index].id = static_cast<int>(index);
    }

    return notes;
}

}  // namespace

Chart buildChart(const AudioAnalysis& analysis, Difficulty difficulty) {
    if (!analysis.grid.has_value()) {
        return emptyChart(analysis.durationSec);
    }

    const BeatGrid& grid = analysis.grid.value();
    const DifficultySpec& spec = specForDifficulty(difficulty);
    const std::vector<PlacedNote> placed = clampHoldTails(placeAllSections(analysis, grid, spec), spec, grid);

    return Chart{
        .bpm = grid.bpm,
        .timeBase = TIME_BASE,
        .length = analysis.durationSec,
        .startOffsetTime = 0,
        .noteList = toNoteList(placed, offsetTicksOf(grid)),
        .pageList = buildPageList(grid, analysis.durationSec),
    };
}

}  // namespace synapse
