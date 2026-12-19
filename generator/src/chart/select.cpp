#include "chart/select.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <map>
#include <set>

#include "chart/mathHelpers.hpp"

namespace synapse {

namespace {

using detail::roundHalfUpToInt;

constexpr double MAX_HOLD_BEATS = 4;

// A sweep may run as slow as one node per beat. Anything sparser reads as
// separate notes joined by a line rather than as one gesture.
constexpr int MAX_DRAG_SPACING_SLOTS = SLOTS_PER_BEAT;
// Quantisation puts a node a slot either side of where the run wants it, which
// should not end the run.
constexpr int DRAG_SPACING_TOLERANCE_SLOTS = 1;
// A sweep is a phrase, not a whole section: past this it stops reading as one
// gesture and the hand has nowhere left to go.
constexpr size_t MAX_DRAG_NODES = 12;
constexpr double QUIET_SECTION_FLOOR = 0.2;
// Onset detection turns up the odd weak blip in a decay or a room tail. They
// are not hits a player can hear, so they never earn a note however much room
// the budget has left.
constexpr double MIN_ONSET_STRENGTH = 0.5;

using SlotMap = std::map<int, std::vector<GridOnset>>;
using DragRuns = std::map<int, std::vector<int>>;

// What selection has left to hand out, spent as it walks the ranked onsets.
struct SelectionRoom {
    int minimumGapSlots;
    int chords;
};

double voicePriority(Voice voice) {
    switch (voice) {
        case Voice::Low:
            return 1;
        case Voice::Mid:
            return 0.95;
        case Voice::High:
            return 0.8;
    }

    return 0;
}

double subdivisionPriority(int subdivision) {
    switch (subdivision) {
        case 1:
            return 1.15;
        case 2:
            return 1;
        case 3:
            return 0.85;
        case 4:
            return 0.8;
    }

    return 0;
}

// ── Candidate filtering and ranking ─────────────────────────────────────────

std::vector<GridOnset> candidatesFor(
    const std::vector<GridOnset>& quantized,
    const Section& section,
    const DifficultySpec& spec) {
    std::vector<GridOnset> candidates;

    for (const GridOnset& onset : quantized) {
        if (onset.beatPosition < section.startBeat) continue;
        if (onset.beatPosition >= section.endBeat) continue;
        if (std::ranges::find(spec.voices, onset.voice) == spec.voices.end()) continue;
        if (onset.strength < MIN_ONSET_STRENGTH) continue;
        if (std::ranges::find(spec.allowedSubdivisions, onset.subdivision) ==
            spec.allowedSubdivisions.end()) {
            continue;
        }

        candidates.push_back(onset);
    }

    return candidates;
}

double priorityOf(const GridOnset& onset) {
    return onset.strength * voicePriority(onset.voice) * onset.metricWeight *
           subdivisionPriority(onset.subdivision);
}

// Ranking, rather than a hard density gate, is what keeps the chart both full
// and under control: the loudest and most metrically important hits are taken
// first and the budget simply runs out on the rest.
std::vector<GridOnset> rankByPriority(std::vector<GridOnset> candidates) {
    std::ranges::stable_sort(candidates, [](const GridOnset& first, const GridOnset& second) {
        return priorityOf(first) > priorityOf(second);
    });

    return candidates;
}

// Quiet sections earn proportionally fewer notes, which is what shapes the build-up.
int budgetFor(const Section& section, const DifficultySpec& spec, const BeatGrid& grid) {
    const double beats = section.endBeat - section.startBeat;
    const double seconds = beats * grid.beatPeriodSec;
    const double densityScale = QUIET_SECTION_FLOOR + (1 - QUIET_SECTION_FLOOR) * section.intensity;

    return roundHalfUpToInt(seconds * spec.targetNotesPerSecond * densityScale);
}

// ── Slot selection ──────────────────────────────────────────────────────────

int gapSlots(const DifficultySpec& spec, const BeatGrid& grid) {
    const double gapBeats = spec.minNoteIntervalSec / grid.beatPeriodSec;

    return std::max(1, roundHalfUpToInt(gapBeats * SLOTS_PER_BEAT));
}

// Two taps closer than the difficulty's floor would fight for the same hand.
bool hasNeighbourWithin(const SlotMap& chosen, int slot, int minimumGapSlots) {
    for (int offset = 1; offset < minimumGapSlots; offset++) {
        if (chosen.contains(slot - offset)) return true;
        if (chosen.contains(slot + offset)) return true;
    }

    return false;
}

// Several registers landing together is the normal case in mixed music, so a
// chart that chords every one of them is a wall of doubles with no run of
// single notes long enough to sweep. Chords are an accent, and the onsets
// arrive strongest first, so the allowance falls to the hardest hits of the
// section. Turning one down leaves its place in the budget for another slot.
bool widenChord(
    std::vector<GridOnset>& existing,
    const GridOnset& onset,
    const DifficultySpec& spec,
    SelectionRoom& room) {
    if (static_cast<int>(existing.size()) >= spec.maxNotesPerTick) return false;
    if (existing.size() == 1 && room.chords <= 0) return false;

    if (existing.size() == 1) {
        room.chords--;
    }

    existing.push_back(onset);

    return true;
}

bool acceptOnset(
    SlotMap& chosen,
    const GridOnset& onset,
    const DifficultySpec& spec,
    SelectionRoom& room) {
    const int slot = roundHalfUpToInt(onset.beatPosition * SLOTS_PER_BEAT);
    const auto existing = chosen.find(slot);

    if (existing != chosen.end()) {
        return widenChord(existing->second, onset, spec, room);
    }

    if (hasNeighbourWithin(chosen, slot, room.minimumGapSlots)) {
        return false;
    }

    chosen[slot] = {onset};

    return true;
}

SlotMap chooseSlots(
    const std::vector<GridOnset>& ranked,
    const DifficultySpec& spec,
    const BeatGrid& grid,
    int noteBudget) {
    SelectionRoom room = {
        .minimumGapSlots = gapSlots(spec, grid),
        .chords = static_cast<int>(std::floor(noteBudget * spec.chordShare)),
    };
    SlotMap chosen;
    int noteCount = 0;

    for (const GridOnset& onset : ranked) {
        if (noteCount >= noteBudget) break;
        if (!acceptOnset(chosen, onset, spec, room)) continue;

        noteCount++;
    }

    return chosen;
}

// ── Note kinds ──────────────────────────────────────────────────────────────

const GridOnset& strongestOf(const std::vector<GridOnset>& onsets) {
    const GridOnset* best = &onsets.front();

    for (const GridOnset& onset : onsets) {
        if (onset.strength > best->strength) {
            best = &onset;
        }
    }

    return *best;
}

// Chords are reserved for moments where several registers hit together and hard.
int chordSizeFor(const std::vector<GridOnset>& onsets, const DifficultySpec& spec) {
    double combined = 0;

    for (const GridOnset& onset : onsets) {
        combined += onset.strength;
    }

    if (onsets.size() < 2 || combined < spec.chordStrength) {
        return 1;
    }

    return std::min(static_cast<int>(onsets.size()), spec.maxNotesPerTick);
}

NoteEvent baseEvent(int slot, const GridOnset& leader, int chordSize) {
    return NoteEvent{
        .slot = slot,
        .kind = NoteKind::Tap,
        .voice = leader.voice,
        .strength = leader.strength,
        .pitchNorm = leader.pitchNorm,
        .durationSlots = 0,
        .chordSize = chordSize,
        .dragNodeSlots = {},
        .dragNodePitch = {},
    };
}

// A hold is only playable when the sound actually rings on and nothing else is
// due before the tail ends, so both conditions gate it.
int holdLengthFor(
    const GridOnset& leader,
    int slot,
    double nextSlot,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    if (!spec.allowHolds || leader.sustainBeats < MIN_HOLD_BEATS) {
        return 0;
    }

    const double room = std::min(
        {leader.sustainBeats * SLOTS_PER_BEAT,
         MAX_HOLD_BEATS * SLOTS_PER_BEAT,
         nextSlot - slot - holdClearanceSlots(spec, grid)});

    if (room < MIN_HOLD_BEATS * SLOTS_PER_BEAT) {
        return 0;
    }

    return roundHalfUpToInt(room);
}

NoteEvent buildTapOrHold(
    int slot,
    double nextSlot,
    const SlotMap& chosen,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const std::vector<GridOnset>& onsets = chosen.at(slot);
    const GridOnset& leader = strongestOf(onsets);
    NoteEvent event = baseEvent(slot, leader, chordSizeFor(onsets, spec));
    const int durationSlots = holdLengthFor(leader, slot, nextSlot, spec, grid);

    if (durationSlots <= 0) {
        return event;
    }

    event.kind = NoteKind::Hold;
    event.durationSlots = durationSlots;

    return event;
}

// ── Drags ───────────────────────────────────────────────────────────────────

// A slot that plays as one note can carry a sweep; a chord cannot.
bool carriesOneNote(const SlotMap& chosen, int slot, const DifficultySpec& spec) {
    return chordSizeFor(chosen.at(slot), spec) == 1;
}

bool evenlyFollows(int gap, int spacing) {
    return std::abs(gap - spacing) <= DRAG_SPACING_TOLERANCE_SLOTS;
}

std::vector<int> extendRun(
    const std::vector<int>& slots,
    size_t start,
    int spacing,
    const SlotMap& chosen,
    const DifficultySpec& spec) {
    std::vector<int> run = {slots[start]};

    for (size_t index = start + 1; index < slots.size(); index++) {
        if (run.size() >= MAX_DRAG_NODES) break;
        if (!evenlyFollows(slots[index] - slots[index - 1], spacing)) break;
        if (!carriesOneNote(chosen, slots[index], spec)) break;

        run.push_back(slots[index]);
    }

    return run;
}

std::vector<int> evenlySpacedRun(
    const std::vector<int>& slots,
    size_t start,
    const SlotMap& chosen,
    const DifficultySpec& spec) {
    if (start + 1 >= slots.size() || !carriesOneNote(chosen, slots[start], spec)) {
        return {slots[start]};
    }

    const int spacing = slots[start + 1] - slots[start];

    if (spacing > MAX_DRAG_SPACING_SLOTS) {
        return {slots[start]};
    }

    return extendRun(slots, start, spacing, chosen, spec);
}

// Sweeps are a texture the chart reaches for now and then. Left uncapped they
// swallow every even run in the track and the player spends the song dragging
// rather than hitting notes.
size_t takeRunAt(
    const std::vector<int>& slots,
    size_t start,
    const SlotMap& chosen,
    const DifficultySpec& spec,
    int& remainingDragSlots,
    DragRuns& runs) {
    const std::vector<int> run = evenlySpacedRun(slots, start, chosen, spec);
    const int runLength = static_cast<int>(run.size());

    if (runLength < spec.minDragNotes || runLength > remainingDragSlots) {
        return start + 1;
    }

    remainingDragSlots -= runLength;
    runs[run.front()] = run;

    return start + run.size();
}

// A run of evenly spaced single notes is what a player reads as a sweep, so it
// becomes one drag rather than a wall of taps they have to hit individually.
DragRuns findDragRuns(const std::vector<int>& slots, const SlotMap& chosen, const DifficultySpec& spec) {
    DragRuns runs;

    if (!spec.allowDrags) {
        return runs;
    }

    int remainingDragSlots = static_cast<int>(std::floor(slots.size() * spec.dragShare));
    size_t index = 0;

    while (index < slots.size()) {
        index = takeRunAt(slots, index, chosen, spec, remainingDragSlots, runs);
    }

    return runs;
}

NoteEvent buildDragEvent(int slot, const std::vector<int>& run, const SlotMap& chosen) {
    const GridOnset& leader = strongestOf(chosen.at(slot));
    NoteEvent event = baseEvent(slot, leader, 1);

    event.kind = NoteKind::Drag;

    for (size_t index = 1; index < run.size(); index++) {
        event.dragNodeSlots.push_back(run[index] - slot);
        event.dragNodePitch.push_back(strongestOf(chosen.at(run[index])).pitchNorm);
    }

    return event;
}

// The trailing slots of a run become nodes of the drag its head builds, so they
// raise no note of their own. The head is not consumed: it is the one slot that
// still has an event to build.
std::set<int> collectConsumedSlots(const DragRuns& dragRuns) {
    std::set<int> consumed;

    for (const auto& [headSlot, run] : dragRuns) {
        consumed.insert(run.begin() + 1, run.end());
    }

    return consumed;
}

double slotAfter(const std::vector<int>& slots, size_t index) {
    if (index + 1 >= slots.size()) {
        return std::numeric_limits<double>::infinity();
    }

    return slots[index + 1];
}

NoteEvent buildEventAt(
    size_t index,
    const std::vector<int>& slots,
    const SlotMap& chosen,
    const DragRuns& dragRuns,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const int slot = slots[index];
    const auto run = dragRuns.find(slot);

    if (run != dragRuns.end()) {
        return buildDragEvent(slot, run->second, chosen);
    }

    return buildTapOrHold(slot, slotAfter(slots, index), chosen, spec, grid);
}

std::vector<NoteEvent> assembleEvents(
    const std::vector<int>& slots,
    const SlotMap& chosen,
    const DragRuns& dragRuns,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const std::set<int> consumed = collectConsumedSlots(dragRuns);
    std::vector<NoteEvent> events;

    for (size_t index = 0; index < slots.size(); index++) {
        if (consumed.contains(slots[index])) continue;

        events.push_back(buildEventAt(index, slots, chosen, dragRuns, spec, grid));
    }

    return events;
}

std::vector<NoteEvent> buildEvents(const SlotMap& chosen, const DifficultySpec& spec, const BeatGrid& grid) {
    std::vector<int> slots;

    for (const auto& [slot, onsets] : chosen) {
        slots.push_back(slot);
    }

    return assembleEvents(slots, chosen, findDragRuns(slots, chosen, spec), spec, grid);
}

// ── Hold limiting ───────────────────────────────────────────────────────────

std::set<int> longestHoldSlots(const std::vector<NoteEvent>& events, int allowance) {
    std::vector<const NoteEvent*> holds;

    for (const NoteEvent& event : events) {
        if (event.kind == NoteKind::Hold) {
            holds.push_back(&event);
        }
    }

    std::ranges::stable_sort(holds, [](const NoteEvent* first, const NoteEvent* second) {
        return first->durationSlots > second->durationSlots;
    });

    std::set<int> kept;
    const size_t keptCount = std::min(holds.size(), static_cast<size_t>(std::max(0, allowance)));

    for (size_t index = 0; index < keptCount; index++) {
        kept.insert(holds[index]->slot);
    }

    return kept;
}

// Plenty of music sustains, so anything that merely rings on qualifies as a
// hold and a chart built on that alone comes out as a wall of them. Holds are
// an accent: only the longest few in a section survive, and the rest go back to
// being taps.
std::vector<NoteEvent> limitHolds(std::vector<NoteEvent> events, const DifficultySpec& spec) {
    const int allowance = static_cast<int>(std::floor(events.size() * spec.holdShare));
    const std::set<int> keptSlots = longestHoldSlots(events, allowance);

    for (NoteEvent& event : events) {
        if (event.kind != NoteKind::Hold) continue;
        if (keptSlots.contains(event.slot)) continue;

        event.kind = NoteKind::Tap;
        event.durationSlots = 0;
    }

    return events;
}

std::vector<NoteEvent> selectSectionEvents(
    const std::vector<GridOnset>& quantized,
    const Section& section,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const std::vector<GridOnset> candidates = candidatesFor(quantized, section, spec);
    const int noteBudget = budgetFor(section, spec, grid);
    const SlotMap chosen = chooseSlots(rankByPriority(candidates), spec, grid, noteBudget);

    return limitHolds(buildEvents(chosen, spec, grid), spec);
}

}  // namespace

double holdClearanceSlots(const DifficultySpec& spec, const BeatGrid& grid) {
    const double releaseSec = std::max(HOLD_RELEASE_SEC, spec.minNoteIntervalSec);

    return (releaseSec / grid.beatPeriodSec) * SLOTS_PER_BEAT;
}

std::vector<SectionEvents> selectEvents(
    const std::vector<GridOnset>& quantized,
    const std::vector<Section>& sections,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    std::vector<SectionEvents> perSection;

    for (const Section& section : sections) {
        perSection.push_back({section, selectSectionEvents(quantized, section, spec, grid)});
    }

    return perSection;
}

}  // namespace synapse
