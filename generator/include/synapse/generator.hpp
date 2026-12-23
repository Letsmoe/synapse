#pragma once

// Public contract of the chart generator: mono samples in, chart out.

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

struct AudioAnalysis {
    double durationSec;
    std::optional<BeatGrid> grid;
    std::vector<GridOnset> onsetsOnGrid;
    std::vector<Section> sections;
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

// ── Chart from model notes ─────────────────────────────────────────────────

// A note placed by the learned chart model, timed in seconds. A chain's pathX
// holds its x at evenly spaced moments from the head to its end; other notes
// leave it empty. x is 0..1 across the playfield.
struct ModelNote {
    double timeSec;
    NoteType type;
    double x;
    double durationSec;
    std::vector<double> pathX;
};

// Lays model notes out as a playable chart: the beat grid (and so the pages)
// is fitted to the notes themselves, notes close to the grid snap onto it, and
// notes that would overlap on screen are nudged sideways or, failing that, dropped.
Chart buildChartFromNotes(const std::vector<ModelNote>& notes, double durationSec);

}  // namespace synapse
