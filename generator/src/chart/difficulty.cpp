#include "chart/difficulty.hpp"

namespace synapse {

namespace {

const DifficultySpec EASY_SPEC = {
    .voices = {Voice::Low},
    .allowedSubdivisions = {1},
    .targetNotesPerSecond = 1.3,
    .minNoteIntervalSec = 0.3,
    .maxNotesPerTick = 1,
    .allowHolds = true,
    .holdShare = 0.14,
    .allowDrags = false,
    .minDragNotes = 99,
    .dragShare = 0.0,
    .chordStrength = 2,
    .chordShare = 0.0,
    .changesPageSpeed = false,
    .glidesBridges = false,
};

const DifficultySpec NORMAL_SPEC = {
    .voices = {Voice::Low, Voice::Mid},
    .allowedSubdivisions = {1, 2},
    .targetNotesPerSecond = 2.3,
    .minNoteIntervalSec = 0.2,
    .maxNotesPerTick = 2,
    .allowHolds = true,
    .holdShare = 0.1,
    .allowDrags = true,
    .minDragNotes = 4,
    .dragShare = 0.15,
    .chordStrength = 1.5,
    .chordShare = 0.06,
    .changesPageSpeed = false,
    .glidesBridges = false,
};

const DifficultySpec HARD_SPEC = {
    .voices = {Voice::Low, Voice::Mid, Voice::High},
    .allowedSubdivisions = {1, 2, 3},
    .targetNotesPerSecond = 3.5,
    .minNoteIntervalSec = 0.14,
    .maxNotesPerTick = 2,
    .allowHolds = true,
    .holdShare = 0.08,
    .allowDrags = true,
    .minDragNotes = 4,
    .dragShare = 0.25,
    .chordStrength = 1.3,
    .chordShare = 0.1,
    .changesPageSpeed = false,
    .glidesBridges = true,
};

const DifficultySpec EXPERT_SPEC = {
    .voices = {Voice::Low, Voice::Mid, Voice::High},
    .allowedSubdivisions = {1, 2, 3, 4},
    .targetNotesPerSecond = 5,
    .minNoteIntervalSec = 0.1,
    .maxNotesPerTick = 2,
    .allowHolds = true,
    .holdShare = 0.06,
    .allowDrags = true,
    .minDragNotes = 4,
    .dragShare = 0.32,
    .chordStrength = 1.15,
    .chordShare = 0.14,
    .changesPageSpeed = false,
    .glidesBridges = true,
};

const DifficultySpec CHAOS_SPEC = {
    .voices = {Voice::Low, Voice::Mid, Voice::High},
    .allowedSubdivisions = {1, 2, 3, 4},
    .targetNotesPerSecond = 6.5,
    .minNoteIntervalSec = 0.075,
    .maxNotesPerTick = 3,
    .allowHolds = true,
    .holdShare = 0.05,
    .allowDrags = true,
    .minDragNotes = 4,
    .dragShare = 0.4,
    .chordStrength = 1,
    .chordShare = 0.18,
    .changesPageSpeed = true,
    .glidesBridges = true,
};

}  // namespace

const DifficultySpec& specForDifficulty(Difficulty difficulty) {
    switch (difficulty) {
        case Difficulty::Easy:
            return EASY_SPEC;
        case Difficulty::Normal:
            return NORMAL_SPEC;
        case Difficulty::Hard:
            return HARD_SPEC;
        case Difficulty::Expert:
            return EXPERT_SPEC;
        case Difficulty::Chaos:
            return CHAOS_SPEC;
    }

    return NORMAL_SPEC;
}

const char* difficultyName(Difficulty difficulty) {
    switch (difficulty) {
        case Difficulty::Easy:
            return "easy";
        case Difficulty::Normal:
            return "normal";
        case Difficulty::Hard:
            return "hard";
        case Difficulty::Expert:
            return "expert";
        case Difficulty::Chaos:
            return "chaos";
    }

    return "normal";
}

std::optional<Difficulty> difficultyFromName(const std::string& name) {
    for (const Difficulty difficulty : ALL_DIFFICULTIES) {
        if (name == difficultyName(difficulty)) {
            return difficulty;
        }
    }

    return std::nullopt;
}

}  // namespace synapse
