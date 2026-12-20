#include "chart/pageGeometry.hpp"

#include <algorithm>
#include <cmath>
#include <optional>
#include <set>
#include <vector>

#include "chart/difficulty.hpp"
#include "chart/layout.hpp"
#include "chart/mathHelpers.hpp"
#include "chart/select.hpp"

namespace synapse {

namespace {

constexpr double FALLBACK_BPM = 120;
constexpr int LEAD_IN_SCAN_DIRECTION = 1;

// Where pages may change speed, a calm section, an intro, a bridge or an outro,
// turns its pages every bar; a louder one turns them every half bar. A section
// too short to settle into keeps the speed before it.
constexpr int MIN_PAGE_SPEED_BEATS = 16;

// Crowded clusters play as short drags wherever the difficulty has drags at all.
std::vector<PlacedNote> withShortDrags(const std::vector<PlacedNote>& placed, const DifficultySpec& spec, const PagedGrid& grid) {
    if (!spec.allowDrags) {
        return placed;
    }

    return chainCrowdedClusters(placed, grid, holdClearanceSlots(spec, grid));
}

// ── Pages ───────────────────────────────────────────────────────────────────

void appendStretchPages(std::vector<PageEntry>& pages, const PageStretch& stretch, int offsetTicks, int endTick) {
    const int ticksPerPage = stretch.slotsPerPage * TICKS_PER_SLOT;
    int page = stretch.firstPage;

    for (int tick = offsetTicks + stretch.fromSlot * TICKS_PER_SLOT; tick < endTick; tick += ticksPerPage) {
        pages.push_back({tick, tick + ticksPerPage, scanDirectionOf(page)});
        page++;
    }
}

// Every page turns on a bar line, or a half-bar line when pages are half a bar.
// The lead-in page runs bottom to top so the scan line reaches the top exactly
// on the first of them, where the first regular top to bottom page takes over.
std::vector<PageEntry> buildPageList(const PagedGrid& grid, double durationSec) {
    const PageTurns& turns = grid.turns;
    const int offsetTicks = offsetTicksOf(grid);
    const int totalTicks = static_cast<int>(std::floor(durationSec / secondsPerTick(grid.bpm)));
    const int firstPageTick = offsetTicks + turns.firstPageSlot * TICKS_PER_SLOT;
    std::vector<PageEntry> pages;

    if (firstPageTick > 0) {
        pages.push_back({0, firstPageTick, LEAD_IN_SCAN_DIRECTION});
    }

    for (size_t index = 0; index < turns.stretches.size(); index++) {
        int endTick = totalTicks;

        if (index + 1 < turns.stretches.size()) {
            endTick = std::min(totalTicks, offsetTicks + turns.stretches[index + 1].fromSlot * TICKS_PER_SLOT);
        }

        appendStretchPages(pages, turns.stretches[index], offsetTicks, endTick);
    }

    return pages;
}

PagedGrid fallbackGrid(double durationSec) {
    const double beatPeriodSec = 60 / FALLBACK_BPM;
    const BeatGrid grid{
        .bpm = FALLBACK_BPM,
        .beatPeriodSec = beatPeriodSec,
        .firstBeatSec = 0,
        .beatCount = static_cast<int>(std::floor(durationSec / beatPeriodSec)),
        .downbeatPhase = 0,
    };

    return PagedGrid{grid, pageTurnsOf(grid)};
}

int sectionPageBeats(const Section& section, const std::vector<double>& loudness) {
    if (isCalm(section, loudness)) {
        return BAR_PAGE_BEATS;
    }

    return HALF_BAR_PAGE_BEATS;
}

std::vector<PageSpeed> sectionSpeeds(const AudioAnalysis& analysis) {
    std::vector<PageSpeed> speeds;

    for (size_t index = 0; index < analysis.sections.size(); index++) {
        const Section& section = analysis.sections[index];

        if (index > 0 && section.endBeat - section.startBeat < MIN_PAGE_SPEED_BEATS) continue;

        speeds.push_back(PageSpeed{.fromBeat = section.startBeat, .beatsPerPage = sectionPageBeats(section, analysis.loudness)});
    }

    return speeds;
}

// Where the scan line turns. Chaos speeds its pages up through the loud
// sections and slows them down through the quiet ones; every other difficulty
// keeps one speed for the whole track.
PageTurns pageTurnsFor(const AudioAnalysis& analysis, const BeatGrid& grid, const DifficultySpec& spec) {
    if (!spec.changesPageSpeed || analysis.sections.empty()) {
        return pageTurnsOf(grid);
    }

    return pageTurnsWith(grid, sectionSpeeds(analysis));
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

// Sections the structure analysis marked as repeats keep the rhythm of the
// section they repeat, which is what makes a returning chorus recognisable,
// but never its look. Each return mirrors the latest appearance onto the
// other hands, or lays the source's notes out afresh, by turns.
struct SectionPlan {
    // The section this one returns to, or -1 when it is charted from its own music.
    int sourceIndex;
    // How many times the source has come back, counting this one.
    int repeats;
};

// Where a section's music was last charted.
struct Appearance {
    std::vector<PlacedNote> notes;
    Section section;
};

using Appearances = std::vector<std::optional<Appearance>>;

size_t sourceOf(const SectionPlan& plan) {
    return static_cast<size_t>(plan.sourceIndex);
}

int lastSlotOf(const PlacedNote& note) {
    if (!note.dragNodes.empty()) {
        return note.dragNodes.back().slot;
    }

    return note.slot + note.durationSlots;
}

int lastEventSlotOf(const NoteEvent& event) {
    if (!event.dragNodeSlots.empty()) {
        return event.slot + event.dragNodeSlots.back();
    }

    return event.slot + event.durationSlots;
}

PlacedNote shiftNote(const PlacedNote& note, int shiftSlots) {
    PlacedNote shifted = note;

    shifted.slot += shiftSlots;

    for (DragNode& node : shifted.dragNodes) {
        node.slot += shiftSlots;
    }

    return shifted;
}

PlacedNote mirroredNote(const PlacedNote& note) {
    PlacedNote mirrored = note;

    for (double& x : mirrored.xs) {
        x = mirroredX(x);
    }

    for (DragNode& node : mirrored.dragNodes) {
        node.x = mirroredX(node.x);
    }

    return mirrored;
}

// The replay is verbatim, so its opening can land on top of whatever the
// previous section ended with. Those few notes are dropped rather than moved,
// which would break the very repetition the replay exists for.
std::vector<PlacedNote> keepFitting(
    const std::vector<PlacedNote>& notes,
    const PagedGrid& grid,
    LayoutState& state) {
    std::vector<PlacedNote> kept;

    for (const PlacedNote& note : notes) {
        if (!placedFits(note, grid, state)) continue;

        rememberPlaced(note, grid, state);
        kept.push_back(note);
    }

    return kept;
}

bool isSilent(const SectionEvents& entry) {
    return entry.events.empty() && entry.buildUps.empty();
}

bool glides(const SectionEvents& entry) {
    return std::ranges::any_of(entry.events, [](const NoteEvent& event) { return event.isGlide; });
}

// A return is charted afresh where it glides and its source does not, or the
// other way round: a bridge glides wherever its music first came.
bool canReplay(const SectionEvents& source, const SectionEvents& entry) {
    if (isSilent(source)) {
        return false;
    }

    return glides(source) == glides(entry);
}

std::vector<SectionPlan> planSections(const std::vector<SectionEvents>& sectionEvents) {
    std::vector<int> repeatCounts(sectionEvents.size(), 0);
    std::vector<SectionPlan> plans;

    for (const SectionEvents& entry : sectionEvents) {
        const SectionPlan plan{entry.section.repeatOfIndex, 0};
        const bool hasSource = plan.sourceIndex >= 0 && sourceOf(plan) < sectionEvents.size();

        if (!hasSource || !canReplay(sectionEvents[sourceOf(plan)], entry)) {
            plans.push_back(SectionPlan{-1, 0});
            continue;
        }

        repeatCounts[sourceOf(plan)]++;
        plans.push_back(SectionPlan{plan.sourceIndex, repeatCounts[sourceOf(plan)]});
    }

    return plans;
}

// Every appearance of the same music is filed under its first one.
size_t appearanceIndex(const SectionPlan& plan, size_t index) {
    if (plan.sourceIndex < 0) {
        return index;
    }

    return static_cast<size_t>(plan.sourceIndex);
}

// Slots where the track sounds, in any register.
std::set<int> soundingSlotsOf(const AudioAnalysis& analysis) {
    std::set<int> sounding;

    for (const GridOnset& onset : analysis.onsetsOnGrid) {
        sounding.insert(detail::roundHalfUpToInt(onset.beatPosition * SLOTS_PER_BEAT));
    }

    return sounding;
}

// A repeat can differ from its source here and there, so a copied note whose
// head finds no sound is dropped, and a copied drag keeps only the nodes that
// do; with no node left it is dropped too.
std::optional<PlacedNote> soundingNote(PlacedNote note, const std::set<int>& sounding) {
    if (!sounding.contains(note.slot)) {
        return std::nullopt;
    }

    std::erase_if(note.dragNodes, [&](const DragNode& node) { return !sounding.contains(node.slot); });

    if (note.kind == NoteKind::Drag && note.dragNodes.empty()) {
        return std::nullopt;
    }

    return note;
}

std::optional<NoteEvent> soundingEvent(NoteEvent event, const std::set<int>& sounding) {
    if (!sounding.contains(event.slot)) {
        return std::nullopt;
    }

    std::vector<int> dragNodeSlots;
    std::vector<double> dragPitches;

    if (!event.dragPitches.empty()) dragPitches.push_back(event.dragPitches[0]);

    for (size_t index = 0; index < event.dragNodeSlots.size(); index++) {
        if (!sounding.contains(event.slot + event.dragNodeSlots[index])) continue;

        dragNodeSlots.push_back(event.dragNodeSlots[index]);
        dragPitches.push_back(event.dragPitches[index + 1]);
    }

    if (event.kind == NoteKind::Drag && dragNodeSlots.empty()) {
        return std::nullopt;
    }

    event.dragNodeSlots = std::move(dragNodeSlots);
    event.dragPitches = std::move(dragPitches);

    return event;
}

// The latest appearance's notes moved onto this section and mirrored onto the
// other hands, less any hit the music here does not play.
std::vector<PlacedNote> mirroredOnto(const Appearance& latest, const Section& section, const std::set<int>& sounding) {
    const int shiftSlots = (section.startBeat - latest.section.startBeat) * SLOTS_PER_BEAT;
    const int endSlot = section.endBeat * SLOTS_PER_BEAT;
    std::vector<PlacedNote> moved;

    for (const PlacedNote& note : latest.notes) {
        PlacedNote shifted = shiftNote(mirroredNote(note), shiftSlots);

        if (lastSlotOf(shifted) >= endSlot) continue;

        std::optional<PlacedNote> kept = soundingNote(std::move(shifted), sounding);

        if (kept) moved.push_back(std::move(*kept));
    }

    return moved;
}

// The source's events moved onto this section, less any hit the music here does not play.
std::vector<NoteEvent> eventsOnto(
    const std::vector<NoteEvent>& events,
    const Section& sourceSection,
    const Section& section,
    const std::set<int>& sounding) {
    const int shiftSlots = (section.startBeat - sourceSection.startBeat) * SLOTS_PER_BEAT;
    const int endSlot = section.endBeat * SLOTS_PER_BEAT;
    std::vector<NoteEvent> moved;

    for (NoteEvent event : events) {
        event.slot += shiftSlots;

        if (lastEventSlotOf(event) >= endSlot) continue;

        std::optional<NoteEvent> kept = soundingEvent(std::move(event), sounding);

        if (kept) moved.push_back(std::move(*kept));
    }

    return moved;
}

// Laid out with the hands and clusters moved, so the notes land somewhere new.
std::vector<PlacedNote> placeVaried(
    const std::vector<NoteEvent>& events,
    int variation,
    const PagedGrid& grid,
    LayoutState& state) {
    state.variation = variation;

    std::vector<PlacedNote> notes = placeEvents(events, grid, state);

    state.variation = 0;

    return notes;
}

std::vector<PlacedNote> reserveHolds(
    const std::vector<NoteEvent>& events,
    int variation,
    const PagedGrid& grid,
    LayoutState& state) {
    std::vector<PlacedNote> reserved;

    for (const NoteEvent& event : events) {
        std::optional<PlacedNote> note = reserveHold(event, buildUpHand(event.slot, grid, variation), grid, state);

        if (note) reserved.push_back(std::move(*note));
    }

    return reserved;
}

std::vector<PlacedNote> keepReserved(const std::vector<PlacedNote>& notes, const PagedGrid& grid, LayoutState& state) {
    std::vector<PlacedNote> kept;

    for (const PlacedNote& note : notes) {
        if (reservePlaced(note, grid, state)) kept.push_back(note);
    }

    return kept;
}

std::vector<PlacedNote> buildUpsForSection(
    const std::vector<SectionEvents>& sectionEvents,
    const SectionPlan& plan,
    size_t index,
    const Appearances& latest,
    const std::set<int>& sounding,
    const PagedGrid& grid,
    LayoutState& state) {
    const Section& section = sectionEvents[index].section;

    if (plan.sourceIndex < 0) {
        return reserveHolds(sectionEvents[index].buildUps, 0, grid, state);
    }

    if (plan.repeats % 2 == 1) {
        return keepReserved(mirroredOnto(*latest[sourceOf(plan)], section, sounding), grid, state);
    }

    const SectionEvents& source = sectionEvents[sourceOf(plan)];

    return reserveHolds(eventsOnto(source.buildUps, source.section, section, sounding), plan.repeats, grid, state);
}

// Build-up holds are laid out for the whole track before any other note, so
// the notes leading into one make way for its tail. A return treats them the
// way it treats the rest of its notes.
std::vector<std::vector<PlacedNote>> reserveBuildUps(
    const std::vector<SectionEvents>& sectionEvents,
    const std::vector<SectionPlan>& plans,
    const std::set<int>& sounding,
    const PagedGrid& grid,
    LayoutState& state) {
    Appearances latest(sectionEvents.size());
    std::vector<std::vector<PlacedNote>> reserved;

    for (size_t index = 0; index < sectionEvents.size(); index++) {
        std::vector<PlacedNote> notes =
            buildUpsForSection(sectionEvents, plans[index], index, latest, sounding, grid, state);

        latest[appearanceIndex(plans[index], index)] = Appearance{notes, sectionEvents[index].section};
        reserved.push_back(std::move(notes));
    }

    return reserved;
}

std::vector<PlacedNote> notesForSection(
    const std::vector<SectionEvents>& sectionEvents,
    const SectionPlan& plan,
    size_t index,
    const Appearances& latest,
    const std::set<int>& sounding,
    const PagedGrid& grid,
    LayoutState& state) {
    const Section& section = sectionEvents[index].section;

    if (plan.sourceIndex < 0) {
        return placeEvents(sectionEvents[index].events, grid, state);
    }

    if (plan.repeats % 2 == 1) {
        return keepFitting(mirroredOnto(*latest[sourceOf(plan)], section, sounding), grid, state);
    }

    const SectionEvents& source = sectionEvents[sourceOf(plan)];

    return placeVaried(eventsOnto(source.events, source.section, section, sounding), plan.repeats, grid, state);
}

std::vector<NoteEvent> withBuildUps(const SectionEvents& entry) {
    std::vector<NoteEvent> events = entry.events;

    events.insert(events.end(), entry.buildUps.begin(), entry.buildUps.end());

    return events;
}

std::vector<NoteEvent> plannedEvents(
    const std::vector<SectionEvents>& sectionEvents,
    const SectionPlan& plan,
    size_t index,
    const std::set<int>& sounding) {
    const SectionEvents& entry = sectionEvents[index];

    if (plan.sourceIndex < 0) {
        return withBuildUps(entry);
    }

    const SectionEvents& source = sectionEvents[static_cast<size_t>(plan.sourceIndex)];

    return eventsOnto(withBuildUps(source), source.section, entry.section, sounding);
}

// Every note the plans are to play, a replayed section's taken from its source.
std::vector<int> plannedSlots(
    const std::vector<SectionEvents>& sectionEvents,
    const std::vector<SectionPlan>& plans,
    const std::set<int>& sounding) {
    std::vector<int> slots;

    for (size_t index = 0; index < sectionEvents.size(); index++) {
        for (const NoteEvent& event : plannedEvents(sectionEvents, plans[index], index, sounding)) {
            slots.push_back(event.slot);
        }
    }

    return slots;
}

std::vector<PlacedNote> placeAllSections(
    const AudioAnalysis& analysis,
    const PagedGrid& grid,
    const DifficultySpec& spec) {
    const std::vector<SectionEvents> sectionEvents =
        selectEvents(analysis.onsetsOnGrid, analysis.swells, analysis.loudness, analysis.sections, spec, grid);
    const std::vector<SectionPlan> plans = planSections(sectionEvents);
    LayoutState state = newLayoutState(grid.beatCount);

    const std::set<int> sounding = soundingSlotsOf(analysis);

    state.upcomingSlots = plannedSlots(sectionEvents, plans, sounding);

    const std::vector<std::vector<PlacedNote>> buildUps = reserveBuildUps(sectionEvents, plans, sounding, grid, state);
    Appearances latest(sectionEvents.size());
    std::vector<PlacedNote> placed;

    for (size_t index = 0; index < sectionEvents.size(); index++) {
        state.sectionIndex = static_cast<int>(index);

        const std::vector<PlacedNote> notes =
            notesForSection(sectionEvents, plans[index], index, latest, sounding, grid, state);

        latest[appearanceIndex(plans[index], index)] = Appearance{notes, sectionEvents[index].section};
        placed.insert(placed.end(), notes.begin(), notes.end());
        placed.insert(placed.end(), buildUps[index].begin(), buildUps[index].end());
    }

    return placed;
}

bool sharesItsSlot(const std::vector<PlacedNote>& sorted, size_t index) {
    const int slot = sorted[index].slot;
    const bool before = index > 0 && sorted[index - 1].slot == slot;
    const bool after = index + 1 < sorted.size() && sorted[index + 1].slot == slot;

    return before || after;
}

// A lone single tap on the far side is the free hand's to play. Anything else,
// or anything at all under a held pair, needs the holding hand.
bool clashesWith(const PlacedNote& hold, const std::vector<PlacedNote>& sorted, size_t index) {
    const PlacedNote& other = sorted[index];

    if (hold.xs.size() > 1 || other.xs.size() > 1 || other.kind != NoteKind::Tap) {
        return true;
    }

    if (sharesItsSlot(sorted, index)) {
        return true;
    }

    return isOnRight(other.xs.front()) == isOnRight(hold.xs.front());
}

// The first later note the holding hand would have to play.
const PlacedNote* nextClash(const std::vector<PlacedNote>& sorted, size_t index) {
    const PlacedNote& hold = sorted[index];

    for (size_t later = index + 1; later < sorted.size(); later++) {
        if (sorted[later].slot > hold.slot && clashesWith(hold, sorted, later)) {
            return &sorted[later];
        }
    }

    return nullptr;
}

PlacedNote clampHold(PlacedNote note, const PlacedNote* next, double clearance) {
    if (next == nullptr) {
        return note;
    }

    const double room = next->slot - note.slot - clearance;
    const int durationSlots = holdSlotsWithin(note.slot, std::min(static_cast<double>(note.durationSlots), room));

    if (durationSlots <= 0) {
        note.kind = NoteKind::Tap;
        note.durationSlots = 0;

        return note;
    }

    note.durationSlots = durationSlots;

    return note;
}

// Note selection runs per section, so a hold at the end of one section cannot
// see the first note of the next and a replayed section can land in front of a
// different note than its source did. Tails are therefore trimmed once at the
// end, where the whole chart is visible.
std::vector<PlacedNote> clampHoldTails(
    std::vector<PlacedNote> sorted,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    std::ranges::stable_sort(sorted, [](const PlacedNote& first, const PlacedNote& second) {
        return first.slot < second.slot;
    });

    const double clearance = holdClearanceSlots(spec, grid);
    std::vector<PlacedNote> clamped;

    for (size_t index = 0; index < sorted.size(); index++) {
        if (sorted[index].kind != NoteKind::Hold) {
            clamped.push_back(sorted[index]);
            continue;
        }

        clamped.push_back(clampHold(sorted[index], nextClash(sorted, index), clearance));
    }

    return clamped;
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

// A held pair holds both members, one under each hand.
ChartNote memberNote(const PlacedNote& note, int tick, double x) {
    return ChartNote{
        .id = 0,
        .type = noteTypeOf(note.kind),
        .tick = tick,
        .duration = note.durationSlots * TICKS_PER_SLOT,
        .x = x,
        .nodes = {},
    };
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

    for (const double x : note.xs) {
        members.push_back(memberNote(note, tick, x));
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

    const DifficultySpec& spec = specForDifficulty(difficulty);
    const PagedGrid grid{analysis.grid.value(), pageTurnsFor(analysis, analysis.grid.value(), spec)};
    const std::vector<PlacedNote> placed = clampHoldTails(placeAllSections(analysis, grid, spec), spec, grid);

    return Chart{
        .bpm = grid.bpm,
        .timeBase = TIME_BASE,
        .length = analysis.durationSec,
        .startOffsetTime = 0,
        .noteList = toNoteList(withShortDrags(placed, spec, grid), offsetTicksOf(grid)),
        .pageList = buildPageList(grid, analysis.durationSec),
    };
}

}  // namespace synapse
