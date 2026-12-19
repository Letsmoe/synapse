// Release builds define NDEBUG, which would turn every assert below into nothing.
#undef NDEBUG

#include <algorithm>
#include <array>
#include <cassert>
#include <cmath>
#include <cstddef>
#include <numbers>
#include <vector>

#include "synapse/generator.hpp"

// The analysis must put the beat grid on the audible beat: a grid a few
// frames off makes every note early or late, and one a third of a beat off
// turns every hit into a triplet that easy and normal never chart. It must
// also find the bar line, since every page turns on one.

namespace {

constexpr double SAMPLE_RATE = 44100;
constexpr int BARS = 48;
constexpr double TAIL_SEC = 2;
constexpr double TEMPO_TOLERANCE = 0.001;
// About one and a half analysis frames.
constexpr double GRID_TOLERANCE_SEC = 0.015;

struct VoiceShape {
    double carrierHz;
    double decaySec;
    double amplitude;
    bool noisy;
};

struct Hit {
    VoiceShape voice;
    double beatOffset;
};

constexpr VoiceShape KICK{55, 0.12, 1, false};
constexpr VoiceShape SNARE{900, 0.08, 0.6, true};
constexpr VoiceShape HATS{6000, 0.02, 0.25, true};

// Kick on every beat, snare on two and four, hats on every eighth.
const std::vector<Hit> BAR_PATTERN = {
    {KICK, 0}, {KICK, 1}, {KICK, 2}, {KICK, 3},
    {SNARE, 1}, {SNARE, 3},
    {HATS, 0}, {HATS, 0.5}, {HATS, 1}, {HATS, 1.5},
    {HATS, 2}, {HATS, 2.5}, {HATS, 3}, {HATS, 3.5},
};

// One triad per bar, so the harmony changes on every bar line.
constexpr std::array<std::array<double, 3>, 4> CHORD_PROGRESSION_HZ = {{
    {220, 277.18, 329.63},
    {196, 246.94, 293.66},
    {174.61, 220, 261.63},
    {164.81, 207.65, 246.94},
}};
constexpr double CHORD_AMPLITUDE = 0.12;
// Short enough to keep the change on the bar line, long enough not to click.
constexpr double CHORD_FADE_SEC = 0.01;

// Deterministic noise so a failure reproduces exactly.
double pseudoNoise(std::size_t index) {
    const double value = std::sin(static_cast<double>(index) * 12.9898) * 43758.5453;

    return (value - std::floor(value)) * 2 - 1;
}

double voiceSample(const VoiceShape& voice, std::size_t offset) {
    const double elapsedSec = static_cast<double>(offset) / SAMPLE_RATE;
    const double envelope = std::exp(-elapsedSec / voice.decaySec) * voice.amplitude;
    const double carrier = std::sin(2 * std::numbers::pi * voice.carrierHz * elapsedSec);

    if (!voice.noisy) {
        return envelope * carrier;
    }

    return envelope * carrier * pseudoNoise(offset);
}

void renderHit(std::vector<float>& mono, const VoiceShape& voice, double timeSec) {
    const auto start = static_cast<std::size_t>(std::round(timeSec * SAMPLE_RATE));
    const auto length = static_cast<std::size_t>(std::round(voice.decaySec * 4 * SAMPLE_RATE));
    const std::size_t end = std::min(mono.size(), start + length);

    for (std::size_t index = start; index < end; index++) {
        mono[index] += static_cast<float>(voiceSample(voice, index - start));
    }
}

std::vector<float> drumTrack(double bpm, double leadInSec) {
    const double beatSec = 60 / bpm;
    const double durationSec = leadInSec + BARS * 4 * beatSec + TAIL_SEC;
    std::vector<float> mono(static_cast<std::size_t>(std::round(durationSec * SAMPLE_RATE)), 0.0f);

    for (int bar = 0; bar < BARS; bar++) {
        for (const Hit& hit : BAR_PATTERN) {
            renderHit(mono, hit.voice, leadInSec + (bar * 4 + hit.beatOffset) * beatSec);
        }
    }

    return mono;
}

double chordSample(const std::array<double, 3>& chordHz, double elapsedSec, double remainingSec) {
    const double fade = std::min({1.0, elapsedSec / CHORD_FADE_SEC, remainingSec / CHORD_FADE_SEC});
    double total = 0;

    for (const double hz : chordHz) {
        total += std::sin(2 * std::numbers::pi * hz * elapsedSec);
    }

    return CHORD_AMPLITUDE * fade * total;
}

void renderChord(std::vector<float>& mono, const std::array<double, 3>& chordHz, double startSec, double lengthSec) {
    const auto start = static_cast<std::size_t>(std::round(startSec * SAMPLE_RATE));
    const std::size_t end = std::min(mono.size(), static_cast<std::size_t>(std::round((startSec + lengthSec) * SAMPLE_RATE)));

    for (std::size_t index = start; index < end; index++) {
        const double elapsedSec = static_cast<double>(index - start) / SAMPLE_RATE;
        const double remainingSec = static_cast<double>(end - index) / SAMPLE_RATE;

        mono[index] += static_cast<float>(chordSample(chordHz, elapsedSec, remainingSec));
    }
}

// The drums look alike from any beat of the bar, so only the chords say where it starts.
std::vector<float> chordTrack(double bpm, double leadInSec) {
    const double barSec = 4 * 60 / bpm;
    std::vector<float> mono = drumTrack(bpm, leadInSec);

    for (int bar = 0; bar < BARS; bar++) {
        renderChord(mono, CHORD_PROGRESSION_HZ[bar % CHORD_PROGRESSION_HZ.size()], leadInSec + bar * barSec, barSec);
    }

    return mono;
}

// Distance from the grid's beats to the true beats, to whichever is nearest.
double gridPhaseErrorSec(const synapse::BeatGrid& grid, double leadInSec) {
    const double phase = std::abs(std::fmod((leadInSec - grid.firstBeatSec) / grid.beatPeriodSec, 1.0));

    return std::min(phase, 1 - phase) * grid.beatPeriodSec;
}

void expectGridOnTheBeat(double bpm, double leadInSec) {
    const synapse::AudioAnalysis analysis = synapse::analyzeAudio(drumTrack(bpm, leadInSec), SAMPLE_RATE);

    assert(analysis.grid.has_value());
    assert(std::abs(analysis.grid->bpm - bpm) <= bpm * TEMPO_TOLERANCE);
    assert(gridPhaseErrorSec(*analysis.grid, leadInSec) < GRID_TOLERANCE_SEC);
}

// Fast songs turn every half bar, so their pages land on half-bar lines too.
int expectedBeatsPerPage(double bpm) {
    if (bpm > 150) {
        return 2;
    }

    return 4;
}

double pageLineErrorSec(int tick, const synapse::Chart& chart, double bpm, double leadInSec) {
    const double pageSec = expectedBeatsPerPage(bpm) * 60 / bpm;
    const double timeSec = tick * 60 / (chart.bpm * chart.timeBase);
    const double pagesIn = (timeSec - leadInSec) / pageSec;

    return std::abs(pagesIn - std::round(pagesIn)) * pageSec;
}

void expectPagesTurnOnBarLines(double bpm, double leadInSec) {
    const synapse::AudioAnalysis analysis = synapse::analyzeAudio(chordTrack(bpm, leadInSec), SAMPLE_RATE);

    assert(analysis.grid.has_value());

    const int barStartBeat = static_cast<int>(std::round((leadInSec - analysis.grid->firstBeatSec) / analysis.grid->beatPeriodSec));

    assert(analysis.grid->downbeatPhase == barStartBeat % 4);

    const synapse::Chart chart = synapse::buildChart(analysis, synapse::Difficulty::Hard);

    assert(chart.pageList.front().startTick == 0);

    for (std::size_t index = 1; index < chart.pageList.size(); index++) {
        const synapse::PageEntry& page = chart.pageList[index];

        assert(page.endTick - page.startTick == expectedBeatsPerPage(bpm) * chart.timeBase);
        assert(pageLineErrorSec(page.startTick, chart, bpm, leadInSec) < GRID_TOLERANCE_SEC);
    }
}

}  // namespace

int main() {
    expectGridOnTheBeat(128, 0.25);

    // Lead-ins at which the tracker's first beat lands well off the pulse,
    // which the grid must not inherit.
    expectGridOnTheBeat(118, 0.37);
    expectGridOnTheBeat(118, 0.8);
    expectGridOnTheBeat(118, 1.9);

    expectPagesTurnOnBarLines(128, 0.9);
    expectPagesTurnOnBarLines(96, 0.4);
    expectPagesTurnOnBarLines(120, 1.25);
    expectPagesTurnOnBarLines(110, 1.5);
    expectPagesTurnOnBarLines(100, 2.1);
    expectPagesTurnOnBarLines(160, 0.9);
    expectPagesTurnOnBarLines(170, 0.6);

    return 0;
}
