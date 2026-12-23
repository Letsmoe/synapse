#include "synapse/generator_c.h"

#include <algorithm>
#include <cmath>
#include <exception>
#include <iterator>
#include <new>
#include <vector>

#include "synapse/generator.hpp"

struct SynapseAnalysis {
    synapse::AudioAnalysis analysis;
};

namespace {

// The vectors back the pointers exposed through the SynapseChart base.
struct ChartStorage : SynapseChart {
    std::vector<SynapseNote> noteStorage;
    std::vector<SynapseChainNode> nodeStorage;
    std::vector<SynapsePage> pageStorage;
};

bool isValidDifficulty(SynapseDifficulty difficulty) {
    return difficulty >= SYNAPSE_DIFFICULTY_EASY && difficulty <= SYNAPSE_DIFFICULTY_CHAOS;
}

synapse::Difficulty toCppDifficulty(SynapseDifficulty difficulty) {
    switch (difficulty) {
        case SYNAPSE_DIFFICULTY_EASY: return synapse::Difficulty::Easy;
        case SYNAPSE_DIFFICULTY_NORMAL: return synapse::Difficulty::Normal;
        case SYNAPSE_DIFFICULTY_HARD: return synapse::Difficulty::Hard;
        case SYNAPSE_DIFFICULTY_EXPERT: return synapse::Difficulty::Expert;
        case SYNAPSE_DIFFICULTY_CHAOS: return synapse::Difficulty::Chaos;
    }

    return synapse::Difficulty::Easy;
}

SynapseChainNode toCNode(const synapse::ChartChainNode& node) {
    return SynapseChainNode{.tick = node.tick, .duration = node.duration, .x = node.x};
}

SynapseNote toCNote(const synapse::ChartNote& note) {
    return SynapseNote{
        .id = note.id,
        .type = static_cast<int32_t>(note.type),
        .tick = note.tick,
        .duration = note.duration,
        .x = note.x,
        .nodes = nullptr,
        .node_count = static_cast<int32_t>(note.nodes.size()),
    };
}

SynapsePage toCPage(const synapse::PageEntry& page) {
    return SynapsePage{
        .start_tick = page.startTick,
        .end_tick = page.endTick,
        .scan_line_direction = page.scanLineDirection,
    };
}

// Nodes are packed contiguously in note order, so each note points into
// nodeStorage; the pointers are assigned after the final reallocation.
void fillNotes(ChartStorage& storage, const std::vector<synapse::ChartNote>& notes) {
    storage.noteStorage.reserve(notes.size());

    for (const synapse::ChartNote& note : notes) {
        storage.noteStorage.push_back(toCNote(note));

        for (const synapse::ChartChainNode& node : note.nodes) {
            storage.nodeStorage.push_back(toCNode(node));
        }
    }

    size_t nodeOffset = 0;

    for (SynapseNote& note : storage.noteStorage) {
        if (note.node_count > 0) {
            note.nodes = storage.nodeStorage.data() + nodeOffset;
        }

        nodeOffset += static_cast<size_t>(note.node_count);
    }
}

void fillPages(ChartStorage& storage, const std::vector<synapse::PageEntry>& pages) {
    storage.pageStorage.reserve(pages.size());

    for (const synapse::PageEntry& page : pages) {
        storage.pageStorage.push_back(toCPage(page));
    }
}

void publishPointers(ChartStorage& storage) {
    storage.notes = storage.noteStorage.data();
    storage.note_count = static_cast<int32_t>(storage.noteStorage.size());
    storage.pages = storage.pageStorage.data();
    storage.page_count = static_cast<int32_t>(storage.pageStorage.size());

    if (storage.noteStorage.empty()) {
        storage.notes = nullptr;
    }

    if (storage.pageStorage.empty()) {
        storage.pages = nullptr;
    }
}

ChartStorage* createChartStorage(const synapse::Chart& chart) {
    ChartStorage* storage = new ChartStorage();

    try {
        storage->bpm = chart.bpm;
        storage->time_base = chart.timeBase;
        storage->length = chart.length;
        storage->start_offset_time = chart.startOffsetTime;
        fillNotes(*storage, chart.noteList);
        fillPages(*storage, chart.pageList);
        publishPointers(*storage);
    } catch (...) {
        delete storage;
        throw;
    }

    return storage;
}

bool isValidNoteType(int32_t type) {
    return type >= SYNAPSE_NOTE_TAP && type <= SYNAPSE_NOTE_CHAIN;
}

bool isValidModelNote(const SynapseModelNote& note) {
    if (!isValidNoteType(note.type) || !std::isfinite(note.time_sec) || note.path_count < 0) {
        return false;
    }

    return note.path_count == 0 || note.path_x != nullptr;
}

bool areValidModelNotes(const SynapseModelNote* notes, size_t noteCount) {
    if (noteCount > 0 && notes == nullptr) {
        return false;
    }

    return std::all_of(notes, notes + noteCount, isValidModelNote);
}

synapse::ModelNote toCppModelNote(const SynapseModelNote& note) {
    return synapse::ModelNote{
        .timeSec = note.time_sec,
        .type = static_cast<synapse::NoteType>(note.type),
        .x = note.x,
        .durationSec = std::max(0.0, note.duration_sec),
        .pathX = std::vector<double>(note.path_x, note.path_x + note.path_count),
    };
}

SynapseStatus statusForCurrentException() {
    try {
        throw;
    } catch (const std::bad_alloc&) {
        return SYNAPSE_STATUS_OUT_OF_MEMORY;
    } catch (const std::exception&) {
        return SYNAPSE_STATUS_INTERNAL_ERROR;
    } catch (...) {
        return SYNAPSE_STATUS_INTERNAL_ERROR;
    }
}

}  // namespace

