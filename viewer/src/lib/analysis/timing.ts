import type { Settings } from "../api";
import type { Chart, Note } from "../chart";

const SIXTEENTHS_PER_BEAT = 4;
// The generator counts a note as on its grid within this distance.
const ON_BEAT_TOLERANCE_SECONDS = 0.02;
// Layout moves a note at most this far from the frame the model chose.
const CONFIDENCE_REACH_FRAMES = 3;

export interface InspectedNote {
  note: Note;
  /** Signed distance from the nearest sixteenth. */
  offsetSeconds: number;
  onBeat: boolean;
  /** How sure the model was that a note starts here, 0 to 1. */
  confidence: number;
  /** Below the model's own threshold: added to fill a quiet stretch. */
  filler: boolean;
}

export interface ConfidencePeak {
  seconds: number;
  confidence: number;
}

export function inspectNotes(chart: Chart, confidence: number[], settings: Settings): InspectedNote[] {
  return chart.notes.map((note) => {
    const offsetSeconds = offsetFromSixteenth(chart, note.startSeconds);
    const noteConfidence = confidenceNear(confidence, note.startSeconds * settings.frames_per_second);
    return {
      note,
      offsetSeconds,
      onBeat: Math.abs(offsetSeconds) <= ON_BEAT_TOLERANCE_SECONDS,
      confidence: noteConfidence,
      filler: noteConfidence < settings.confident_from,
    };
  });
}

export function offsetFromSixteenth(chart: Chart, seconds: number): number {
  const sixteenthSeconds = chart.beatSeconds / SIXTEENTHS_PER_BEAT;
  const position = (seconds - chart.firstBeatSeconds) / sixteenthSeconds;
  return (position - Math.round(position)) * sixteenthSeconds;
}

function confidenceNear(confidence: number[], frame: number): number {
  const nearest = Math.round(frame);
  const from = Math.max(0, nearest - CONFIDENCE_REACH_FRAMES);
  return Math.max(0, ...confidence.slice(from, nearest + CONFIDENCE_REACH_FRAMES + 1));
}

/** The moments the model considered for a note: local maxima from the filler threshold up. */
export function confidencePeaks(confidence: number[], settings: Settings): ConfidencePeak[] {
  const peaks: ConfidencePeak[] = [];

  for (let frame = 1; frame < confidence.length - 1; frame++) {
    const value = confidence[frame];
    const isPeak = value >= settings.filler_from && value > confidence[frame - 1] && value >= confidence[frame + 1];
    if (isPeak) peaks.push({ seconds: frame / settings.frames_per_second, confidence: value });
  }

  return peaks;
}
