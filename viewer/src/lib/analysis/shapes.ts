import { BEATS_PER_BAR, type Chart, type Note } from "../chart";

// Mirrors the run rules of generator/src/chart/patterns.cpp.
const SLOTS_PER_BEAT = 12;
const SLOTS_PER_PAGE = SLOTS_PER_BEAT * BEATS_PER_BAR;
const MIN_RUN_NOTES = 3;
const MAX_RUN_GAP_SLOTS = SLOTS_PER_BEAT;
const MAX_SWEEP_GAP_SLOTS = SLOTS_PER_BEAT / 2;
const MIN_SPIRAL_NOTES = 5;

const EVEN_STEP_TOLERANCE = 0.03;
const MIRROR_TOLERANCE = 0.04;
const MIN_MIRRORED_NOTES = 3;
const MIN_MIRRORED_SHARE = 0.75;

export type ShapeKind = "stairs" | "sweep" | "zigzag" | "spiral" | "mirror" | "uneven";
export const SHAPE_KINDS: ShapeKind[] = ["stairs", "sweep", "zigzag", "spiral", "mirror", "uneven"];

export interface Shape {
  kind: ShapeKind;
  startSeconds: number;
  endSeconds: number;
  noteCount: number;
}

interface SlottedNote {
  note: Note;
  slot: number;
}

/** Evenly timed runs by the shape they draw, and page pairs that mirror each other, in song order. */
export function findShapes(chart: Chart): Shape[] {
  const notes = chart.notes.map((note) => ({ note, slot: slotOf(chart, note.startSeconds) }));
  const shapes = [...findRuns(notes).map(shapeOfRun), ...findMirroredPages(notes)];
  return shapes.sort((first, second) => first.startSeconds - second.startSeconds);
}

function slotOf(chart: Chart, seconds: number): number {
  return Math.round(((seconds - chart.firstBeatSeconds) / chart.beatSeconds) * SLOTS_PER_BEAT);
}

function pageOf(slotted: SlottedNote): number {
  return Math.floor(slotted.slot / SLOTS_PER_PAGE);
}

// ── Runs ─────────────────────────────────────────────────────────────────────

function findRuns(notes: SlottedNote[]): SlottedNote[][] {
  const runs: SlottedNote[][] = [];
  let begin = 0;

  while (begin < notes.length) {
    const end = runEnd(notes, begin);
    if (end - begin >= MIN_RUN_NOTES) runs.push(notes.slice(begin, end));
    begin = end;
  }

  return runs;
}

function runEnd(notes: SlottedNote[], begin: number): number {
  if (begin + 1 >= notes.length || !canBeInRun(notes, begin)) {
    return begin + 1;
  }
  const gap = notes[begin + 1].slot - notes[begin].slot;
  if (gap > MAX_RUN_GAP_SLOTS) {
    return begin + 1;
  }

  let end = begin + 1;
  while (end < notes.length && canBeInRun(notes, end) && continuesRun(notes, begin, end, gap)) {
    end++;
  }
  return end;
}

/** Only taps and flicks with their moment to themselves form runs. */
function canBeInRun(notes: SlottedNote[], index: number): boolean {
  const { note, slot } = notes[index];
  const sharesMoment = notes[index - 1]?.slot === slot || notes[index + 1]?.slot === slot;
  return (note.kind === "tap" || note.kind === "flick") && !sharesMoment;
}

function continuesRun(notes: SlottedNote[], begin: number, index: number, gap: number): boolean {
  return notes[index].slot - notes[index - 1].slot === gap && pageOf(notes[index]) === pageOf(notes[begin]);
}

function shapeOfRun(run: SlottedNote[]): Shape {
  return {
    kind: kindOfRun(run),
    startSeconds: run[0].note.startSeconds,
    endSeconds: run[run.length - 1].note.startSeconds,
    noteCount: run.length,
  };
}

function kindOfRun(run: SlottedNote[]): ShapeKind {
  const steps = differences(run.map(({ note }) => note.x));
  const lengths = steps.map(Math.abs);
  const turns = differences(steps.map(Math.sign)).filter((change) => change !== 0).length;
  const isEven = Math.max(...lengths) - Math.min(...lengths) < EVEN_STEP_TOLERANCE;

  if (isEven && turns <= 1) {
    return evenRunKind(run);
  }
  if (turns < steps.length - 1) {
    return "uneven";
  }
  if (run.length >= MIN_SPIRAL_NOTES && !isEven && growsOrShrinks(lengths)) {
    return "spiral";
  }
  return "zigzag";
}

function evenRunKind(run: SlottedNote[]): ShapeKind {
  if (run[1].slot - run[0].slot <= MAX_SWEEP_GAP_SLOTS) {
    return "sweep";
  }
  return "stairs";
}

function differences(values: number[]): number[] {
  return values.slice(1).map((value, index) => value - values[index]);
}

function growsOrShrinks(lengths: number[]): boolean {
  const changes = differences(lengths);
  return changes.every((change) => change > 0) || changes.every((change) => change < 0);
}

// ── Mirrored pages ───────────────────────────────────────────────────────────

/** Pages answer each other in pairs, counted from the first beat. */
function findMirroredPages(notes: SlottedNote[]): Shape[] {
  const notesOfPage = Map.groupBy(notes, pageOf);
  const shapes: Shape[] = [];

  for (const [page, call] of notesOfPage) {
    const answer = notesOfPage.get(page + 1);
    if (page % 2 !== 0 || !answer || !isMirrored(call, answer)) continue;
    shapes.push({
      kind: "mirror",
      startSeconds: call[0].note.startSeconds,
      endSeconds: answer[answer.length - 1].note.startSeconds,
      noteCount: call.length + answer.length,
    });
  }

  return shapes;
}

function isMirrored(call: SlottedNote[], answer: SlottedNote[]): boolean {
  const mirrored = answer.filter((note) => call.some((other) => isMirrorImage(other, note)));
  const noteCount = Math.max(call.length, answer.length);
  return mirrored.length >= MIN_MIRRORED_NOTES && mirrored.length / noteCount >= MIN_MIRRORED_SHARE;
}

function isMirrorImage(first: SlottedNote, second: SlottedNote): boolean {
  const sameMoment = second.slot - first.slot === SLOTS_PER_PAGE;
  return sameMoment && Math.abs(first.note.x + second.note.x - 1) < MIRROR_TOLERANCE;
}
