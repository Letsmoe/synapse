import { BEATS_PER_BAR, type Chart } from "../chart";
import type { ConfidencePeak, InspectedNote } from "./timing";

// A note a hair before the bar line belongs to the bar it starts.
const BAR_LINE_TOLERANCE_SECONDS = 0.03;
const EIGHTHS_PER_BAR = BEATS_PER_BAR * 2;
// Rhythms often alternate between two bars, so a bar is compared with the one two later.
const REPEAT_DISTANCE_BARS = 2;

export interface Bar {
  index: number;
  startSeconds: number;
  notes: InspectedNote[];
  peaks: ConfidencePeak[];
}

export function barSeconds(chart: Chart): number {
  return chart.beatSeconds * BEATS_PER_BAR;
}

export function barIndexAt(chart: Chart, seconds: number): number {
  return Math.floor((seconds - chart.firstBeatSeconds + BAR_LINE_TOLERANCE_SECONDS) / barSeconds(chart));
}

/** Every bar of the song, from the incomplete one before the first beat if there is one. */
export function splitIntoBars(chart: Chart, notes: InspectedNote[], peaks: ConfidencePeak[]): Bar[] {
  const firstIndex = barIndexAt(chart, 0);
  const lastIndex = barIndexAt(chart, chart.lengthSeconds);
  const bars: Bar[] = [];

  for (let index = firstIndex; index <= lastIndex; index++) {
    bars.push({ index, startSeconds: chart.firstBeatSeconds + index * barSeconds(chart), notes: [], peaks: [] });
  }
  for (const inspected of notes) {
    bars[barIndexAt(chart, inspected.note.startSeconds) - firstIndex]?.notes.push(inspected);
  }
  for (const peak of peaks) {
    bars[barIndexAt(chart, peak.seconds) - firstIndex]?.peaks.push(peak);
  }

  return bars;
}

/** Where in its bar a moment lies: 0 at the bar line, 1 at the next. */
export function positionInBar(chart: Chart, bar: Bar, seconds: number): number {
  return (seconds - bar.startSeconds) / barSeconds(chart);
}

/** How much of the rhythm returns two bars later, 0 to 1; null when there is nothing to compare. */
export function rhythmRepeat(chart: Chart, bars: Bar[]): number | null {
  const overlaps: number[] = [];

  for (let index = 0; index + REPEAT_DISTANCE_BARS < bars.length; index++) {
    const overlap = rhythmOverlap(rhythmOf(chart, bars[index]), rhythmOf(chart, bars[index + REPEAT_DISTANCE_BARS]));
    if (overlap !== null) overlaps.push(overlap);
  }

  if (overlaps.length === 0) {
    return null;
  }
  return overlaps.reduce((sum, overlap) => sum + overlap, 0) / overlaps.length;
}

/** The eighths of the bar that carry a note. */
function rhythmOf(chart: Chart, bar: Bar): Set<number> {
  return new Set(bar.notes.map(({ note }) => Math.round(positionInBar(chart, bar, note.startSeconds) * EIGHTHS_PER_BAR)));
}

function rhythmOverlap(first: Set<number>, second: Set<number>): number | null {
  const either = new Set([...first, ...second]);
  if (either.size === 0) {
    return null;
  }
  return [...first].filter((eighth) => second.has(eighth)).length / either.size;
}
