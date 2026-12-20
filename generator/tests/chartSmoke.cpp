// Release builds define NDEBUG, which would turn every assert below into nothing.
#undef NDEBUG

#include <algorithm>
#include <cassert>
#include <cstddef>
#include <vector>

#include "synapse/generator.hpp"

namespace {

using synapse::AudioAnalysis;
using synapse::Chart;
using synapse::ChartNote;
using synapse::Difficulty;
using synapse::GridOnset;
using synapse::NoteType;
using synapse::Voice;

constexpr double BPM = 128;
constexpr double FIRST_BEAT_SEC = 0.25;
constexpr int BARS = 32;
constexpr int BEATS_PER_BAR = 4;
constexpr int BEAT_COUNT = BARS * BEATS_PER_BAR;
constexpr double PLAYFIELD_MIN_X = 0.08;
constexpr double PLAYFIELD_MAX_X = 0.92;

const Difficulty ALL_DIFFICULTIES[] = {
    Difficulty::Easy, Difficulty::Normal, Difficulty::Hard, Difficulty::Expert, Difficulty::Chaos,
};

GridOnset onsetAt(double beatPosition, int subdivision, Voice voice, double sustainBeats) {
    double metricWeight = 0.85;

    if (static_cast<int>(beatPosition) % BEATS_PER_BAR == 0) {
        metricWeight = 1.0;
    }

    return GridOnset{
        .beatPosition = beatPosition,
        .subdivision = subdivision,
        .voice = voice,
        .strength = 0.9,
        .pitchNorm = (static_cast<int>(beatPosition * 2) % 7) / 6.0,
        .sustainBeats = sustainBeats,
        .metricWeight = metricWeight,
    };
}

// A kick on every beat (ringing for two beats at the top of every fourth bar),
// a snare on beats two and four, and hats on the offbeats.
std::vector<GridOnset> drumPattern() {
    std::vector<GridOnset> onsets;

    for (int beat = 0; beat < BEAT_COUNT; beat++) {
        double kickSustainBeats = 0.0;

        if (beat % (BEATS_PER_BAR * 4) == 0) {
            kickSustainBeats = 2.0;
        }

        onsets.push_back(onsetAt(beat, 1, Voice::Low, kickSustainBeats));

        if (beat % 2 == 1) {
            onsets.push_back(onsetAt(beat, 1, Voice::Mid, 0.0));
        }

        onsets.push_back(onsetAt(beat + 0.5, 2, Voice::High, 0.0));
    }

    std::stable_sort(onsets.begin(), onsets.end(), [](const GridOnset& first, const GridOnset& second) {
        return first.beatPosition < second.beatPosition;
    });

    return onsets;
}

AudioAnalysis handWrittenAnalysis() {
    const double beatPeriodSec = 60 / BPM;

    return AudioAnalysis{
        .durationSec = FIRST_BEAT_SEC + BEAT_COUNT * beatPeriodSec,
        .grid = synapse::BeatGrid{
            .bpm = BPM,
            .beatPeriodSec = beatPeriodSec,
            .firstBeatSec = FIRST_BEAT_SEC,
            .beatCount = BEAT_COUNT,
            .downbeatPhase = 0,
        },
        .onsetsOnGrid = drumPattern(),
        .sections = {{.startBeat = 0, .endBeat = BEAT_COUNT, .intensity = 0.8, .repeatOfIndex = -1}},
        .swells = {},
        .loudness = {},
    };
}

int startTickOf(const ChartNote& note) {
    if (!note.nodes.empty()) {
        return note.nodes.front().tick;
    }

    return note.tick;
}

int hitCount(const Chart& chart) {
    int total = 0;

    for (const ChartNote& note : chart.noteList) {
        if (note.type == NoteType::Chain) {
            total += static_cast<int>(note.nodes.size());
        } else {
            total += 1;
        }
    }

    return total;
}

void expectTicksNonDecreasingWithSequentialIds(const Chart& chart) {
    for (std::size_t index = 0; index < chart.noteList.size(); index++) {
        assert(chart.noteList[index].id == static_cast<int>(index));

        if (index == 0) continue;

        assert(startTickOf(chart.noteList[index]) >= startTickOf(chart.noteList[index - 1]));
    }
}

void expectNotesInsidePlayfield(const Chart& chart) {
    for (const ChartNote& note : chart.noteList) {
        if (note.type != NoteType::Chain) {
            assert(note.x >= PLAYFIELD_MIN_X && note.x <= PLAYFIELD_MAX_X);
        }

        for (const synapse::ChartChainNode& node : note.nodes) {
            assert(node.x >= PLAYFIELD_MIN_X && node.x <= PLAYFIELD_MAX_X);
        }
    }
}

void expectPagesTileWithoutGaps(const Chart& chart) {
    assert(!chart.pageList.empty());
    assert(chart.pageList.front().startTick == 0);

    for (std::size_t index = 1; index < chart.pageList.size(); index++) {
        assert(chart.pageList[index].startTick == chart.pageList[index - 1].endTick);
    }
}

bool anyPageHolds(const Chart& chart, int tick) {
    for (const synapse::PageEntry& page : chart.pageList) {
        if (tick >= page.startTick && tick < page.endTick) {
            return true;
        }
    }

    return false;
}

void expectPagesCoverAllNotes(const Chart& chart) {
    for (const ChartNote& note : chart.noteList) {
        assert(anyPageHolds(chart, startTickOf(note)));
    }
}

void expectDifficultyRaisesNoteCount(const AudioAnalysis& analysis) {
    int previousCount = 0;

    for (const Difficulty difficulty : ALL_DIFFICULTIES) {
        const int count = hitCount(synapse::buildChart(analysis, difficulty));

        assert(count > previousCount);
        previousCount = count;
    }
}

void expectDifficultyNamesRoundTrip() {
    assert(synapse::difficultyFromName("easy") == Difficulty::Easy);
    assert(synapse::difficultyFromName("normal") == Difficulty::Normal);
    assert(synapse::difficultyFromName("hard") == Difficulty::Hard);
    assert(synapse::difficultyFromName("expert") == Difficulty::Expert);
    assert(synapse::difficultyFromName("chaos") == Difficulty::Chaos);
    assert(!synapse::difficultyFromName("impossible").has_value());
}

void expectGridlessAnalysisYieldsEmptyChart() {
    const AudioAnalysis analysis = {.durationSec = 10, .grid = std::nullopt, .onsetsOnGrid = {}, .sections = {}};
    const Chart chart = synapse::buildChart(analysis, Difficulty::Hard);

    assert(chart.noteList.empty());
    assert(!chart.pageList.empty());
    assert(chart.length == 10);
}

}  // namespace

int main() {
    const AudioAnalysis analysis = handWrittenAnalysis();

    for (const Difficulty difficulty : ALL_DIFFICULTIES) {
        const Chart chart = synapse::buildChart(analysis, difficulty);

        assert(chart.bpm == BPM);
        assert(!chart.noteList.empty());
        expectTicksNonDecreasingWithSequentialIds(chart);
        expectNotesInsidePlayfield(chart);
        expectPagesTileWithoutGaps(chart);
        expectPagesCoverAllNotes(chart);
    }

    expectDifficultyRaisesNoteCount(analysis);
    expectDifficultyNamesRoundTrip();
    expectGridlessAnalysisYieldsEmptyChart();

    return 0;
}
