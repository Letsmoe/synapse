#include "chart/select.hpp"

#include <algorithm>
#include <cmath>
#include <iterator>
#include <limits>
#include <map>
#include <optional>
#include <set>
#include <utility>

#include "chart/mathHelpers.hpp"

namespace synapse {

namespace {

using detail::roundHalfUpToInt;

constexpr int SLOTS_PER_HALF_BAR = SLOTS_PER_BEAT * 2;
constexpr double NO_SLOT = std::numeric_limits<double>::infinity();

constexpr double MAX_HOLD_BEATS = 4;
// Hold tails end on a half-beat line, where the music lets go of a note.
constexpr int HOLD_END_GRID_SLOTS = SLOTS_PER_BEAT / 2;

// A loud mix saturates every register's strength, so strength alone would put a
// third note on every beat of a drop. Three at once is kept for the hit that
// opens a section, with all three registers landing hard together.
constexpr double TRIPLE_CHORD_STRENGTH = 2.4;
constexpr int SECTION_OPENING_SLOTS = SLOTS_PER_BEAT;
// Onset detection turns up the odd weak blip in a decay or a room tail. They
// are not hits a player can hear, so they never earn a note however much room
// the budget has left.
constexpr double MIN_ONSET_STRENGTH = 0.5;
// Each page earns notes in proportion to how much is going on: the full
// density where the track is loudest, down to this share of it where it is
// quietest.
constexpr double QUIET_DENSITY = 0.2;
// Following a drag is half the work of tapping a note.
constexpr double DRAG_NODE_COST = 0.5;
// A build-up is charted as densely as the loudest part of the track, however
// quietly it starts: the free hand's column or ladder is what carries it.
constexpr double BUILD_UP_DENSITY = 1;

// Drags follow a stream in the mid or high register. The low register is the
// kick, which the other hand keeps tapping underneath.
constexpr Voice DRAG_VOICES[] = {Voice::Mid, Voice::High};
// A sweep follows eighths or anything faster. Sparser nodes read as separate
// notes joined by a line rather than as one gesture.
constexpr int MAX_SWEEP_SPACING_SLOTS = SLOTS_PER_BEAT / 2;
// A busy mix masks notes of a stream around every drum hit, so a stream
// carries on across a gap of up to a beat as long as it stays on its own step.
// It must still average more than one note a beat: an eighth stream with a
// note lost to every other drum hit keeps 1.25, offbeats alone are a rhythm
// at 1.
constexpr int MAX_STREAM_GAP_SLOTS = SLOTS_PER_BEAT;
constexpr double MIN_STREAM_NOTES_PER_BEAT = 1.2;
// A sweep follows a stream for up to two pages, through the page turn between
// them, so a long run reads as one gesture rather than a string of short ones.
constexpr int SWEEP_WINDOW_PAGES = 2;
// Shorter than a page, a run is a fill rather than a texture.
constexpr int MIN_SWEEP_PAGES = 1;
// Sweeps go on every window of a stream if they fit the section's allowance,
// else on every second one, and so on, so they come back on a steady rhythm.
constexpr int SWEEP_PERIODS_WINDOWS[] = {1, 2, 4, 8};
// A sweep takes at most this share of its page's notes and leaves the rest to
// the free hand. On a quieter page it keeps every second step of its stream,
// or every fourth, until it fits, but never thins below what draws its arc.
constexpr double SWEEP_PAGE_SHARE = 0.7;
constexpr int MIN_SWEEP_NODES_PER_PAGE = 3;
// Where the track is this loud a stream in each register gets its own sweep,
// one for each hand, and a lone sweep may cross the whole playfield.
constexpr double LOUD_SWEEP_LEVEL = 0.9;
// Two registers sharing this share of their notes are one instrument heard in
// both, which one hand sweeps, rather than two streams for two hands.
constexpr double SAME_STREAM_SHARE = 0.7;
// A slide is two or three sixteenths or triplets that lead into a beat.
constexpr int MAX_SLIDE_SPACING_SLOTS = SLOTS_PER_BEAT / 3;
constexpr size_t MIN_SLIDE_NOTES = 2;
constexpr size_t MAX_SLIDE_NOTES = 3;
// Through a bridge the higher difficulties glide: long drags that carry a hand
// slowly across whole pages, a node on each beat, half the pace of the eighths
// a sweep follows. A glide takes two bars of one register from a bar line,
// where that register sounds on most of their beats.
constexpr int GLIDE_BEATS = 8;
constexpr size_t GLIDE_MIN_NODES = 6;

// A section quieter than this on average is an intro, a bridge or an outro.
constexpr double CALM_SECTION_LOUDNESS = 0.5;

// A build-up hold runs at most this long; past it the free hand has carried
// the chart alone for long enough.
constexpr int MAX_SWELL_HOLD_BEATS = 16;
constexpr int MIN_SWELL_HOLD_BEATS = 4;

using OnsetKey = std::pair<Voice, int>;
using SlotMap = std::map<int, std::vector<GridOnset>>;
using Strengths = std::map<OnsetKey, double>;
// Notes each page may hold, by page index.
using PageQuotas = std::map<int, double>;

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

int kindOrder(NoteKind kind) {
    switch (kind) {
        case NoteKind::Drag:
            return 0;
        case NoteKind::Hold:
            return 1;
        case NoteKind::Tap:
            return 2;
    }

    return 2;
}

// Drags and holds first at a shared slot, so the layout knows which hand is busy.
bool byPlayOrder(const NoteEvent& first, const NoteEvent& second) {
    if (first.slot != second.slot) {
        return first.slot < second.slot;
    }

    return kindOrder(first.kind) < kindOrder(second.kind);
}

int slotOf(const GridOnset& onset) {
    return roundHalfUpToInt(onset.beatPosition * SLOTS_PER_BEAT);
}

OnsetKey onsetKey(const GridOnset& onset) {
    return OnsetKey{onset.voice, slotOf(onset)};
}

int halfBarOf(int slot, const BeatGrid& grid) {
    const double fromDownbeat = slot - grid.downbeatPhase * SLOTS_PER_BEAT;

    return static_cast<int>(std::floor(fromDownbeat / SLOTS_PER_HALF_BAR));
}

bool isHalfBarLine(int slot, const BeatGrid& grid) {
    return slot == grid.downbeatPhase * SLOTS_PER_BEAT + halfBarOf(slot, grid) * SLOTS_PER_HALF_BAR;
}

bool opensSection(int slot, const Section& section) {
    return slot < section.startBeat * SLOTS_PER_BEAT + SECTION_OPENING_SLOTS;
}

bool rings(const GridOnset& onset) {
    return onset.sustainBeats >= MIN_HOLD_BEATS;
}

// ── Candidate filtering and ranking ─────────────────────────────────────────

bool isCandidate(const GridOnset& onset, const Section& section, const DifficultySpec& spec) {
    if (onset.beatPosition < section.startBeat || onset.beatPosition >= section.endBeat) {
        return false;
    }

    if (std::ranges::find(spec.voices, onset.voice) == spec.voices.end() || onset.strength < MIN_ONSET_STRENGTH) {
        return false;
    }

    return std::ranges::find(spec.allowedSubdivisions, onset.subdivision) != spec.allowedSubdivisions.end();
}

std::vector<GridOnset> candidatesFor(
    const std::vector<GridOnset>& quantized,
    const Section& section,
    const DifficultySpec& spec) {
    std::vector<GridOnset> candidates;

    std::ranges::copy_if(quantized, std::back_inserter(candidates), [&](const GridOnset& onset) {
        return isCandidate(onset, section, spec);
    });

    return candidates;
}

double priorityOf(const GridOnset& onset) {
    return onset.strength * voicePriority(onset.voice) * onset.metricWeight *
           subdivisionPriority(onset.subdivision);
}

// Ranking, rather than a hard density gate, is what keeps the chart both full
// and under control: the loudest and most metrically important hits are taken
// first and the budget simply runs out on the rest. A sound that rings long
// enough to hold is a melody or pad note heard through the beat, so it goes
// ahead of any drum, however loud and well placed.
std::vector<GridOnset> rankByPriority(std::vector<GridOnset> candidates) {
    std::ranges::stable_sort(candidates, [](const GridOnset& first, const GridOnset& second) {
        if (rings(first) != rings(second)) {
            return rings(first);
        }

        return priorityOf(first) > priorityOf(second);
    });

    return candidates;
}

// Every half bar gets its best hit before any half bar gets a second, so a
// page is never left empty while its neighbours fill up.
std::vector<GridOnset> coverHalfBarsFirst(const std::vector<GridOnset>& ranked, const BeatGrid& grid) {
    std::set<int> covered;
    std::vector<GridOnset> leaders;
    std::vector<GridOnset> rest;

    for (const GridOnset& onset : ranked) {
        const bool firstInHalfBar = covered.insert(halfBarOf(slotOf(onset), grid)).second;

        if (firstInHalfBar) {
            leaders.push_back(onset);
            continue;
        }

        rest.push_back(onset);
    }

    leaders.insert(leaders.end(), rest.begin(), rest.end());

    return leaders;
}

// ── Page quotas ─────────────────────────────────────────────────────────────

struct SlotSpan {
    int fromSlot;
    int toSlot;
};

// How loud the section is beat by beat, the notes that earns each of its pages, and whether it is a bridge.
struct SectionDynamics {
    const std::vector<double>& loudness;
    PageQuotas quotas;
    bool isBridge;
};

double densityAt(const std::vector<double>& loudness, int beat) {
    if (beat < 0 || beat >= static_cast<int>(loudness.size())) {
        return QUIET_DENSITY;
    }

    return QUIET_DENSITY + (1 - QUIET_DENSITY) * loudness[static_cast<size_t>(beat)];
}

double beatDensity(int beat, const std::vector<double>& loudness, const std::vector<SlotSpan>& buildUps) {
    const int slot = beat * SLOTS_PER_BEAT;
    const bool underBuildUp = std::ranges::any_of(buildUps, [&](const SlotSpan& span) {
        return slot >= span.fromSlot && slot < span.toSlot;
    });

    if (underBuildUp) {
        return BUILD_UP_DENSITY;
    }

    return densityAt(loudness, beat);
}

double quotaOf(const PageQuotas& quotas, int page) {
    const auto found = quotas.find(page);

    if (found == quotas.end()) {
        return 0;
    }

    return found->second;
}

double totalOf(const PageQuotas& quotas) {
    double total = 0;

    for (const auto& [page, quota] : quotas) {
        total += quota;
    }

    return total;
}

// Every beat earns notes by how loud it is, or in full under a build-up, and
// each page gets what its beats earn, rounded as a running total so the pages
// add up to the section's whole.
PageQuotas pageQuotas(
    const Section& section,
    const std::vector<double>& loudness,
    const std::vector<SlotSpan>& buildUps,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const PageTurns turns = pageTurnsOf(grid);
    PageQuotas quotas;
    double earned = 0;
    double handedOut = 0;

    for (int beat = section.startBeat; beat < section.endBeat; beat++) {
        const int page = pageOfSlot(beat * SLOTS_PER_BEAT, turns);

        earned += grid.beatPeriodSec * spec.targetNotesPerSecond * beatDensity(beat, loudness, buildUps);
        quotas[page] = quotaOf(quotas, page) + detail::roundHalfUp(earned) - handedOut;
        handedOut = detail::roundHalfUp(earned);
    }

    return quotas;
}

double loudnessAt(const std::vector<double>& loudness, int beat) {
    if (beat < 0 || beat >= static_cast<int>(loudness.size())) {
        return 0;
    }

    return loudness[static_cast<size_t>(beat)];
}

int beatOfSlot(int slot) {
    return static_cast<int>(std::floor(static_cast<double>(slot) / SLOTS_PER_BEAT));
}

// Mean loudness over the beats a run of slots covers.
double loudnessOver(const std::vector<int>& slots, const std::vector<double>& loudness) {
    const int fromBeat = beatOfSlot(slots.front());
    const int toBeat = beatOfSlot(slots.back());
    double total = 0;

    for (int beat = fromBeat; beat <= toBeat; beat++) {
        total += loudnessAt(loudness, beat);
    }

    return total / (toBeat - fromBeat + 1);
}

// ── Drags ───────────────────────────────────────────────────────────────────

struct DragRun {
    Voice voice;
    // The head and nodes.
    std::vector<int> slots;
    // Every note of the stream the run follows, including those thinned out of it.
    std::vector<int> covered;
    DragReach reach;
    bool isGlide;
};

struct DragPlan {
    std::vector<NoteEvent> events;
    // Onsets a drag plays, by voice and slot, which no tap may play again.
    std::set<OnsetKey> claimed;
    std::vector<SlotSpan> spans;
    // Where no hand is free to tap: two sweeps overlap, or a lone sweep crosses
    // the whole playfield and the dragging hand reaches into the other's half.
    std::vector<SlotSpan> handsFullSpans;
    // Every slot a drag head or node lands on, ascending.
    std::vector<int> busySlots;
    // Where a sweep or a glide keeps one hand running: that takes all of a
    // player's attention, so the other hand only marks the half bars.
    std::vector<SlotSpan> sweepingSpans;
};

// Strength and pitch of every drag candidate, by voice and slot.
struct DragSounds {
    Strengths strengths;
    std::map<OnsetKey, double> pitches;
};

DragSounds soundsByKey(const std::vector<GridOnset>& candidates) {
    DragSounds sounds;

    for (const GridOnset& onset : candidates) {
        sounds.strengths[onsetKey(onset)] = onset.strength;
        sounds.pitches[onsetKey(onset)] = onset.pitchNorm;
    }

    return sounds;
}

SlotSpan spanOf(const DragRun& run) {
    return SlotSpan{run.slots.front(), run.slots.back()};
}

// Where any two of the runs overlap.
std::vector<SlotSpan> overlapsWithin(const std::vector<DragRun>& runs) {
    std::vector<SlotSpan> overlaps;

    for (size_t first = 0; first < runs.size(); first++) {
        for (size_t second = first + 1; second < runs.size(); second++) {
            const int fromSlot = std::max(runs[first].slots.front(), runs[second].slots.front());
            const int toSlot = std::min(runs[first].slots.back(), runs[second].slots.back());

            if (fromSlot <= toSlot) overlaps.push_back(SlotSpan{fromSlot, toSlot});
        }
    }

    return overlaps;
}

std::vector<int> voiceSlots(const std::vector<GridOnset>& candidates, Voice voice) {
    std::vector<int> slots;

    for (const GridOnset& onset : candidates) {
        if (onset.voice == voice) {
            slots.push_back(slotOf(onset));
        }
    }

    std::ranges::stable_sort(slots);

    return slots;
}

std::vector<int> evenRunFrom(const std::vector<int>& slots, size_t start, int maxSpacing) {
    const int spacing = slots[start + 1] - slots[start];
    std::vector<int> run = {slots[start]};

    if (spacing > maxSpacing) {
        return run;
    }

    for (size_t index = start + 1; index < slots.size() && slots[index] - slots[index - 1] == spacing; index++) {
        run.push_back(slots[index]);
    }

    return run;
}

// Maximal runs of at least two slots at one exact spacing no wider than maxSpacing.
std::vector<std::vector<int>> evenRuns(const std::vector<int>& slots, int maxSpacing) {
    std::vector<std::vector<int>> runs;
    size_t start = 0;

    while (start + 1 < slots.size()) {
        std::vector<int> run = evenRunFrom(slots, start, maxSpacing);

        start += std::max<size_t>(1, run.size());

        if (run.size() >= 2) {
            runs.push_back(std::move(run));
        }
    }

    return runs;
}

bool inSpans(const std::vector<SlotSpan>& spans, int slot) {
    return std::ranges::any_of(spans, [&](const SlotSpan& span) {
        return slot >= span.fromSlot && slot <= span.toSlot;
    });
}

bool overlapsSpans(const std::vector<SlotSpan>& spans, int fromSlot, int toSlot) {
    return std::ranges::any_of(spans, [&](const SlotSpan& span) {
        return fromSlot <= span.toSlot && toSlot >= span.fromSlot;
    });
}

// ── Build-up holds ──────────────────────────────────────────────────────────

struct SwellPlan {
    std::vector<NoteEvent> events;
    std::vector<SlotSpan> spans;
};

// Where in the section a swell is held from: where it starts, or the section's
// own start for a swell that starts too close to the end of the section before
// to be held there.
std::optional<int> holdStartBeat(const Swell& swell, const Section& section) {
    if (swell.startBeat >= section.startBeat && swell.startBeat < section.endBeat) {
        return swell.startBeat;
    }

    const int lead = section.startBeat - swell.startBeat;

    if (lead > 0 && lead < MIN_SWELL_HOLD_BEATS && swell.endBeat > section.startBeat) {
        return section.startBeat;
    }

    return std::nullopt;
}

std::optional<NoteEvent> swellHold(
    const Swell& swell,
    int startBeat,
    const Section& section,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const int slot = startBeat * SLOTS_PER_BEAT;
    const int endBeat = std::min({swell.endBeat, section.endBeat, startBeat + MAX_SWELL_HOLD_BEATS});
    const int durationSlots = holdSlotsWithin(slot, endBeat * SLOTS_PER_BEAT - slot - holdClearanceSlots(spec, grid));

    if (durationSlots < MIN_SWELL_HOLD_BEATS * SLOTS_PER_BEAT) {
        return std::nullopt;
    }

    return NoteEvent{slot, NoteKind::Hold, swell.voice, 1, durationSlots, 1, {}, {}, DragReach::Half, false};
}

// A swell starting in the section is held at its edge while the other hand plays on.
SwellPlan planSwellHolds(
    const std::vector<Swell>& swells,
    const Section& section,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    SwellPlan plan;

    if (!spec.allowHolds) {
        return plan;
    }

    for (const Swell& swell : swells) {
        const std::optional<int> startBeat = holdStartBeat(swell, section);

        if (!startBeat) continue;

        const std::optional<NoteEvent> hold = swellHold(swell, *startBeat, section, spec, grid);

        if (!hold || overlapsSpans(plan.spans, hold->slot, hold->slot + hold->durationSlots)) continue;

        plan.events.push_back(*hold);
        plan.spans.push_back(SlotSpan{hold->slot, hold->slot + hold->durationSlots});
    }

    return plan;
}

// ── Streams and sweeps ──────────────────────────────────────────────────────

bool continuesStream(int gap, int step) {
    if (step <= 0) {
        return false;
    }

    return gap % step == 0 && gap <= MAX_STREAM_GAP_SLOTS;
}

std::vector<int> streamFrom(const std::vector<int>& slots, size_t start, int maxSpacing) {
    const int step = slots[start + 1] - slots[start];
    std::vector<int> run = {slots[start]};

    if (step > maxSpacing) {
        return run;
    }

    for (size_t index = start + 1; index < slots.size(); index++) {
        if (!continuesStream(slots[index] - slots[index - 1], step)) break;

        run.push_back(slots[index]);
    }

    return run;
}

// Runs of one voice on a steady step no wider than maxSpacing, carrying on
// across a masked note or two, so a stream is not cut short by the mix.
std::vector<std::vector<int>> streamRuns(const std::vector<int>& slots, int maxSpacing) {
    std::vector<std::vector<int>> runs;
    size_t start = 0;

    while (start + 1 < slots.size()) {
        std::vector<int> run = streamFrom(slots, start, maxSpacing);

        start += std::max<size_t>(1, run.size());

        if (run.size() >= 2) {
            runs.push_back(std::move(run));
        }
    }

    return runs;
}

// Windows of SWEEP_WINDOW_PAGES pages, counted from the first page turn.
int sweepWindowOf(int slot, const BeatGrid& grid) {
    const int page = pageOfSlot(slot, pageTurnsOf(grid));

    return static_cast<int>(std::floor(static_cast<double>(page) / SWEEP_WINDOW_PAGES));
}

std::vector<std::vector<int>> splitAtWindows(const std::vector<int>& run, const BeatGrid& grid) {
    std::vector<std::vector<int>> chunks;

    for (const int slot : run) {
        if (!chunks.empty() && sweepWindowOf(chunks.back().front(), grid) == sweepWindowOf(slot, grid)) {
            chunks.back().push_back(slot);
            continue;
        }

        chunks.push_back({slot});
    }

    return chunks;
}

// Long enough to fill a page and dense enough to be a stream, counting the last note's own step.
bool isSweep(const std::vector<int>& chunk, const DifficultySpec& spec, const BeatGrid& grid) {
    if (static_cast<int>(chunk.size()) < spec.minDragNotes) {
        return false;
    }

    const int lengthSlots = chunk.back() - chunk.front() + (chunk[1] - chunk[0]);

    if (lengthSlots < slotsPerPageAt(chunk.front(), pageTurnsOf(grid)) * MIN_SWEEP_PAGES) {
        return false;
    }

    const double lengthBeats = static_cast<double>(lengthSlots) / SLOTS_PER_BEAT;

    return static_cast<double>(chunk.size()) / lengthBeats >= MIN_STREAM_NOTES_PER_BEAT;
}

double meanStrength(const DragRun& run, const Strengths& strengths) {
    double total = 0;

    for (const int slot : run.slots) {
        total += strengths.at(OnsetKey{run.voice, slot});
    }

    return total / static_cast<double>(run.slots.size());
}

// Length first; mean strength only separates runs of equal length.
double sweepScore(const DragRun& run, const Strengths& strengths) {
    return static_cast<double>(run.slots.size()) + meanStrength(run, strengths) * 0.5;
}

using SweepWindows = std::map<int, std::vector<DragRun>>;

// One run per register in each window, the longest and then the loudest.
void keepBetterSweep(SweepWindows& byWindow, DragRun run, const BeatGrid& grid, const Strengths& strengths) {
    std::vector<DragRun>& runs = byWindow[sweepWindowOf(run.slots.front(), grid)];
    const auto rival = std::ranges::find_if(runs, [&](const DragRun& other) { return other.voice == run.voice; });

    if (rival == runs.end()) {
        runs.push_back(std::move(run));
        return;
    }

    if (sweepScore(*rival, strengths) >= sweepScore(run, strengths)) return;

    *rival = std::move(run);
}

int smallestStep(const std::vector<int>& slots) {
    int step = std::numeric_limits<int>::max();

    for (size_t index = 1; index < slots.size(); index++) {
        step = std::min(step, slots[index] - slots[index - 1]);
    }

    return step;
}

int sweepNodesAllowed(double quota) {
    const int fitting = static_cast<int>(std::floor((quota * SWEEP_PAGE_SHARE) / DRAG_NODE_COST));

    return std::max(MIN_SWEEP_NODES_PER_PAGE, fitting);
}

// Every second step of the stream, then every fourth and so on, counted from the head, until the page fits.
std::vector<int> thinnedPage(const std::vector<int>& pageSlots, int head, int step, int allowed) {
    int stride = step;
    std::vector<int> kept = pageSlots;

    while (static_cast<int>(kept.size()) > allowed) {
        stride *= 2;
        kept.clear();
        std::ranges::copy_if(pageSlots, std::back_inserter(kept), [&](int slot) { return (slot - head) % stride == 0; });
    }

    return kept;
}

// The stream's notes the sweep plays, thinned page by page to what each page's quota allows.
std::vector<int> thinnedSweep(const std::vector<int>& chunk, const PageQuotas& quotas, const BeatGrid& grid) {
    const PageTurns turns = pageTurnsOf(grid);
    const int step = smallestStep(chunk);
    std::vector<int> slots;

    for (const std::vector<int>& pageSlots : slotsByPage(chunk, turns)) {
        const int allowed = sweepNodesAllowed(quotaOf(quotas, pageOfSlot(pageSlots.front(), turns)));
        const std::vector<int> kept = thinnedPage(pageSlots, chunk.front(), step, allowed);

        slots.insert(slots.end(), kept.begin(), kept.end());
    }

    return slots;
}

DragRun sweepRun(const std::vector<int>& chunk, Voice voice, const PageQuotas& quotas, const BeatGrid& grid) {
    return DragRun{voice, thinnedSweep(chunk, quotas, grid), chunk, DragReach::Half, false};
}

// Whether two runs share most of the notes either plays.
bool isSameStream(const DragRun& first, const DragRun& second) {
    const std::set<int> firstSlots(first.covered.begin(), first.covered.end());
    const auto shared = std::ranges::count_if(second.covered, [&](int slot) { return firstSlots.contains(slot); });
    const auto either = static_cast<std::ptrdiff_t>(first.covered.size() + second.covered.size()) - shared;

    return static_cast<double>(shared) / static_cast<double>(either) >= SAME_STREAM_SHARE;
}

DragReach loudReach(size_t sweepCount) {
    if (sweepCount > 1) {
        return DragReach::Pair;
    }

    return DragReach::Whole;
}

// Where the track is loud each register's stream gets a hand, and a stream
// with no partner may sweep the whole playfield; elsewhere the best run alone.
std::vector<DragRun> keptInWindow(std::vector<DragRun> runs, const std::vector<double>& loudness, const Strengths& strengths) {
    std::ranges::stable_sort(runs, [&](const DragRun& first, const DragRun& second) {
        return sweepScore(first, strengths) > sweepScore(second, strengths);
    });

    if (loudnessOver(runs.front().slots, loudness) < LOUD_SWEEP_LEVEL) {
        return {runs.front()};
    }

    std::vector<DragRun> together = {runs.front()};

    for (size_t index = 1; index < runs.size(); index++) {
        if (!isSameStream(runs.front(), runs[index])) together.push_back(runs[index]);
    }

    for (DragRun& run : together) {
        run.reach = loudReach(together.size());
    }

    return together;
}

// One sweep per window, so both hands are never dragging at once, except
// where the track is loud.
SweepWindows keptPerWindow(const SweepWindows& byWindow, const std::vector<double>& loudness, const Strengths& strengths) {
    SweepWindows kept;

    for (const auto& [window, runs] : byWindow) {
        kept[window] = keptInWindow(runs, loudness, strengths);
    }

    return kept;
}

std::vector<std::vector<int>> streamChunks(const std::vector<GridOnset>& candidates, Voice voice, const BeatGrid& grid) {
    std::vector<std::vector<int>> chunks;

    for (const std::vector<int>& run : streamRuns(voiceSlots(candidates, voice), MAX_SWEEP_SPACING_SLOTS)) {
        const std::vector<std::vector<int>> split = splitAtWindows(run, grid);

        chunks.insert(chunks.end(), split.begin(), split.end());
    }

    return chunks;
}

// Streams cut at window lines and thinned to their pages' quotas, the best
// in each register kept, the longest and then the loudest.
SweepWindows sweepsByWindow(
    const std::vector<GridOnset>& candidates,
    const std::vector<SlotSpan>& swellSpans,
    const SectionDynamics& dynamics,
    const DifficultySpec& spec,
    const BeatGrid& grid,
    const Strengths& strengths) {
    SweepWindows byWindow;

    for (const Voice voice : DRAG_VOICES) {
        for (const std::vector<int>& chunk : streamChunks(candidates, voice, grid)) {
            if (!isSweep(chunk, spec, grid)) continue;
            if (overlapsSpans(swellSpans, chunk.front(), chunk.back())) continue;

            DragRun run = sweepRun(chunk, voice, dynamics.quotas, grid);

            if (static_cast<int>(run.slots.size()) < spec.minDragNotes) continue;

            keepBetterSweep(byWindow, std::move(run), grid, strengths);
        }
    }

    return keptPerWindow(byWindow, dynamics.loudness, strengths);
}

int nodeTotal(const std::vector<DragRun>& runs) {
    int total = 0;

    for (const DragRun& run : runs) {
        total += static_cast<int>(run.slots.size());
    }

    return total;
}

std::vector<DragRun> sweepsEvery(const SweepWindows& byWindow, int firstWindow, int period) {
    std::vector<DragRun> picked;

    for (const auto& [window, runs] : byWindow) {
        if ((window - firstWindow) % period != 0) continue;

        picked.insert(picked.end(), runs.begin(), runs.end());
    }

    return picked;
}

std::vector<DragRun> chooseSweeps(
    const SweepWindows& byWindow,
    const Section& section,
    const BeatGrid& grid,
    int room) {
    const int firstWindow = sweepWindowOf(section.startBeat * SLOTS_PER_BEAT, grid);

    for (const int period : SWEEP_PERIODS_WINDOWS) {
        std::vector<DragRun> picked = sweepsEvery(byWindow, firstWindow, period);

        if (nodeTotal(picked) <= room) {
            return picked;
        }
    }

    return {};
}

// ── Slides ──────────────────────────────────────────────────────────────────

bool leadsIntoBeat(const std::vector<int>& run) {
    const int spacing = run[1] - run[0];

    return (run.back() + spacing) % SLOTS_PER_BEAT == 0;
}

// Nothing in the same voice just before, so the slide starts a gesture of its own.
bool quietBefore(const std::vector<int>& slots, const std::vector<int>& run) {
    const int spacing = run[1] - run[0];
    const int from = run[0] - 2 * spacing;

    return std::ranges::none_of(slots, [&](int slot) { return slot >= from && slot < run[0]; });
}

bool isSlide(const std::vector<int>& slots, const std::vector<int>& run) {
    if (run.size() < MIN_SLIDE_NOTES || run.size() > MAX_SLIDE_NOTES) {
        return false;
    }

    return leadsIntoBeat(run) && quietBefore(slots, run);
}

std::vector<DragRun> slideRuns(const std::vector<int>& slots, Voice voice) {
    std::vector<DragRun> slides;

    for (std::vector<int>& run : evenRuns(slots, MAX_SLIDE_SPACING_SLOTS)) {
        if (isSlide(slots, run)) {
            slides.push_back(DragRun{voice, run, run, DragReach::Half, false});
        }
    }

    return slides;
}

// The voice's notes on the beat over the two bars from fromBeat.
std::vector<int> beatSlotsOf(const std::vector<GridOnset>& candidates, Voice voice, int fromBeat) {
    const int fromSlot = fromBeat * SLOTS_PER_BEAT;
    const int toSlot = (fromBeat + GLIDE_BEATS) * SLOTS_PER_BEAT;
    std::vector<int> slots = voiceSlots(candidates, voice);

    std::erase_if(slots, [&](int slot) {
        return slot < fromSlot || slot >= toSlot || slot % SLOTS_PER_BEAT != 0;
    });

    return slots;
}

// The register heard on most of the two bars' beats, the lower of equals, if it is heard on enough of them.
std::optional<DragRun> glideFrom(const std::vector<GridOnset>& candidates, int fromBeat) {
    DragRun best{Voice::Mid, {}, {}, DragReach::Half, true};

    for (const Voice voice : DRAG_VOICES) {
        std::vector<int> slots = beatSlotsOf(candidates, voice, fromBeat);

        if (slots.size() <= best.slots.size()) continue;

        best.voice = voice;
        best.slots = std::move(slots);
    }

    if (best.slots.size() < GLIDE_MIN_NODES) {
        return std::nullopt;
    }

    best.covered = best.slots;

    return best;
}

// A glide on every two bars of the bridge, from its first bar line, whose register sounds on enough of their beats.
std::vector<DragRun> glideRuns(
    const std::vector<GridOnset>& candidates,
    const std::vector<SlotSpan>& swellSpans,
    const Section& section,
    const BeatGrid& grid) {
    std::vector<DragRun> runs;

    for (int beat = barLineFrom(section.startBeat, grid); beat + GLIDE_BEATS <= section.endBeat; beat += GLIDE_BEATS) {
        std::optional<DragRun> run = glideFrom(candidates, beat);

        if (!run || overlapsSpans(swellSpans, run->slots.front(), run->slots.back())) continue;

        runs.push_back(std::move(*run));
    }

    return runs;
}

bool runsOverlap(const DragRun& first, const DragRun& second) {
    return first.slots.front() <= second.slots.back() && second.slots.front() <= first.slots.back();
}

bool overlapsAnySweep(const std::vector<DragRun>& sweeps, const DragRun& run) {
    return std::ranges::any_of(sweeps, [&](const DragRun& sweep) { return runsOverlap(sweep, run); });
}

std::vector<DragRun> slideCandidates(
    const std::vector<GridOnset>& candidates,
    const std::vector<DragRun>& sweeps,
    const std::vector<SlotSpan>& swellSpans,
    const Strengths& strengths) {
    std::vector<DragRun> slides;

    for (const Voice voice : DRAG_VOICES) {
        for (DragRun& run : slideRuns(voiceSlots(candidates, voice), voice)) {
            slides.push_back(std::move(run));
        }
    }

    std::erase_if(slides, [&](const DragRun& run) {
        return overlapsAnySweep(sweeps, run) || overlapsSpans(swellSpans, run.slots.front(), run.slots.back());
    });
    std::ranges::stable_sort(slides, [&](const DragRun& first, const DragRun& second) {
        return meanStrength(first, strengths) > meanStrength(second, strengths);
    });

    return slides;
}

// Short quick runs that land on a beat, loudest first, while the drag
// allowance lasts. A slide never overlaps another drag or a build-up hold.
std::vector<DragRun> chooseSlides(
    const std::vector<GridOnset>& candidates,
    const std::vector<DragRun>& sweeps,
    const std::vector<SlotSpan>& swellSpans,
    const Strengths& strengths,
    int room) {
    std::vector<DragRun> picked;
    int remaining = room;

    for (DragRun& run : slideCandidates(candidates, sweeps, swellSpans, strengths)) {
        const bool clashes = std::ranges::any_of(picked, [&](const DragRun& other) { return runsOverlap(other, run); });

        if (static_cast<int>(run.slots.size()) > remaining || clashes) {
            continue;
        }

        remaining -= static_cast<int>(run.slots.size());
        picked.push_back(std::move(run));
    }

    return picked;
}

void addRun(DragPlan& plan, const DragRun& run, const DragSounds& sounds) {
    const int head = run.slots.front();
    NoteEvent event{
        head, NoteKind::Drag, run.voice, sounds.strengths.at(OnsetKey{run.voice, head}), 0, 1, {}, {}, run.reach, run.isGlide,
    };

    for (size_t index = 1; index < run.slots.size(); index++) {
        event.dragNodeSlots.push_back(run.slots[index] - head);
    }

    for (const int slot : run.slots) {
        event.dragPitches.push_back(sounds.pitches.at(OnsetKey{run.voice, slot}));
        plan.busySlots.push_back(slot);
    }

    for (const int slot : run.covered) {
        plan.claimed.insert(OnsetKey{run.voice, slot});
    }

    plan.events.push_back(std::move(event));
    plan.spans.push_back(SlotSpan{head, run.slots.back()});
}

std::vector<SlotSpan> spansOf(const std::vector<DragRun>& runs) {
    std::vector<SlotSpan> spans;

    std::ranges::transform(runs, std::back_inserter(spans), spanOf);

    return spans;
}

std::vector<SlotSpan> handsFullSpansOf(const std::vector<DragRun>& sweeps) {
    std::vector<SlotSpan> spans = overlapsWithin(sweeps);

    for (const DragRun& run : sweeps) {
        if (run.reach == DragReach::Whole) spans.push_back(spanOf(run));
    }

    return spans;
}

DragPlan withRuns(DragPlan plan, const std::vector<DragRun>& runs, const DragSounds& sounds) {
    for (const DragRun& run : runs) {
        addRun(plan, run, sounds);
    }

    std::ranges::stable_sort(plan.busySlots);

    return plan;
}

// Drags keep clear of build-up holds, which already tie up a hand, and of the
// section's opening beat, which belongs to the chord that opens it. A bridge
// glides where the difficulty has glides; any other section sweeps its streams
// and slides into its beats.
DragPlan planDrags(
    const std::vector<GridOnset>& candidates,
    const SwellPlan& swellHolds,
    const Section& section,
    const SectionDynamics& dynamics,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    DragPlan plan;

    if (!spec.allowDrags) {
        return plan;
    }

    std::vector<GridOnset> dragCandidates;

    std::ranges::copy_if(candidates, std::back_inserter(dragCandidates), [&](const GridOnset& onset) {
        return !opensSection(slotOf(onset), section);
    });

    const DragSounds sounds = soundsByKey(dragCandidates);

    if (spec.glidesBridges && dynamics.isBridge) {
        const std::vector<DragRun> glides = glideRuns(dragCandidates, swellHolds.spans, section, grid);

        plan.sweepingSpans = spansOf(glides);

        return withRuns(std::move(plan), glides, sounds);
    }

    const int room = static_cast<int>(std::floor(totalOf(dynamics.quotas) * spec.dragShare));
    const SweepWindows byWindow =
        sweepsByWindow(dragCandidates, swellHolds.spans, dynamics, spec, grid, sounds.strengths);
    const std::vector<DragRun> sweeps = chooseSweeps(byWindow, section, grid, room);
    const std::vector<DragRun> slides =
        chooseSlides(dragCandidates, sweeps, swellHolds.spans, sounds.strengths, room - nodeTotal(sweeps));
    std::vector<DragRun> runs = sweeps;

    runs.insert(runs.end(), slides.begin(), slides.end());
    plan = withRuns(std::move(plan), runs, sounds);
    plan.handsFullSpans = handsFullSpansOf(sweeps);
    plan.sweepingSpans = spansOf(sweeps);

    return plan;
}

// ── Slot selection ──────────────────────────────────────────────────────────

// Where a drag or a build-up hold leaves a single hand to tap, where two sweeps
// leave none, and where a sweep leaves the free hand only the half bars.
struct BusySpans {
    std::vector<SlotSpan> oneHanded;
    std::vector<SlotSpan> bothHands;
    std::vector<SlotSpan> sweeping;
};

// What selection has left to hand out, spent as it walks the ranked onsets.
struct SelectionRoom {
    int minimumGapSlots;
    BusySpans busy;
    int oneHandGapSlots;
    int chords;
};

// What each page has left for taps once drags and build-up holds have taken their share.
PageQuotas pageRooms(const PageQuotas& quotas, const DragPlan& drags, const SwellPlan& swellHolds, const BeatGrid& grid) {
    const PageTurns turns = pageTurnsOf(grid);
    PageQuotas rooms = quotas;

    for (const int slot : drags.busySlots) {
        const int page = pageOfSlot(slot, turns);

        rooms[page] = quotaOf(rooms, page) - DRAG_NODE_COST;
    }

    for (const NoteEvent& hold : swellHolds.events) {
        const int page = pageOfSlot(hold.slot, turns);

        rooms[page] = quotaOf(rooms, page) - 1;
    }

    return rooms;
}

double openRoom(const PageQuotas& rooms) {
    double total = 0;

    for (const auto& [page, room] : rooms) {
        total += std::max(0.0, room);
    }

    return total;
}

int gapSlots(const DifficultySpec& spec, const BeatGrid& grid) {
    const double gapBeats = spec.minNoteIntervalSec / grid.beatPeriodSec;

    return std::max(1, roundHalfUpToInt(gapBeats * SLOTS_PER_BEAT));
}

int oneHandGapSlots(const BeatGrid& grid) {
    return static_cast<int>(std::ceil((ONE_HAND_MIN_SEC / grid.beatPeriodSec) * SLOTS_PER_BEAT));
}

int gapFor(const SelectionRoom& room, bool isOneHanded) {
    if (isOneHanded) {
        return room.oneHandGapSlots;
    }

    return room.minimumGapSlots;
}

// Several registers landing together is the normal case in mixed music, so a
// chart that chords every one of them is a wall of doubles. Chords are an
// accent, and the onsets arrive strongest first, so the allowance falls to the
// hardest hits of the section. Turning one down leaves its place in the budget
// for another slot.
bool widenChord(
    std::vector<GridOnset>& existing,
    const GridOnset& onset,
    const DifficultySpec& spec,
    SelectionRoom& room) {
    const int size = static_cast<int>(existing.size());

    if (size >= spec.maxNotesPerTick || (size == 1 && room.chords <= 0)) {
        return false;
    }

    if (size == 1) {
        room.chords--;
    }

    existing.push_back(onset);

    return true;
}

// Two taps closer than the difficulty's floor would fight for the same hand.
bool hasNeighbourWithin(const SlotMap& chosen, int slot, int minimumGapSlots) {
    for (int offset = 1; offset < minimumGapSlots; offset++) {
        if (chosen.contains(slot - offset) || chosen.contains(slot + offset)) {
            return true;
        }
    }

    return false;
}

// A single free hand takes no chords and needs its own pace.
bool acceptOnset(SlotMap& chosen, const GridOnset& onset, const DifficultySpec& spec, SelectionRoom& room) {
    const int slot = slotOf(onset);
    const auto existing = chosen.find(slot);
    const bool isOneHanded = inSpans(room.busy.oneHanded, slot);

    if (inSpans(room.busy.bothHands, slot)) {
        return false;
    }

    if (existing != chosen.end() && isOneHanded) {
        return false;
    }

    if (existing != chosen.end()) {
        return widenChord(existing->second, onset, spec, room);
    }

    if (hasNeighbourWithin(chosen, slot, gapFor(room, isOneHanded))) {
        return false;
    }

    chosen[slot] = {onset};

    return true;
}

// Each page takes the best of its onsets until its room runs out.
SlotMap chooseSlots(
    const std::vector<GridOnset>& ranked,
    const BusySpans& busy,
    PageQuotas rooms,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const PageTurns turns = pageTurnsOf(grid);
    SelectionRoom room{
        gapSlots(spec, grid),
        busy,
        std::max(gapSlots(spec, grid), oneHandGapSlots(grid)),
        static_cast<int>(std::floor(openRoom(rooms) * spec.chordShare)),
    };
    SlotMap chosen;

    for (const GridOnset& onset : ranked) {
        const int page = pageOfSlot(slotOf(onset), turns);

        if (quotaOf(rooms, page) <= 0) continue;
        if (inSpans(busy.sweeping, slotOf(onset)) && !isHalfBarLine(slotOf(onset), grid)) continue;
        if (!acceptOnset(chosen, onset, spec, room)) continue;

        rooms[page] = quotaOf(rooms, page) - 1;
    }

    return chosen;
}

SlotMap groupBySlot(const std::vector<GridOnset>& onsets) {
    SlotMap bySlot;

    for (const GridOnset& onset : onsets) {
        bySlot[slotOf(onset)].push_back(onset);
    }

    return bySlot;
}

// ── Taps, chords and holds ──────────────────────────────────────────────────

// What building one tap event needs to know about the rest of the section.
struct TapContext {
    const SlotMap& chosen;
    // Every candidate onset at each slot, chosen or not, for what rings there.
    const SlotMap& all;
    std::vector<int> slots;
    // For each slot, the next later slot whose chord needs both hands.
    std::vector<double> nextTwoHandedSlot;
    const DragPlan& drags;
    const SwellPlan& swellHolds;
    const Section& section;
    const DifficultySpec& spec;
    const BeatGrid& grid;
};

bool isTriple(const std::vector<GridOnset>& onsets, double combined, const DifficultySpec& spec) {
    return onsets.size() >= 3 && spec.maxNotesPerTick >= 3 && combined >= TRIPLE_CHORD_STRENGTH;
}

// Chords are reserved for moments where several registers hit together and hard.
int chordSizeFor(const std::vector<GridOnset>& onsets, bool opensSection, const DifficultySpec& spec) {
    if (onsets.size() < 2) {
        return 1;
    }

    double combined = 0;

    for (const GridOnset& onset : onsets) {
        combined += onset.strength;
    }

    if (combined < spec.chordStrength) {
        return 1;
    }

    if (opensSection && isTriple(onsets, combined, spec)) {
        return 3;
    }

    return std::min(2, spec.maxNotesPerTick);
}

std::vector<double> nextTwoHandedSlots(
    const std::vector<int>& slots,
    const SlotMap& chosen,
    const Section& section,
    const DifficultySpec& spec) {
    std::vector<double> next(slots.size());
    double upcoming = NO_SLOT;

    for (size_t index = slots.size(); index-- > 0;) {
        next[index] = upcoming;

        if (chordSizeFor(chosen.at(slots[index]), opensSection(slots[index], section), spec) > 1) {
            upcoming = slots[index];
        }
    }

    return next;
}

const GridOnset& strongestOf(const std::vector<GridOnset>& onsets) {
    const GridOnset* best = &onsets.front();

    for (const GridOnset& onset : onsets) {
        if (onset.strength > best->strength) {
            best = &onset;
        }
    }

    return *best;
}

const GridOnset& longestRinging(const std::vector<GridOnset>& onsets) {
    const GridOnset* best = &onsets.front();

    for (const GridOnset& onset : onsets) {
        if (onset.sustainBeats > best->sustainBeats) {
            best = &onset;
        }
    }

    return *best;
}

NoteEvent tapEvent(int slot, const GridOnset& leader, int chordSize) {
    return NoteEvent{slot, NoteKind::Tap, leader.voice, leader.strength, 0, chordSize, {}, {}, DragReach::Half, false};
}

NoteEvent heldEvent(NoteEvent event, int durationSlots) {
    event.kind = NoteKind::Hold;
    event.durationSlots = durationSlots;

    return event;
}

double slotAfter(const std::vector<int>& slots, size_t index) {
    if (index + 1 >= slots.size()) {
        return NO_SLOT;
    }

    return slots[index + 1];
}

double busySlotAfter(const DragPlan& drags, int slot) {
    const auto next = std::ranges::upper_bound(drags.busySlots, slot);

    if (next == drags.busySlots.end()) {
        return NO_SLOT;
    }

    return *next;
}

double swellStartAfter(const SwellPlan& swellHolds, int slot) {
    const auto next = std::ranges::find_if(swellHolds.spans, [&](const SlotSpan& span) { return span.fromSlot > slot; });

    if (next == swellHolds.spans.end()) {
        return NO_SLOT;
    }

    return next->fromSlot;
}

// One hand is dragging or holding a build-up, so the other has a single finger's worth to play.
bool isOneHanded(const TapContext& context, int slot) {
    return inSpans(context.drags.spans, slot) || inSpans(context.swellHolds.spans, slot);
}

// A hold is only playable when the sound actually rings on and the holding hand
// is not needed before the tail ends, so both conditions gate it.
int holdLengthFor(
    const GridOnset& ringer,
    int slot,
    double nextSlot,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    if (!rings(ringer)) {
        return 0;
    }

    const double longest = std::min({
        ringer.sustainBeats * SLOTS_PER_BEAT,
        MAX_HOLD_BEATS * SLOTS_PER_BEAT,
        nextSlot - slot - holdClearanceSlots(spec, grid),
    });

    return holdSlotsWithin(slot, longest);
}

int holdRoom(const GridOnset& ringer, int slot, double clashSlot, const TapContext& context) {
    const double nextSlot = std::min({clashSlot, busySlotAfter(context.drags, slot), swellStartAfter(context.swellHolds, slot)});

    return holdLengthFor(ringer, slot, nextSlot, context.spec, context.grid);
}

// Every member of the pair rings, so both hands hold and nothing else may come
// before release. Without that much room the pair holds one-handed instead.
std::optional<NoteEvent> heldPair(
    const NoteEvent& tap,
    const GridOnset& ringer,
    double clashSlot,
    const TapContext& context) {
    const int durationSlots = holdRoom(ringer, tap.slot, clashSlot, context);

    if (durationSlots <= 0) {
        return std::nullopt;
    }

    return heldEvent(tap, durationSlots);
}

std::vector<GridOnset> otherVoices(const std::vector<GridOnset>& onsets, Voice voice) {
    std::vector<GridOnset> others;

    std::ranges::copy_if(onsets, std::back_inserter(others), [&](const GridOnset& onset) {
        return onset.voice != voice;
    });

    return others;
}

// Whatever rings longest at the slot holds as a single note, even a sound the
// budget left out; in a chord the other member stays a tap for the free hand.
std::vector<NoteEvent> heldWithCompanion(
    const NoteEvent& tap,
    const std::vector<GridOnset>& onsets,
    double clashSlot,
    const TapContext& context) {
    const GridOnset& ringer = longestRinging(context.all.at(tap.slot));
    const int durationSlots = holdRoom(ringer, tap.slot, clashSlot, context);

    if (durationSlots <= 0) {
        return {tap};
    }

    const NoteEvent hold = heldEvent(tapEvent(tap.slot, ringer, 1), durationSlots);
    const std::vector<GridOnset> others = otherVoices(onsets, ringer.voice);

    if (tap.chordSize == 1 || others.empty()) {
        return {hold};
    }

    return {hold, tapEvent(tap.slot, strongestOf(others), 1)};
}

std::vector<NoteEvent> buildTapEvent(const TapContext& context, size_t index, bool underHold) {
    const int slot = context.slots[index];
    const std::vector<GridOnset>& onsets = context.chosen.at(slot);

    if (underHold || isOneHanded(context, slot)) {
        return {tapEvent(slot, strongestOf(onsets), 1)};
    }

    const int chordSize = chordSizeFor(onsets, opensSection(slot, context.section), context.spec);
    const NoteEvent tap = tapEvent(slot, strongestOf(onsets), chordSize);

    if (chordSize > 2 || !context.spec.allowHolds) {
        return {tap};
    }

    if (chordSize == 2 && std::ranges::all_of(onsets, rings)) {
        const std::optional<NoteEvent> pair = heldPair(tap, longestRinging(onsets), slotAfter(context.slots, index), context);

        if (pair) {
            return {*pair};
        }
    }

    return heldWithCompanion(tap, onsets, context.nextTwoHandedSlot[index], context);
}

std::vector<int> slotsOf(const SlotMap& chosen) {
    std::vector<int> slots;

    for (const auto& [slot, onsets] : chosen) {
        slots.push_back(slot);
    }

    return slots;
}

// A single hold leaves the other hand free, so single taps carry on under it;
// those taps can neither chord nor hold themselves.
std::vector<NoteEvent> buildTapEvents(
    const SlotMap& chosen,
    const SlotMap& all,
    const DragPlan& drags,
    const SwellPlan& swellHolds,
    const Section& section,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const std::vector<int> slots = slotsOf(chosen);
    const TapContext context{
        chosen, all, slots, nextTwoHandedSlots(slots, chosen, section, spec), drags, swellHolds, section, spec, grid,
    };
    std::vector<NoteEvent> events;
    double heldUntilSlot = -std::numeric_limits<double>::infinity();

    for (size_t index = 0; index < slots.size(); index++) {
        for (const NoteEvent& event : buildTapEvent(context, index, slots[index] <= heldUntilSlot)) {
            heldUntilSlot = std::max(heldUntilSlot, static_cast<double>(event.slot + event.durationSlots));
            events.push_back(event);
        }
    }

    return events;
}

std::set<int> longestHoldSlots(const std::vector<NoteEvent>& events, int allowance) {
    std::vector<NoteEvent> holds;

    std::ranges::copy_if(events, std::back_inserter(holds), [](const NoteEvent& event) {
        return event.kind == NoteKind::Hold;
    });
    std::ranges::stable_sort(holds, [](const NoteEvent& first, const NoteEvent& second) {
        return first.durationSlots > second.durationSlots;
    });

    std::set<int> kept;
    int remaining = allowance;

    for (const NoteEvent& hold : holds) {
        if (hold.chordSize > remaining) {
            continue;
        }

        kept.insert(hold.slot);
        remaining -= hold.chordSize;
    }

    return kept;
}

// A hold split off a chord rejoins the tap beside it as the chord it was, so
// the pair is laid out mirrored rather than as two loose singles.
NoteEvent demotedHold(NoteEvent hold, const std::vector<NoteEvent>& events) {
    const auto companions = std::ranges::count_if(events, [&](const NoteEvent& other) {
        return other.slot == hold.slot && other.kind != NoteKind::Hold;
    });

    hold.kind = NoteKind::Tap;
    hold.durationSlots = 0;
    hold.chordSize += static_cast<int>(companions);

    return hold;
}

// Plenty of music sustains, so a chart that holds every ringing note comes out
// as a wall of them. Holds are an accent: only the longest few in a section
// survive, counted per note so a held pair costs two, and the rest go back to
// being taps.
std::vector<NoteEvent> limitHolds(const std::vector<NoteEvent>& events, const DifficultySpec& spec) {
    const int allowance = static_cast<int>(std::floor(static_cast<double>(events.size()) * spec.holdShare));
    const std::set<int> kept = longestHoldSlots(events, allowance);
    std::set<int> demoted;

    for (const NoteEvent& event : events) {
        if (event.kind == NoteKind::Hold && !kept.contains(event.slot)) {
            demoted.insert(event.slot);
        }
    }

    std::vector<NoteEvent> limited;

    for (const NoteEvent& event : events) {
        if (!demoted.contains(event.slot)) {
            limited.push_back(event);
            continue;
        }

        if (event.kind == NoteKind::Hold) {
            limited.push_back(demotedHold(event, events));
        }
    }

    return limited;
}

// Build-up holds and drags are planned first, since each claims a hand for a
// stretch; taps then fill each page's quota from what is left, including drum
// hits under them, which the other hand plays.
SectionEvents selectSectionEvents(
    const std::vector<GridOnset>& quantized,
    const std::vector<Swell>& swells,
    const std::vector<double>& loudness,
    const Section& section,
    bool isBridge,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    const std::vector<GridOnset> candidates = candidatesFor(quantized, section, spec);
    const SwellPlan swellHolds = planSwellHolds(swells, section, spec, grid);
    const SectionDynamics dynamics{loudness, pageQuotas(section, loudness, swellHolds.spans, spec, grid), isBridge};
    const DragPlan drags = planDrags(candidates, swellHolds, section, dynamics, spec, grid);
    std::vector<GridOnset> tapCandidates;

    std::ranges::copy_if(candidates, std::back_inserter(tapCandidates), [&](const GridOnset& onset) {
        return !drags.claimed.contains(onsetKey(onset));
    });

    BusySpans busy{drags.spans, drags.handsFullSpans, drags.sweepingSpans};

    busy.oneHanded.insert(busy.oneHanded.end(), swellHolds.spans.begin(), swellHolds.spans.end());

    const std::vector<GridOnset> ranked = coverHalfBarsFirst(rankByPriority(tapCandidates), grid);
    const PageQuotas rooms = pageRooms(dynamics.quotas, drags, swellHolds, grid);
    const SlotMap chosen = chooseSlots(ranked, busy, rooms, spec, grid);
    const SlotMap all = groupBySlot(tapCandidates);
    const std::vector<NoteEvent> taps =
        limitHolds(buildTapEvents(chosen, all, drags, swellHolds, section, spec, grid), spec);
    std::vector<NoteEvent> events = drags.events;

    events.insert(events.end(), taps.begin(), taps.end());
    std::ranges::stable_sort(events, byPlayOrder);

    return SectionEvents{section, swellHolds.events, events};
}

// A quiet section with louder music both before and after it, unlike an intro or an outro.
bool isBridge(const std::vector<Section>& sections, size_t index, const std::vector<double>& loudness) {
    if (!isCalm(sections[index], loudness)) {
        return false;
    }

    const auto isLoud = [&](const Section& section) { return !isCalm(section, loudness); };
    const auto at = sections.begin() + static_cast<std::ptrdiff_t>(index);

    return std::any_of(sections.begin(), at, isLoud) && std::any_of(at + 1, sections.end(), isLoud);
}

}  // namespace

std::vector<SectionEvents> selectEvents(
    const std::vector<GridOnset>& quantized,
    const std::vector<Swell>& swells,
    const std::vector<double>& loudness,
    const std::vector<Section>& sections,
    const DifficultySpec& spec,
    const BeatGrid& grid) {
    std::vector<SectionEvents> result;

    for (size_t index = 0; index < sections.size(); index++) {
        const bool bridge = isBridge(sections, index, loudness);

        result.push_back(selectSectionEvents(quantized, swells, loudness, sections[index], bridge, spec, grid));
    }

    return result;
}

bool isCalm(const Section& section, const std::vector<double>& loudness) {
    double total = 0;

    for (int beat = section.startBeat; beat < section.endBeat; beat++) {
        total += loudnessAt(loudness, beat);
    }

    return total / (section.endBeat - section.startBeat) < CALM_SECTION_LOUDNESS;
}

int holdSlotsWithin(int slot, double longestSlots) {
    const double endSlot = std::floor((slot + longestSlots) / HOLD_END_GRID_SLOTS) * HOLD_END_GRID_SLOTS;
    const double durationSlots = endSlot - slot;

    if (durationSlots < MIN_HOLD_BEATS * SLOTS_PER_BEAT) {
        return 0;
    }

    return static_cast<int>(durationSlots);
}

double holdClearanceSlots(const DifficultySpec& spec, const BeatGrid& grid) {
    const double releaseSec = std::max(HOLD_RELEASE_SEC, spec.minNoteIntervalSec);

    return (releaseSec / grid.beatPeriodSec) * SLOTS_PER_BEAT;
}

}  // namespace synapse
