import type { Voice } from "./onsets";
import { beatLevels, beatStartFrame, percentileOf } from "./loudness";
import { bandValue, type Spectrogram } from "./spectrogram";
import type { BeatGrid } from "./tempo";

/**
 * A sustained layer entering the mix: a pad, a riser or a noise bed that
 * fades in rather than strikes. It has no attack for onset detection to find,
 * but it is what a long build-up hold follows.
 */
export interface Swell {
  startBeat: number;
  /** The first beat the layer has died back down by. */
  endBeat: number;
  voice: Voice;
}

interface Register {
  voice: Voice;
  fromHz: number;
  toHz: number;
}

// The kick and bass return at a drop, so a low register swelling marks the
// end of a build-up rather than one starting.
const SWELL_REGISTERS: Register[] = [
  { voice: "mid", fromHz: 200, toHz: 2000 },
  { voice: "high", fromHz: 2000, toHz: Infinity },
];

// A beat's floor is its quietest stretch, which drums decaying between hits
// leave alone and only a sustained sound lifts.
const FLOOR_PERCENTILE = 0.2;
// The floor before and after a beat is averaged over this many beats.
const STEP_WINDOW_BEATS = 8;
// How far the floor must step up, as a share of the spread between the
// register's quiet and loud beats across the whole track.
const MIN_RELATIVE_STEP = 0.5;
const SPREAD_LOW_PERCENTILE = 0.1;
const SPREAD_HIGH_PERCENTILE = 0.9;
// The layer lasts while the floor keeps this share of its step.
const LASTING_FRACTION = 0.5;
const LASTING_WINDOW_BEATS = 2;
const MIN_SWELL_BEATS = 8;
// Music must already be playing before the step: the start of a track, or its
// return after a silence, also lifts the floor, and neither is a swell.
const AUDIBLE_SHARE = 0.5;

interface Candidate {
  swell: Swell;
  relativeStep: number;
}

export function findSwells(spectrogram: Spectrogram, grid: BeatGrid): Swell[] {
  const loudness = beatLevels(spectrogram, grid);
  const audibleLevel = medianOf(loudness) * AUDIBLE_SHARE;
  const candidates = SWELL_REGISTERS.flatMap((register) => {
    return registerSwells(beatFloors(spectrogram, grid, register), register.voice, loudness, audibleLevel);
  });

  return keepApart(candidates);
}

// ── Beat levels ─────────────────────────────────────────────────────────────

/** Each beat's floor, averaged across the register's bands. */
function beatFloors(spectrogram: Spectrogram, grid: BeatGrid, register: Register): number[] {
  const bands = registerBands(spectrogram, register);
  const floors: number[] = [];

  for (let beat = 0; beat < grid.beatCount; beat++) {
    const from = beatStartFrame(spectrogram, grid, beat);
    const to = beatStartFrame(spectrogram, grid, beat + 1);
    let total = 0;

    for (const band of bands) {
      total += bandFloor(spectrogram, band, from, to);
    }

    floors.push(total / Math.max(1, bands.length));
  }

  return floors;
}

function registerBands(spectrogram: Spectrogram, register: Register): number[] {
  const bands: number[] = [];

  for (let band = 0; band < spectrogram.bandCount; band++) {
    const centreHz = spectrogram.bandCenterHz[band];

    if (centreHz >= register.fromHz && centreHz < register.toHz) {
      bands.push(band);
    }
  }

  return bands;
}

function bandFloor(spectrogram: Spectrogram, band: number, from: number, to: number): number {
  const levels: number[] = [];

  for (let frame = from; frame < to; frame++) {
    levels.push(bandValue(spectrogram, frame, band));
  }

  return percentileOf(levels, FLOOR_PERCENTILE);
}

// ── Steps ───────────────────────────────────────────────────────────────────

function registerSwells(floors: number[], voice: Voice, loudness: number[], audibleLevel: number): Candidate[] {
  const spread = percentileOf(floors, SPREAD_HIGH_PERCENTILE) - percentileOf(floors, SPREAD_LOW_PERCENTILE);
  const candidates: Candidate[] = [];

  if (spread <= 0) {
    return candidates;
  }

  for (let beat = STEP_WINDOW_BEATS; beat + STEP_WINDOW_BEATS <= floors.length; beat++) {
    const candidate = swellAt(floors, beat, spread, voice);

    if (!candidate) continue;
    if (meanOf(loudness, beat - STEP_WINDOW_BEATS, beat) < audibleLevel) continue;

    candidates.push(candidate);
  }

  return candidates;
}

/** A swell starts where the floor steps up furthest and then stays up. */
function swellAt(floors: number[], beat: number, spread: number, voice: Voice): Candidate | null {
  const step = stepAt(floors, beat);

  if (step < MIN_RELATIVE_STEP * spread) return null;
  if (step < stepAt(floors, beat - 1) || step <= stepAt(floors, beat + 1)) return null;

  const before = meanOf(floors, beat - STEP_WINDOW_BEATS, beat);
  const endBeat = lastingEnd(floors, beat, before + step * LASTING_FRACTION);

  if (endBeat - beat < MIN_SWELL_BEATS) {
    return null;
  }

  return { swell: { startBeat: beat, endBeat, voice }, relativeStep: step / spread };
}

/** Zero where either window would run off the track. */
function stepAt(floors: number[], beat: number): number {
  if (beat < STEP_WINDOW_BEATS || beat + STEP_WINDOW_BEATS > floors.length) {
    return 0;
  }

  return meanOf(floors, beat, beat + STEP_WINDOW_BEATS) - meanOf(floors, beat - STEP_WINDOW_BEATS, beat);
}

function lastingEnd(floors: number[], startBeat: number, threshold: number): number {
  for (let beat = startBeat; beat + LASTING_WINDOW_BEATS <= floors.length; beat++) {
    if (meanOf(floors, beat, beat + LASTING_WINDOW_BEATS) < threshold) {
      return beat;
    }
  }

  return floors.length;
}

/**
 * One layer lifts both registers at once, so swells starting close together
 * are one entry: the bigger step speaks for it.
 */
function keepApart(candidates: Candidate[]): Swell[] {
  const byStrength = [...candidates].sort((first, second) => {
    if (first.relativeStep !== second.relativeStep) {
      return second.relativeStep - first.relativeStep;
    }

    return first.swell.startBeat - second.swell.startBeat;
  });
  const kept: Swell[] = [];

  for (const candidate of byStrength) {
    if (kept.some((swell) => Math.abs(swell.startBeat - candidate.swell.startBeat) < STEP_WINDOW_BEATS)) continue;

    kept.push(candidate.swell);
  }

  return kept.sort((first, second) => first.startBeat - second.startBeat);
}

// ── Statistics ──────────────────────────────────────────────────────────────

function meanOf(values: number[], from: number, to: number): number {
  let total = 0;

  for (let index = from; index < to; index++) {
    total += values[index];
  }

  return total / Math.max(1, to - from);
}

function medianOf(values: number[]): number {
  return percentileOf(values, 0.5);
}
