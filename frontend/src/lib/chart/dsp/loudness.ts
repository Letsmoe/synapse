import { bandValue, type Spectrogram } from "./spectrogram";
import type { BeatGrid } from "./tempo";

// Loudness is averaged over a bar, since a snare on every other beat would
// otherwise read as the music getting louder and softer by turns.
const SMOOTHING_BEATS = 4;
// Loudness is ranked against the track itself, whatever its mastering level:
// its quietest tenth reads as 0 and its loudest quarter as 1.
const QUIET_PERCENTILE = 0.1;
const LOUD_PERCENTILE = 0.75;
// A track this close to level throughout is loud throughout, rather than its
// slight unevenness being stretched to the full range.
const MIN_RELATIVE_SPREAD = 0.05;

/** How much is going on at each beat, from 0 in the track's quiet passages to 1 in its loud ones. */
export function measureLoudness(spectrogram: Spectrogram, grid: BeatGrid): number[] {
  const levels = smoothed(beatLevels(spectrogram, grid));
  const loud = percentileOf(levels, LOUD_PERCENTILE);
  const spread = Math.max(loud - percentileOf(levels, QUIET_PERCENTILE), loud * MIN_RELATIVE_SPREAD);

  if (spread <= 0) {
    return levels.map(() => 1);
  }

  return levels.map((level) => Math.min(1, Math.max(0, 1 - (loud - level) / spread)));
}

/** Mean level over every band and frame of each beat. */
export function beatLevels(spectrogram: Spectrogram, grid: BeatGrid): number[] {
  const levels: number[] = [];

  for (let beat = 0; beat < grid.beatCount; beat++) {
    const from = beatStartFrame(spectrogram, grid, beat);
    const to = beatStartFrame(spectrogram, grid, beat + 1);

    levels.push(meanLevel(spectrogram, from, to));
  }

  return levels;
}

export function beatStartFrame(spectrogram: Spectrogram, grid: BeatGrid, beat: number): number {
  const timeSec = grid.firstBeatSec + beat * grid.beatPeriodSec;
  const frame = Math.round(timeSec * spectrogram.frameRate);

  return Math.max(0, Math.min(spectrogram.frameCount, frame));
}

export function percentileOf(values: number[], share: number): number {
  if (values.length === 0) {
    return 0;
  }

  const sorted = [...values].sort((first, second) => first - second);

  return sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * share))];
}

function meanLevel(spectrogram: Spectrogram, from: number, to: number): number {
  let total = 0;

  for (let frame = from; frame < to; frame++) {
    for (let band = 0; band < spectrogram.bandCount; band++) {
      total += bandValue(spectrogram, frame, band);
    }
  }

  return total / Math.max(1, (to - from) * spectrogram.bandCount);
}

/** Each beat's level averaged with its neighbours across a bar centred on it. */
function smoothed(levels: number[]): number[] {
  const half = SMOOTHING_BEATS / 2;

  return levels.map((_, beat) => {
    const from = Math.max(0, beat - half);
    const to = Math.min(levels.length, beat + half);
    let total = 0;

    for (let index = from; index < to; index++) {
      total += levels[index];
    }

    return total / (to - from);
  });
}
