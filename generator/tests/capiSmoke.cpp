// Release builds define NDEBUG, which would turn every assert below into nothing.
#undef NDEBUG

#include <cassert>
#include <cmath>
#include <cstddef>
#include <limits>
#include <vector>

#include "synapse/generator_c.h"

namespace {

constexpr double SAMPLE_RATE = 22050;
constexpr double BPM = 128;
constexpr double SECONDS = 30;
constexpr double PI = 3.14159265358979323846;

// A decaying 60 Hz kick on every beat, with a short noise-free hat on the offbeat.
std::vector<float> clickTrack() {
    const std::size_t sampleCount = static_cast<std::size_t>(SECONDS * SAMPLE_RATE);
    const double beatPeriodSec = 60.0 / BPM;
    std::vector<float> samples(sampleCount, 0.0f);

    for (std::size_t index = 0; index < sampleCount; index++) {
        const double timeSec = static_cast<double>(index) / SAMPLE_RATE;
        const double sinceBeatSec = std::fmod(timeSec, beatPeriodSec);
        const double envelope = std::exp(-sinceBeatSec * 40.0);
        samples[index] = static_cast<float>(0.8 * envelope * std::sin(2.0 * PI * 60.0 * sinceBeatSec));
    }

    return samples;
}

void expectNonFiniteSampleIsRejected(float badSample) {
    std::vector<float> samples = clickTrack();
    samples[samples.size() / 2] = badSample;
    SynapseAnalysis* analysis = nullptr;

    assert(
        synapse_analyze(samples.data(), samples.size(), SAMPLE_RATE, &analysis) ==
        SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(analysis == nullptr);
}

void expectInvalidArgumentsAreRejected() {
    const std::vector<float> samples(100, 0.0f);
    SynapseAnalysis* analysis = nullptr;

    assert(synapse_analyze(nullptr, 100, SAMPLE_RATE, &analysis) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(synapse_analyze(samples.data(), 0, SAMPLE_RATE, &analysis) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(synapse_analyze(samples.data(), 100, 0, &analysis) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(synapse_analyze(samples.data(), 100, SAMPLE_RATE, nullptr) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(
        synapse_analyze(samples.data(), 100, std::numeric_limits<double>::infinity(), &analysis) ==
        SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(analysis == nullptr);

    expectNonFiniteSampleIsRejected(std::numeric_limits<float>::quiet_NaN());
    expectNonFiniteSampleIsRejected(std::numeric_limits<float>::infinity());

    SynapseChart* chart = nullptr;

    assert(synapse_build_chart(nullptr, SYNAPSE_DIFFICULTY_EASY, &chart) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    assert(chart == nullptr);
}

void expectFreeAcceptsNull() {
    synapse_analysis_free(nullptr);
    synapse_chart_free(nullptr);
}

void expectChartMatchesItsOwnStructure(const SynapseChart& chart) {
    assert(chart.time_base > 0);
    assert(chart.page_count > 0);
    assert(chart.pages != nullptr);
    assert(chart.pages[0].start_tick == 0);

    for (int32_t index = 0; index < chart.note_count; index++) {
        const SynapseNote& note = chart.notes[index];

        assert(note.id == index);
        assert(note.type >= SYNAPSE_NOTE_TAP && note.type <= SYNAPSE_NOTE_CHAIN);
        assert((note.node_count > 0) == (note.nodes != nullptr));
    }
}

void expectEveryDifficultyBuildsFromOneAnalysis() {
    const std::vector<float> samples = clickTrack();
    SynapseAnalysis* analysis = nullptr;

    assert(synapse_analyze(samples.data(), samples.size(), SAMPLE_RATE, &analysis) == SYNAPSE_STATUS_OK);
    assert(analysis != nullptr);

    int32_t previousNoteCount = 0;

    for (int difficulty = SYNAPSE_DIFFICULTY_EASY; difficulty <= SYNAPSE_DIFFICULTY_CHAOS; difficulty++) {
        SynapseChart* chart = nullptr;

        assert(synapse_build_chart(analysis, static_cast<SynapseDifficulty>(difficulty), &chart) == SYNAPSE_STATUS_OK);
        assert(chart != nullptr);
        assert(std::fabs(chart->bpm - BPM) < 1.0);
        assert(chart->note_count > 0);
        assert(chart->note_count >= previousNoteCount);
        expectChartMatchesItsOwnStructure(*chart);

        previousNoteCount = chart->note_count;
        synapse_chart_free(chart);
    }

    SynapseChart* rejected = nullptr;

    assert(synapse_build_chart(analysis, static_cast<SynapseDifficulty>(99), &rejected) == SYNAPSE_STATUS_INVALID_ARGUMENT);
    synapse_analysis_free(analysis);
}

}  // namespace

int main() {
    expectInvalidArgumentsAreRejected();
    expectFreeAcceptsNull();
    expectEveryDifficultyBuildsFromOneAnalysis();
    return 0;
}
