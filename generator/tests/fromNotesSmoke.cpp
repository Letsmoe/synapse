// Release builds define NDEBUG, which would turn every assert below into nothing.
#undef NDEBUG

#include <cassert>
#include <cmath>
#include <cstddef>
#include <vector>

#include "synapse/generator_c.h"

namespace {

constexpr double SONG_SECONDS = 60;

struct NoteSpec {
    double timeSec;
    int32_t type;
    double x;
    double durationSec;
};

double secondsPerTick(const SynapseChart& chart) {
    return 60.0 / (chart.bpm * chart.time_base);
}

double startSecOf(const SynapseChart& chart, const SynapseNote& note) {
    if (note.node_count > 0) {
        return note.nodes[0].tick * secondsPerTick(chart);
    }

    return note.tick * secondsPerTick(chart);
}

SynapseChart* buildChart(const std::vector<SynapseModelNote>& notes) {
    SynapseChart* chart = nullptr;
    const SynapseStatus status = synapse_build_chart_from_notes(notes.data(), notes.size(), SONG_SECONDS, &chart);

    assert(status == SYNAPSE_STATUS_OK);
    assert(chart != nullptr);
    return chart;
}

SynapseModelNote modelNote(double timeSec, int32_t type, double x) {
    return SynapseModelNote{.time_sec = timeSec, .type = type, .x = x, .duration_sec = 0, .path_x = nullptr, .path_count = 0};
}

// Quarter notes at `bpm` from `downbeatSec` at `beatXs`, with a second, chorded note
// on every bar's first beat so the bar phase is unambiguous, and a little timing jitter.
std::vector<SynapseModelNote> barPatternAt(double bpm, double downbeatSec, int bars, const double (&beatXs)[4]) {
    const double beatSec = 60.0 / bpm;
    const double jitterSec[] = {0.006, -0.004, 0.0, -0.007};
    std::vector<SynapseModelNote> notes;

    for (int bar = 0; bar < bars; bar++) {
        const double barStartSec = downbeatSec + bar * 4 * beatSec;
        notes.push_back(modelNote(barStartSec, SYNAPSE_NOTE_TAP, 0.15));

        for (int beat = 0; beat < 4; beat++) {
            notes.push_back(modelNote(barStartSec + beat * beatSec + jitterSec[beat], SYNAPSE_NOTE_TAP, beatXs[beat]));
        }
    }

    return notes;
}

std::vector<SynapseModelNote> barPattern(double bpm, double downbeatSec, int bars) {
    return barPatternAt(bpm, downbeatSec, bars, {0.2, 0.4, 0.6, 0.8});
}

void expectTempoAndPagesFollowTheNotes() {
    SynapseChart* chart = buildChart(barPattern(150, 0.5, 24));

    assert(std::abs(chart->bpm - 150) < 0.1);

    const SynapsePage& leadIn = chart->pages[0];
    const SynapsePage& firstRegular = chart->pages[1];
    assert(leadIn.scan_line_direction == 1);
    assert(firstRegular.scan_line_direction == -1);
    assert(std::abs(firstRegular.start_tick * secondsPerTick(*chart) - 0.5) < 0.01);

    synapse_chart_free(chart);
}

void expectFastSongsFoldIntoReadablePages() {
    SynapseChart* chart = buildChart(barPattern(200, 0.3, 32));

    assert(std::abs(chart->bpm - 100) < 0.1);

    synapse_chart_free(chart);
}

// Snapped notes sit a whole number of grid slots (1/12 beat, 40 ticks) after the
// first regular page, and stay within the snap tolerance of where they were placed.
void expectNearGridNotesSnapOntoIt() {
    const std::vector<SynapseModelNote> placed = barPattern(120, 1.0, 16);
    SynapseChart* chart = buildChart(placed);
    const int32_t firstBeatTick = chart->pages[1].start_tick;
    const int32_t ticksPerSlot = chart->time_base / 12;

    for (int32_t index = 0; index < chart->note_count; index++) {
        const SynapseNote& note = chart->notes[index];
        assert((note.tick - firstBeatTick) % ticksPerSlot == 0);
    }

    for (const SynapseModelNote& note : placed) {
        bool kept = false;
        for (int32_t index = 0; index < chart->note_count; index++) {
            kept = kept || std::abs(startSecOf(*chart, chart->notes[index]) - note.time_sec) <= 0.025;
        }
        assert(kept);
    }

    synapse_chart_free(chart);
}

void expectChainsFlicksAndHoldsSurvive() {
    std::vector<SynapseModelNote> notes = barPattern(128, 0.4, 16);
    const double path[] = {0.1, 0.5, 0.9};
    notes.push_back(SynapseModelNote{.time_sec = 20.0, .type = SYNAPSE_NOTE_CHAIN, .x = 0.1, .duration_sec = 0.9, .path_x = path, .path_count = 3});
    notes.push_back(modelNote(24.0, SYNAPSE_NOTE_FLICK, 0.5));
    notes.push_back(SynapseModelNote{.time_sec = 28.0, .type = SYNAPSE_NOTE_HOLD, .x = 0.5, .duration_sec = 0.6, .path_x = nullptr, .path_count = 0});

    SynapseChart* chart = buildChart(notes);
    bool sawChain = false;
    bool sawFlick = false;
    bool sawHold = false;

    for (int32_t index = 0; index < chart->note_count; index++) {
        const SynapseNote& note = chart->notes[index];
        if (note.type == SYNAPSE_NOTE_CHAIN) {
            sawChain = true;
            assert(note.node_count >= 3);
            assert(note.nodes[0].x < note.nodes[note.node_count - 1].x);
            assert(note.nodes[0].tick < note.nodes[note.node_count - 1].tick);
        }
        sawFlick = sawFlick || note.type == SYNAPSE_NOTE_FLICK;
        sawHold = sawHold || (note.type == SYNAPSE_NOTE_HOLD && note.duration > 0);
    }

    assert(sawChain && sawFlick && sawHold);
    synapse_chart_free(chart);
}

// At 128 bpm a beat lasts 0.47 s: a quarter-second hold is a tap, a one-beat hold stays a hold.
void expectHoldsShorterThanABeatBecomeTaps() {
    std::vector<SynapseModelNote> notes = barPattern(128, 0.4, 16);
    notes.push_back(SynapseModelNote{.time_sec = 20.0, .type = SYNAPSE_NOTE_HOLD, .x = 0.5, .duration_sec = 0.25, .path_x = nullptr, .path_count = 0});
    notes.push_back(SynapseModelNote{.time_sec = 24.0, .type = SYNAPSE_NOTE_HOLD, .x = 0.5, .duration_sec = 0.45, .path_x = nullptr, .path_count = 0});

    SynapseChart* chart = buildChart(notes);
    int32_t shortHoldType = -1;
    int32_t beatHoldType = -1;

    for (int32_t index = 0; index < chart->note_count; index++) {
        const SynapseNote& note = chart->notes[index];
        if (std::abs(startSecOf(*chart, note) - 20.0) < 0.03) shortHoldType = note.type;
        if (std::abs(startSecOf(*chart, note) - 24.0) < 0.03) beatHoldType = note.type;
    }

    assert(shortHoldType == SYNAPSE_NOTE_TAP);
    assert(beatHoldType == SYNAPSE_NOTE_HOLD);
    synapse_chart_free(chart);
}

std::vector<double> xsNear(const SynapseChart& chart, double timeSec) {
    std::vector<double> xs;
    for (int32_t index = 0; index < chart.note_count; index++) {
        if (std::abs(startSecOf(chart, chart.notes[index]) - timeSec) < 0.02) xs.push_back(chart.notes[index].x);
    }
    return xs;
}

// At 120 bpm from 1 s a page is one 2 s bar; bars pair up, and the second of a pair
// places each beat at the mirror image of the first's. The positions keep clear of
// the bar's chord and of the page turn, so no note is nudged aside.
void expectAnsweringPagesMirrorTheirCall() {
    SynapseChart* chart = buildChart(barPatternAt(120, 1.0, 16, {0.2, 0.1, 0.45, 0.6}));

    for (int bar = 0; bar < 16; bar += 2) {
        for (int beat = 1; beat < 4; beat++) {
            const double callSec = 1.0 + bar * 2.0 + beat * 0.5;
            const std::vector<double> call = xsNear(*chart, callSec);
            const std::vector<double> answer = xsNear(*chart, callSec + 2.0);
            assert(call.size() == 1 && answer.size() == 1);
            assert(std::abs(call[0] + answer[0] - 1) < 0.01);
        }
    }

    synapse_chart_free(chart);
}

void expectTwoNoteChordsSitSymmetric() {
    SynapseChart* chart = buildChart(barPattern(120, 1.0, 16));
    const std::vector<double> chord = xsNear(*chart, 1.0);

    assert(chord.size() == 2);
    assert(std::abs(chord[0] + chord[1] - 1) < 0.01);
    synapse_chart_free(chart);
}

// The chart x of a run of `count` taps every `stepSec` from 9 s at `runXs`, on the
// 120 bpm bar pattern. The bar before the run is empty: at a page turn the scan line
// reverses, and notes either side of it would be nudged apart.
std::vector<double> chartedRun(double stepSec, int count, const double* runXs) {
    std::vector<SynapseModelNote> notes;
    for (const SynapseModelNote& note : barPattern(120, 1.0, 16)) {
        if (note.time_sec < 7.0 || note.time_sec >= 11.0) notes.push_back(note);
    }
    for (int step = 0; step < count; step++) {
        notes.push_back(modelNote(9.0 + step * stepSec, SYNAPSE_NOTE_TAP, runXs[step]));
    }

    SynapseChart* chart = buildChart(notes);
    std::vector<double> charted;
    for (int step = 0; step < count; step++) {
        const std::vector<double> xs = xsNear(*chart, 9.0 + step * stepSec);
        assert(xs.size() == 1);
        charted.push_back(xs[0]);
    }
    synapse_chart_free(chart);
    return charted;
}

// Every step of `xs` is `firstStep` long, in either direction.
void assertEvenSteps(const std::vector<double>& xs, double firstStep) {
    for (size_t step = 1; step + 1 < xs.size(); step++) {
        assert(std::abs(std::abs(xs[step + 1] - xs[step]) - std::abs(firstStep)) < 0.01);
    }
}

// Eighths wandering leftwards become an even sweep, stepping wide enough for notes
// this close and turning back at the edge.
void expectFastRunsBecomeSweeps() {
    const double wanderingXs[] = {0.9, 0.78, 0.73, 0.59, 0.55, 0.4, 0.38, 0.2};
    const std::vector<double> run = chartedRun(0.25, 8, wanderingXs);

    assert(run[1] - run[0] < -0.2);
    assertEvenSteps(run, run[1] - run[0]);
}

// Quarter notes wandering rightwards climb as stairs, in steps smaller than a fast
// run needs but still even.
void expectSlowRunsBecomeStairs() {
    const double wanderingXs[] = {0.3, 0.38, 0.41, 0.62};
    const std::vector<double> run = chartedRun(0.5, 4, wanderingXs);

    assert(run[1] - run[0] > 0.09 && run[1] - run[0] < 0.2);
    assertEvenSteps(run, run[1] - run[0]);
}

// Eighths swinging ever wider about the centre become a spiral: alternating sides,
// each further out than the last.
void expectWideningZigzagsBecomeSpirals() {
    const double wideningXs[] = {0.45, 0.55, 0.4, 0.62, 0.3, 0.7, 0.2, 0.85};
    const std::vector<double> run = chartedRun(0.25, 8, wideningXs);

    for (size_t step = 1; step < run.size(); step++) {
        assert((run[step] - 0.5) * (run[step - 1] - 0.5) < 0);
        assert(std::abs(run[step] - 0.5) > std::abs(run[step - 1] - 0.5));
    }
}

// The bar pattern at 120 bpm with quarter-note stairs in the bar from 9 s and again in
// the answering bar from 11 s. A note just before the page turn at 9 s sits where the
// first stair wants to be.
SynapseChart* chartWithBlockedStairs() {
    const double stairXs[] = {0.3, 0.38, 0.41, 0.62};
    std::vector<SynapseModelNote> notes;

    for (const SynapseModelNote& note : barPattern(120, 1.0, 16)) {
        if (note.time_sec < 8.9 || note.time_sec >= 12.9) notes.push_back(note);
    }
    notes.push_back(modelNote(8.75, SYNAPSE_NOTE_TAP, 0.3));
    for (int step = 0; step < 4; step++) {
        notes.push_back(modelNote(9.0 + step * 0.5, SYNAPSE_NOTE_TAP, stairXs[step]));
        notes.push_back(modelNote(11.0 + step * 0.5, SYNAPSE_NOTE_TAP, stairXs[step]));
    }

    return buildChart(notes);
}

std::vector<double> quarterNoteXs(const SynapseChart& chart, double barStartSec) {
    std::vector<double> positions;

    for (int beat = 0; beat < 4; beat++) {
        const std::vector<double> xs = xsNear(chart, barStartSec + beat * 0.5);
        assert(xs.size() == 1);
        positions.push_back(xs[0]);
    }

    return positions;
}

void expectBlockedRunsMoveAsOne() {
    SynapseChart* chart = chartWithBlockedStairs();
    const std::vector<double> blocker = xsNear(*chart, 8.75);
    const std::vector<double> stairs = quarterNoteXs(*chart, 9.0);

    assert(blocker.size() == 1);
    assert(std::abs(stairs[0] - blocker[0]) > 0.15);
    assert(std::abs(stairs[1] - stairs[0]) > 0.05);
    for (size_t step = 1; step < stairs.size(); step++) {
        assert(std::abs((stairs[step] - stairs[step - 1]) - (stairs[1] - stairs[0])) < 0.01);
    }

    synapse_chart_free(chart);
}

void expectAnswersMirrorWhereTheCallEndedUp() {
    SynapseChart* chart = chartWithBlockedStairs();
    const std::vector<double> call = quarterNoteXs(*chart, 9.0);
    const std::vector<double> answer = quarterNoteXs(*chart, 11.0);

    for (size_t beat = 0; beat < call.size(); beat++) {
        assert(std::abs(call[beat] + answer[beat] - 1) < 0.01);
    }

    synapse_chart_free(chart);
}

void expectOverlappingNotesMoveApart() {
    std::vector<SynapseModelNote> notes = barPattern(128, 0.4, 16);
    notes.push_back(modelNote(30.0, SYNAPSE_NOTE_TAP, 0.5));
    notes.push_back(modelNote(30.0, SYNAPSE_NOTE_TAP, 0.5));

    SynapseChart* chart = buildChart(notes);
    std::vector<double> xsAtThirty;

    for (int32_t index = 0; index < chart->note_count; index++) {
        if (std::abs(startSecOf(*chart, chart->notes[index]) - 30.0) < 0.03) {
            xsAtThirty.push_back(chart->notes[index].x);
        }
    }

    assert(xsAtThirty.size() == 2);
    assert(std::abs(xsAtThirty[0] - xsAtThirty[1]) >= 0.19);
    synapse_chart_free(chart);
}

void expectFewNotesFallBackToDefaultGrid() {
    SynapseChart* chart = buildChart({modelNote(1.0, SYNAPSE_NOTE_TAP, 0.5)});

    assert(chart->bpm == 120);
    assert(chart->note_count == 1);
    synapse_chart_free(chart);

    SynapseChart* empty = nullptr;
    assert(synapse_build_chart_from_notes(nullptr, 0, SONG_SECONDS, &empty) == SYNAPSE_STATUS_OK);
    assert(empty->note_count == 0);
    synapse_chart_free(empty);
}

void expectInvalidArgumentsAreRejected() {
    const SynapseModelNote valid = modelNote(1.0, SYNAPSE_NOTE_TAP, 0.5);
    const SynapseModelNote badType = modelNote(1.0, 9, 0.5);
    const SynapseModelNote missingPath = {.time_sec = 1.0, .type = SYNAPSE_NOTE_CHAIN, .x = 0.5, .duration_sec = 1, .path_x = nullptr, .path_count = 3};
    SynapseChart* chart = nullptr;

    assert(synapse_build_chart_from_notes(&valid, 1, SONG_SECONDS, nullptr) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(synapse_build_chart_from_notes(&valid, 1, 0, &chart) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(synapse_build_chart_from_notes(nullptr, 1, SONG_SECONDS, &chart) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(synapse_build_chart_from_notes(&badType, 1, SONG_SECONDS, &chart) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(synapse_build_chart_from_notes(&missingPath, 1, SONG_SECONDS, &chart) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(chart == nullptr);
}

}  // namespace

int main() {
    expectTempoAndPagesFollowTheNotes();
    expectFastSongsFoldIntoReadablePages();
    expectNearGridNotesSnapOntoIt();
    expectChainsFlicksAndHoldsSurvive();
    expectHoldsShorterThanABeatBecomeTaps();
    expectAnsweringPagesMirrorTheirCall();
    expectTwoNoteChordsSitSymmetric();
    expectFastRunsBecomeSweeps();
    expectSlowRunsBecomeStairs();
    expectWideningZigzagsBecomeSpirals();
    expectBlockedRunsMoveAsOne();
    expectAnswersMirrorWhereTheCallEndedUp();
    expectOverlappingNotesMoveApart();
    expectFewNotesFallBackToDefaultGrid();
    expectInvalidArgumentsAreRejected();
    return 0;
}