extern "C" {

SynapseStatus synapse_analyze(
    const float* mono_samples,
    size_t sample_count,
    double sample_rate,
    SynapseAnalysis** out_analysis) {
    if (mono_samples == nullptr || out_analysis == nullptr) {
        return SYNAPSE_STATUS_INVALID_ARGUMENT;
    }

    if (sample_count == 0 || !(sample_rate > 0)) {
        return SYNAPSE_STATUS_INVALID_ARGUMENT;
    }

    try {
        const std::vector<float> samples(mono_samples, mono_samples + sample_count);
        *out_analysis = new SynapseAnalysis{synapse::analyzeAudio(samples, sample_rate)};
        return SYNAPSE_STATUS_OK;
    } catch (...) {
        return statusForCurrentException();
    }
}

SynapseStatus synapse_build_chart(
    const SynapseAnalysis* analysis,
    SynapseDifficulty difficulty,
    SynapseChart** out_chart) {
    if (analysis == nullptr || out_chart == nullptr || !isValidDifficulty(difficulty)) {
        return SYNAPSE_STATUS_INVALID_ARGUMENT;
    }

    try {
        const synapse::Chart chart = synapse::buildChart(analysis->analysis, toCppDifficulty(difficulty));
        *out_chart = createChartStorage(chart);
        return SYNAPSE_STATUS_OK;
    } catch (...) {
        return statusForCurrentException();
    }
}

SynapseStatus synapse_build_chart_from_notes(
    const SynapseModelNote* notes,
    size_t note_count,
    double duration_sec,
    SynapseChart** out_chart) {
    if (out_chart == nullptr || !(duration_sec > 0) || !areValidModelNotes(notes, note_count)) {
        return SYNAPSE_STATUS_INVALID_ARGUMENT;
    }

    try {
        std::vector<synapse::ModelNote> modelNotes;
        modelNotes.reserve(note_count);
        std::transform(notes, notes + note_count, std::back_inserter(modelNotes), toCppModelNote);
        *out_chart = createChartStorage(synapse::buildChartFromNotes(modelNotes, duration_sec));
        return SYNAPSE_STATUS_OK;
    } catch (...) {
        return statusForCurrentException();
    }
}

void synapse_analysis_free(SynapseAnalysis* analysis) {
    delete analysis;
}

void synapse_chart_free(SynapseChart* chart) {
    delete static_cast<ChartStorage*>(chart);
}

const char* synapse_status_message(SynapseStatus status) {
    switch (status) {
        case SYNAPSE_STATUS_OK: return "ok";
        case SYNAPSE_STATUS_INVALID_ARGUMENT: return "invalid argument";
        case SYNAPSE_STATUS_OUT_OF_MEMORY: return "out of memory";
        case SYNAPSE_STATUS_INTERNAL_ERROR: return "internal error";
    }

    return "unknown status";
}

}  // extern "C"
