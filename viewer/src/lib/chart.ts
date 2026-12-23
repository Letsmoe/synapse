import type { ChartFile, ChartNoteFile, ModelNoteFile } from "./api";

export type NoteKind = "tap" | "flick" | "hold" | "chain";

export interface Page {
  startSeconds: number;
  endSeconds: number;
  /** -1 when the scan line runs from top to bottom, 1 from bottom to top. */
  direction: number;
}

/** A moment of a note on the playfield; y is where the scan line stands then, 0 at the top. */
export interface NotePoint {
  seconds: number;
  x: number;
  y: number;
  pageIndex: number;
}

export interface Note {
  kind: NoteKind;
  startSeconds: number;
  endSeconds: number;
  x: number;
  /** The head, then a hold's release or a chain's further nodes. */
  points: NotePoint[];
}

export interface Chart {
  bpm: number;
  /** Length of a beat of the song. Dense charts run at double tempo to get more room on screen. */
  beatSeconds: number;
  /** The first page turn that starts a bar. */
  firstBeatSeconds: number;
  lengthSeconds: number;
  pages: Page[];
  notes: Note[];
}

export const BEATS_PER_BAR = 4;
const NOTE_KINDS: NoteKind[] = ["tap", "flick", "hold", "chain"];
// The generator fits tempos below this; anything faster is a doubled one.
const DOUBLED_FROM_BPM = 180;
const DOWNWARD = -1;

export function prepareChart(file: ChartFile): Chart {
  const secondsPerTick = 60 / (file.bpm * file.time_base);
  const pages = file.page_list.map((page) => ({
    startSeconds: page.start_tick * secondsPerTick,
    endSeconds: page.end_tick * secondsPerTick,
    direction: page.scan_line_direction,
  }));
  const notes = file.note_list.map((note) => prepareNote(note, secondsPerTick, pages));

  return {
    bpm: file.bpm,
    beatSeconds: songBeatSeconds(file.bpm),
    firstBeatSeconds: firstBeatOf(pages),
    lengthSeconds: file.length,
    pages,
    notes: notes.sort((first, second) => first.startSeconds - second.startSeconds),
  };
}

/** The notes where the model put them, on the pages of the finished chart. */
export function withModelPlacement(chart: Chart, modelNotes: ModelNoteFile[]): Chart {
  return { ...chart, notes: modelNotes.map((note) => modelNote(note, chart.pages)) };
}

function songBeatSeconds(bpm: number): number {
  if (bpm >= DOUBLED_FROM_BPM) {
    return 120 / bpm;
  }
  return 60 / bpm;
}

function firstBeatOf(pages: Page[]): number {
  const firstPage = pages.find((page) => page.direction === DOWNWARD);
  if (!firstPage) {
    return 0;
  }
  return firstPage.startSeconds;
}

function prepareNote(note: ChartNoteFile, secondsPerTick: number, pages: Page[]): Note {
  if (note.nodes) {
    const nodes = note.nodes.map((node) => notePoint(node.tick * secondsPerTick, node.x, pages));
    return noteThrough("chain", nodes);
  }

  const kind = NOTE_KINDS[note.type];
  const head = notePoint(note.tick * secondsPerTick, note.x, pages);
  if (kind !== "hold") {
    return noteThrough(kind, [head]);
  }
  return noteThrough(kind, [head, notePoint((note.tick + note.duration) * secondsPerTick, note.x, pages)]);
}

function modelNote(note: ModelNoteFile, pages: Page[]): Note {
  const kind = NOTE_KINDS[note.type];
  if (kind === "chain" && note.path_x.length > 1) {
    const step = note.duration_seconds / (note.path_x.length - 1);
    return noteThrough(kind, note.path_x.map((x, index) => notePoint(note.seconds + index * step, x, pages)));
  }

  const head = notePoint(note.seconds, note.x, pages);
  if (kind !== "hold") {
    return noteThrough(kind, [head]);
  }
  return noteThrough(kind, [head, notePoint(note.seconds + note.duration_seconds, note.x, pages)]);
}

function noteThrough(kind: NoteKind, points: NotePoint[]): Note {
  return {
    kind,
    startSeconds: points[0].seconds,
    endSeconds: points[points.length - 1].seconds,
    x: points[0].x,
    points,
  };
}

function notePoint(seconds: number, x: number, pages: Page[]): NotePoint {
  const pageIndex = pageIndexAt(seconds, pages);
  return { seconds, x, pageIndex, y: scanLineY(seconds, pages[pageIndex]) };
}

export function pageIndexAt(seconds: number, pages: Page[]): number {
  let low = 0;
  let high = pages.length - 1;

  while (low < high) {
    const middle = Math.floor((low + high) / 2);
    if (seconds < pages[middle].endSeconds) {
      high = middle;
    } else {
      low = middle + 1;
    }
  }

  return low;
}

export function scanLineY(seconds: number, page: Page): number {
  const progress = (seconds - page.startSeconds) / (page.endSeconds - page.startSeconds);
  const clamped = Math.min(1, Math.max(0, progress));
  if (page.direction === DOWNWARD) {
    return clamped;
  }
  return 1 - clamped;
}
