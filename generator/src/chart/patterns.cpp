#include "chart/patterns.hpp"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <optional>
#include <utility>

#include "chart/pageGeometry.hpp"
#include "chart/select.hpp"

namespace synapse {

namespace {

// Notes closer than this in time form a chord.
constexpr double CHORD_TOLERANCE_SEC = 0.01;
// The narrowest chord: each note this far from the centre.
constexpr double MIN_CHORD_HALF_WIDTH = 0.15;

// A run is at least this many notes, each this many grid slots or fewer apart (a quarter
// note). Runs of eighths or faster are fast runs.
constexpr int MIN_RUN_NOTES = 3;
constexpr int MAX_RUN_GAP_SLOTS = SLOTS_PER_BEAT;
constexpr int MAX_FAST_RUN_GAP_SLOTS = SLOTS_PER_BEAT / 2;
// A run whose model positions turn back more often than this becomes a zigzag, otherwise a sweep.
constexpr int MAX_SWEEP_TURNS = 1;
// Notes closer than about a beat must sit this far apart sideways not to overlap on
// screen (the layout's note width, in the model's x range), so a sweep steps at
// least this far and turns back at the edge.
constexpr double MIN_SWEEP_STEP = 0.25;
// Slower runs leave room above and below each note, so they climb as stairs in smaller steps.
constexpr double MIN_STAIR_STEP = 0.12;
// The narrowest zigzag, between its two columns.
constexpr double MIN_ZIGZAG_WIDTH = 0.3;
// A zigzag of at least this many notes whose model swing grows (or shrinks) by this factor from
// its first half to its second becomes a spiral: alternating about the centre with a swing
// widening (or narrowing) evenly between these half widths.
constexpr size_t MIN_SPIRAL_NOTES = 5;
constexpr double SPIRAL_SWING_RATIO = 1.3;
constexpr double MIN_SPIRAL_HALF_WIDTH = MIN_ZIGZAG_WIDTH / 2;
constexpr double MAX_SPIRAL_HALF_WIDTH = 0.45;

// An answering note mirrors the calling note nearest in page time, if it is this close.
constexpr double MAX_ANSWER_OFFSET_BEATS = 0.5;

struct PageRange {
    long page;
    size_t begin;
    size_t end;
};

double pageSec(const BeatGrid& grid) {
    return grid.beatPeriodSec * BEATS_PER_PAGE;
}

long slotOf(double timeSec, const BeatGrid& grid) {
    return std::lround((timeSec - grid.firstBeatSec) / grid.beatPeriodSec * SLOTS_PER_BEAT);
}

// By the slot a note snaps to, so a note a hair before a page line still counts as on it.
long pageOf(double timeSec, const BeatGrid& grid) {
    const long slot = slotOf(timeSec, grid);
    const long page = slot / SLOTS_PER_PAGE;
    if (slot < 0 && slot % SLOTS_PER_PAGE != 0) {
        return page - 1;
    }
    return page;
}

double timeInPage(double timeSec, const BeatGrid& grid) {
    return timeSec - grid.firstBeatSec - static_cast<double>(pageOf(timeSec, grid)) * pageSec(grid);
}

bool isAnsweringPage(long page) {
    return ((page % 2) + 2) % 2 == 1;
}

// Moves a note sideways to `x`, its chain path along with it.
void moveTo(ModelNote& note, double x) {
    const double clamped = std::clamp(x, 0.0, 1.0);
    const double shift = clamped - note.x;

    note.x = clamped;
    for (double& pathX : note.pathX) {
        pathX = std::clamp(pathX + shift, 0.0, 1.0);
    }
}

std::vector<PageRange> pageRanges(const std::vector<ModelNote>& notes, const BeatGrid& grid) {
    std::vector<PageRange> ranges;

    for (size_t index = 0; index < notes.size(); index++) {
        const long page = pageOf(notes[index].timeSec, grid);
        if (ranges.empty() || ranges.back().page != page) {
            ranges.push_back(PageRange{.page = page, .begin = index, .end = index});
        }
        ranges.back().end = index + 1;
    }

    return ranges;
}

// ── Chords ──────────────────────────────────────────────────────────────────

// -1 for the note left of the other, +1 for the one right of it.
double sideOf(double x, double otherX) {
    if (x <= otherX) {
        return -1;
    }
    return 1;
}

void centreChord(ModelNote& first, ModelNote& second) {
    const double halfWidth = std::max(std::abs(second.x - first.x) / 2, MIN_CHORD_HALF_WIDTH);
    const double firstSide = sideOf(first.x, second.x);

    moveTo(first, 0.5 + firstSide * halfWidth);
    moveTo(second, 0.5 - firstSide * halfWidth);
}

bool isTwoNoteChord(const std::vector<ModelNote>& notes, size_t index, size_t end) {
    if (index + 1 >= end || std::abs(notes[index + 1].timeSec - notes[index].timeSec) > CHORD_TOLERANCE_SEC) {
        return false;
    }
    const bool thirdJoins = index + 2 < end && std::abs(notes[index + 2].timeSec - notes[index].timeSec) <= CHORD_TOLERANCE_SEC;
    const bool secondOfLarger = index > 0 && std::abs(notes[index].timeSec - notes[index - 1].timeSec) <= CHORD_TOLERANCE_SEC;
    return !thirdJoins && !secondOfLarger;
}

void centreChords(std::vector<ModelNote>& notes, const PageRange& range) {
    for (size_t index = range.begin; index < range.end; index++) {
        if (isTwoNoteChord(notes, index, range.end)) centreChord(notes[index], notes[index + 1]);
    }
}

// ── Runs ────────────────────────────────────────────────────────────────────

bool isInChord(const std::vector<ModelNote>& notes, size_t index) {
    const bool withPrevious = index > 0 && std::abs(notes[index].timeSec - notes[index - 1].timeSec) <= CHORD_TOLERANCE_SEC;
    const bool withNext = index + 1 < notes.size() && std::abs(notes[index + 1].timeSec - notes[index].timeSec) <= CHORD_TOLERANCE_SEC;
    return withPrevious || withNext;
}

bool isRunNote(const std::vector<ModelNote>& notes, size_t index) {
    const NoteType type = notes[index].type;
    return (type == NoteType::Tap || type == NoteType::Flick) && !isInChord(notes, index);
}

// Whether notes[index] continues the run that ends at notes[index - 1] with `gapSlots` between its notes.
bool continuesRun(const std::vector<ModelNote>& notes, size_t index, long gapSlots, const BeatGrid& grid) {
    if (!isRunNote(notes, index)) {
        return false;
    }
    const long gap = slotOf(notes[index].timeSec, grid) - slotOf(notes[index - 1].timeSec, grid);
    return gap == gapSlots;
}

// The end of the run starting at `begin`; `begin + 1` when no run starts there.
size_t runEnd(const std::vector<ModelNote>& notes, size_t begin, size_t end, const BeatGrid& grid) {
    if (begin + 1 >= end || !isRunNote(notes, begin)) {
        return begin + 1;
    }
    const long gapSlots = slotOf(notes[begin + 1].timeSec, grid) - slotOf(notes[begin].timeSec, grid);
    if (gapSlots <= 0 || gapSlots > MAX_RUN_GAP_SLOTS) {
        return begin + 1;
    }

    size_t index = begin + 1;
    while (index < end && continuesRun(notes, index, gapSlots, grid)) {
        index++;
    }
    return index;
}

int turnCount(const std::vector<ModelNote>& notes, size_t begin, size_t end) {
    int turns = 0;
    double previousStep = 0;

    for (size_t index = begin + 1; index < end; index++) {
        const double step = notes[index].x - notes[index - 1].x;
        if (step * previousStep < 0) turns++;
        if (step != 0) previousStep = step;
    }

    return turns;
}

// Evenly from the run's first note towards its last, at least `minStep` apart, turning back
// where a step would leave the playfield.
void sweep(std::vector<ModelNote>& notes, size_t begin, size_t end, double minStep) {
    const double travel = notes[end - 1].x - notes[begin].x;
    const double step = std::max(std::abs(travel) / static_cast<double>(end - begin - 1), minStep);
    double direction = sideOf(notes[begin].x, notes[end - 1].x) * -1;
    double x = notes[begin].x;

    for (size_t index = begin + 1; index < end; index++) {
        if (x + direction * step < 0 || x + direction * step > 1) direction = -direction;
        x += direction * step;
        moveTo(notes[index], x);
    }
}

double meanX(const std::vector<ModelNote>& notes, size_t begin, size_t end, size_t parity) {
    double sum = 0;
    int count = 0;

    for (size_t index = begin + parity; index < end; index += 2) {
        sum += notes[index].x;
        count++;
    }

    return sum / count;
}

void zigzag(std::vector<ModelNote>& notes, size_t begin, size_t end) {
    const double evenX = meanX(notes, begin, end, 0);
    const double oddX = meanX(notes, begin, end, 1);
    const double middle = std::clamp((evenX + oddX) / 2, MIN_ZIGZAG_WIDTH / 2, 1 - MIN_ZIGZAG_WIDTH / 2);
    const double halfWidth = std::max(std::abs(oddX - evenX), MIN_ZIGZAG_WIDTH) / 2;
    const double evenSide = sideOf(evenX, oddX);

    for (size_t index = begin; index < end; index += 2) {
        moveTo(notes[index], middle + evenSide * halfWidth);
    }
    for (size_t index = begin + 1; index < end; index += 2) {
        moveTo(notes[index], middle - evenSide * halfWidth);
    }
}

// Alternating sides of the centre with the swing changing evenly from `fromHalfWidth` to `toHalfWidth`.
void spiral(std::vector<ModelNote>& notes, size_t begin, size_t end, double fromHalfWidth, double toHalfWidth) {
    const double count = static_cast<double>(end - begin - 1);
    double side = sideOf(notes[begin].x, 0.5);

    for (size_t index = begin; index < end; index++) {
        const double progress = static_cast<double>(index - begin) / count;
        moveTo(notes[index], 0.5 + side * (fromHalfWidth + (toHalfWidth - fromHalfWidth) * progress));
        side = -side;
    }
}

double meanSwing(const std::vector<ModelNote>& notes, size_t begin, size_t end) {
    double sum = 0;

    for (size_t index = begin; index < end; index++) {
        sum += std::abs(notes[index].x - 0.5);
    }

    return sum / static_cast<double>(end - begin);
}

// A run that turns back and forth: a spiral if its swing clearly widens or narrows, else a zigzag.
void shapeWindingRun(std::vector<ModelNote>& notes, size_t begin, size_t end) {
    if (end - begin < MIN_SPIRAL_NOTES) {
        zigzag(notes, begin, end);
        return;
    }
    const size_t middle = begin + (end - begin) / 2;
    const double openingSwing = meanSwing(notes, begin, middle);
    const double closingSwing = meanSwing(notes, middle, end);

    if (closingSwing > openingSwing * SPIRAL_SWING_RATIO) {
        spiral(notes, begin, end, MIN_SPIRAL_HALF_WIDTH, MAX_SPIRAL_HALF_WIDTH);
        return;
    }
    if (openingSwing > closingSwing * SPIRAL_SWING_RATIO) {
        spiral(notes, begin, end, MAX_SPIRAL_HALF_WIDTH, MIN_SPIRAL_HALF_WIDTH);
        return;
    }
    zigzag(notes, begin, end);
}

double minStepFor(long gapSlots) {
    if (gapSlots <= MAX_FAST_RUN_GAP_SLOTS) {
        return MIN_SWEEP_STEP;
    }
    return MIN_STAIR_STEP;
}

void shapeRun(std::vector<ModelNote>& notes, size_t begin, size_t end, const BeatGrid& grid) {
    if (turnCount(notes, begin, end) > MAX_SWEEP_TURNS) {
        shapeWindingRun(notes, begin, end);
        return;
    }
    const long gapSlots = slotOf(notes[begin + 1].timeSec, grid) - slotOf(notes[begin].timeSec, grid);
    sweep(notes, begin, end, minStepFor(gapSlots));
}

void joinRun(std::vector<PatternLink>& links, size_t begin, size_t end) {
    for (size_t index = begin + 1; index < end; index++) {
        links[index].joinsPrevious = true;
    }
}

void shapeRuns(PatternedNotes& patterned, const PageRange& range, const BeatGrid& grid) {
    size_t index = range.begin;

    while (index < range.end) {
        const size_t begin = index;
        index = runEnd(patterned.notes, begin, range.end, grid);
        if (index - begin < MIN_RUN_NOTES) continue;
        shapeRun(patterned.notes, begin, index, grid);
        joinRun(patterned.links, begin, index);
    }
}

// ── Answers ─────────────────────────────────────────────────────────────────

// The unclaimed calling note nearest to `pageTimeSec` in page time, if any is close enough; of
// equally near ones the first, so the notes of a chord are claimed in order.
std::optional<size_t> nearestFreeCall(const std::vector<ModelNote>& notes, const PageRange& call, const std::vector<bool>& claimed, double pageTimeSec, const BeatGrid& grid) {
    std::optional<size_t> nearest;
    double nearestOffset = MAX_ANSWER_OFFSET_BEATS * grid.beatPeriodSec;

    for (size_t index = call.begin; index < call.end; index++) {
        const double offset = std::abs(timeInPage(notes[index].timeSec, grid) - pageTimeSec);
        if (!claimed[index - call.begin] && offset < nearestOffset) {
            nearest = index;
            nearestOffset = offset;
        }
    }

    return nearest;
}

// Whether the answering note at `index` continues the mirror image of the run its predecessor is in.
bool continuesMirroredRun(const std::vector<PatternLink>& links, size_t index, size_t partner) {
    const std::optional<size_t> previousPartner = links[index - 1].mirroredNote;
    return previousPartner.has_value() && previousPartner.value() + 1 == partner && links[partner].joinsPrevious;
}

// Each answering note mirrors its own calling note; one that finds none free keeps its place, so
// a busier answer never stacks several notes on one mirrored spot.
void answerWithMirror(PatternedNotes& patterned, const PageRange& call, const PageRange& answer, const BeatGrid& grid) {
    std::vector<ModelNote>& notes = patterned.notes;
    std::vector<bool> claimed(call.end - call.begin, false);

    for (size_t index = answer.begin; index < answer.end; index++) {
        const std::optional<size_t> partner = nearestFreeCall(notes, call, claimed, timeInPage(notes[index].timeSec, grid), grid);
        if (!partner.has_value()) continue;
        claimed[partner.value() - call.begin] = true;
        moveTo(notes[index], 1 - notes[partner.value()].x);
        patterned.links[index].joinsPrevious = continuesMirroredRun(patterned.links, index, partner.value());
        patterned.links[index].mirroredNote = partner;
    }
}

}  // namespace

PatternedNotes withPatternedPlacement(std::vector<ModelNote> notes, const BeatGrid& grid) {
    const std::vector<PageRange> ranges = pageRanges(notes, grid);
    const size_t noteCount = notes.size();
    PatternedNotes patterned = {.notes = std::move(notes), .links = std::vector<PatternLink>(noteCount)};

    for (size_t rangeIndex = 0; rangeIndex < ranges.size(); rangeIndex++) {
        const PageRange& range = ranges[rangeIndex];
        const bool answersPrevious = rangeIndex > 0 && isAnsweringPage(range.page) && ranges[rangeIndex - 1].page == range.page - 1;

        if (answersPrevious) {
            answerWithMirror(patterned, ranges[rangeIndex - 1], range, grid);
            continue;
        }
        shapeRuns(patterned, range, grid);
        centreChords(patterned.notes, range);
    }

    return patterned;
}

}  // namespace synapse
