import type { Chart } from "../chart";
import { type Bar, barSeconds, rhythmRepeat } from "./bars";
import type { InspectedNote } from "./timing";

export const BARS_PER_SECTION = 8;
const MIN_NOTES_TO_JUDGE = 4;
const MANY_OFF_BEAT_SHARE = 0.25;
const MANY_FILLER_SHARE = 0.5;
const PATCHY_BELOW_REPEAT = 0.45;

export type SectionProblem = "off beat" | "guessed" | "patchy";

export interface Section {
  startSeconds: number;
  endSeconds: number;
  noteCount: number;
  offBeatShare: number;
  fillerShare: number;
  medianConfidence: number;
  repeat: number | null;
  problems: SectionProblem[];
}

export function splitIntoSections(chart: Chart, bars: Bar[]): Section[] {
  const sections: Section[] = [];

  for (let first = 0; first < bars.length; first += BARS_PER_SECTION) {
    sections.push(measureSection(chart, bars.slice(first, first + BARS_PER_SECTION)));
  }

  return sections;
}

function measureSection(chart: Chart, bars: Bar[]): Section {
  const notes = bars.flatMap((bar) => bar.notes);
  const measured = {
    startSeconds: Math.max(0, bars[0].startSeconds),
    endSeconds: Math.min(chart.lengthSeconds, bars[bars.length - 1].startSeconds + barSeconds(chart)),
    noteCount: notes.length,
    offBeatShare: shareOf(notes, (inspected) => !inspected.onBeat),
    fillerShare: shareOf(notes, (inspected) => inspected.filler),
    medianConfidence: median(notes.map((inspected) => inspected.confidence)),
    repeat: rhythmRepeat(chart, bars),
  };

  return { ...measured, problems: problemsOf(measured) };
}

function problemsOf(section: Omit<Section, "problems">): SectionProblem[] {
  const problems: SectionProblem[] = [];
  if (section.noteCount < MIN_NOTES_TO_JUDGE) {
    return problems;
  }

  if (section.offBeatShare >= MANY_OFF_BEAT_SHARE) problems.push("off beat");
  if (section.fillerShare >= MANY_FILLER_SHARE) problems.push("guessed");
  if (section.repeat !== null && section.repeat < PATCHY_BELOW_REPEAT) problems.push("patchy");
  return problems;
}

function shareOf(notes: InspectedNote[], matches: (inspected: InspectedNote) => boolean): number {
  if (notes.length === 0) {
    return 0;
  }
  return notes.filter(matches).length / notes.length;
}

function median(values: number[]): number {
  if (values.length === 0) {
    return 0;
  }
  const sorted = [...values].sort((first, second) => first - second);
  return sorted[Math.floor(sorted.length / 2)];
}
