#ifndef SYNAPSE_GENERATOR_C_H
#define SYNAPSE_GENERATOR_C_H

/*
 * C API over the chart generator, for JNI and Kotlin/Native cinterop.
 *
 * Analysis is expensive and difficulty independent: analyze once, then build
 * one chart per difficulty from the same SynapseAnalysis. Every function
 * reports failure through SynapseStatus; no C++ exception crosses this
 * boundary. Output pointers are only written on SYNAPSE_STATUS_OK.
 *
 * Threading: a SynapseAnalysis is immutable after synapse_analyze, so
 * synapse_build_chart may run concurrently on the same analysis. Free an
 * object only after every call using it has returned.
 */

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum SynapseStatus {
    SYNAPSE_STATUS_OK = 0,
    SYNAPSE_STATUS_INVALID_ARGUMENT = 1,
    SYNAPSE_STATUS_OUT_OF_MEMORY = 2,
    SYNAPSE_STATUS_INTERNAL_ERROR = 3
} SynapseStatus;

typedef enum SynapseDifficulty {
    SYNAPSE_DIFFICULTY_EASY = 0,
    SYNAPSE_DIFFICULTY_NORMAL = 1,
    SYNAPSE_DIFFICULTY_HARD = 2,
    SYNAPSE_DIFFICULTY_EXPERT = 3,
    SYNAPSE_DIFFICULTY_CHAOS = 4
} SynapseDifficulty;

typedef enum SynapseNoteType {
    SYNAPSE_NOTE_TAP = 0,
    SYNAPSE_NOTE_FLICK = 1,
    SYNAPSE_NOTE_HOLD = 2,
    SYNAPSE_NOTE_CHAIN = 3
} SynapseNoteType;

/* Opaque result of synapse_analyze. */
typedef struct SynapseAnalysis SynapseAnalysis;

typedef struct SynapseChainNode {
    int32_t tick;
    int32_t duration;
    double x;
} SynapseChainNode;

typedef struct SynapseNote {
    int32_t id;
    int32_t type; /* SynapseNoteType */
    int32_t tick;
    int32_t duration;
    double x;
    const SynapseChainNode* nodes; /* NULL when node_count is 0 */
    int32_t node_count;
} SynapseNote;

typedef struct SynapsePage {
    int32_t start_tick;
    int32_t end_tick;
    int32_t scan_line_direction;
} SynapsePage;

/* Read-only; owned by the library until synapse_chart_free. */
typedef struct SynapseChart {
    double bpm;
    int32_t time_base;
    double length;
    double start_offset_time;
    const SynapseNote* notes; /* NULL when note_count is 0 */
    int32_t note_count;
    const SynapsePage* pages; /* NULL when page_count is 0 */
    int32_t page_count;
} SynapseChart;

/*
 * A note placed by the learned chart model. Times are in seconds from the song
 * start and x runs 0..1 across the playfield. duration_sec is the length of a
 * hold or chain and 0 otherwise. A chain's path_x holds its x at path_count
 * evenly spaced moments from its head to its end; other notes pass NULL and 0.
 */
typedef struct SynapseModelNote {
    double time_sec;
    int32_t type; /* SynapseNoteType */
    double x;
    double duration_sec;
    const double* path_x;
    int32_t path_count;
} SynapseModelNote;

/*
 * Analyzes mono samples in [-1, 1]. The samples are copied, so the caller may
 * release them as soon as the call returns. Requires sample_count > 0 and
 * sample_rate > 0.
 */
SynapseStatus synapse_analyze(
    const float* mono_samples,
    size_t sample_count,
    double sample_rate,
    SynapseAnalysis** out_analysis);

/* Audio without a detectable beat grid yields a chart with no notes. */
SynapseStatus synapse_build_chart(
    const SynapseAnalysis* analysis,
    SynapseDifficulty difficulty,
    SynapseChart** out_chart);

/*
 * Lays model notes out as a chart, without audio analysis: the beat grid and
 * pages are fitted to the notes, notes near the grid snap onto it, and notes
 * that would overlap on screen are nudged sideways or dropped. The notes are
 * copied. Requires duration_sec > 0 and notes != NULL when note_count > 0.
 * Free the result with synapse_chart_free.
 */
SynapseStatus synapse_build_chart_from_notes(
    const SynapseModelNote* notes,
    size_t note_count,
    double duration_sec,
    SynapseChart** out_chart);

/* Both free functions accept NULL. */
void synapse_analysis_free(SynapseAnalysis* analysis);
void synapse_chart_free(SynapseChart* chart);

/* Static, never NULL. */
const char* synapse_status_message(SynapseStatus status);

#ifdef __cplusplus
}
#endif

#endif
