#pragma once

// Public contract of the chart generator: mono samples in, chart out.
// Mirrors frontend/src/lib/chart (TypeScript), which is the reference
// implementation until the port is verified.

#include <optional>
#include <string>
#include <vector>

namespace synapse {

// ── Analysis (difficulty independent) ──────────────────────────────────────

enum class Voice { Low = 0, Mid = 1, High = 2 };

struct Onset {
    double timeSec;
    Voice voice;
    double strength;
    double pitchNorm;
    double sustainSec;
};

struct BeatGrid {
    double bpm;
    double beatPeriodSec;
    double firstBeatSec;
    int beatCount;
    int downbeatPhase;
};

struct Section {
    int startBeat;
    int endBeat;
    double intensity;
    int repeatOfIndex;
};

struct GridOnset {
    double beatPosition;
    int subdivision;
    Voice voice;
    double strength;
    double pitchNorm;
    double sustainBeats;
    double metricWeight;
};

// A sustained layer entering the mix: a pad, a riser or a noise bed that
// fades in rather than strikes. It has no attack for onset detection to find,
// but it is what a long build-up hold follows.
struct Swell {
    int startBeat;
    // The first beat the layer has died back down by.
    int endBeat;
    Voice voice;
};

struct AudioAnalysis {
    double durationSec;
    std::optional<BeatGrid> grid;
    std::vector<GridOnset> onsetsOnGrid;
    std::vector<Section> sections;
    std::vector<Swell> swells;
    // How much is going on at each beat, 0..1 relative to the rest of the track.
    std::vector<double> loudness;
};

AudioAnalysis analyzeAudio(const std::vector<float>& mono, double sampleRate);

// ── Chart (per difficulty) ─────────────────────────────────────────────────

enum class Difficulty { Easy, Normal, Hard, Expert, Chaos };

enum class NoteType { Tap = 0, Flick = 1, Hold = 2, Chain = 3 };

struct ChartChainNode {
    int tick;
    int duration;
    double x;
};

struct ChartNote {
    int id;
    NoteType type;
    int tick;
    int duration;
    double x;
    std::vector<ChartChainNode> nodes;
};

struct PageEntry {
    int startTick;
    int endTick;
    int scanLineDirection;
};

struct Chart {
    double bpm;
    int timeBase;
    double length;
    double startOffsetTime;
    std::vector<ChartNote> noteList;
    std::vector<PageEntry> pageList;
};

Chart buildChart(const AudioAnalysis& analysis, Difficulty difficulty);

std::optional<Difficulty> difficultyFromName(const std::string& name);

}  // namespace synapse
