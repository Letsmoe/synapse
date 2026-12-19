import type { BeatGrid } from "../dsp/tempo";
import { SLOTS_PER_BEAT } from "./select";

export const TIME_BASE = 480;
export const TICKS_PER_SLOT = TIME_BASE / SLOTS_PER_BEAT;

// A page spans a bar. Fast songs turn the page every half bar instead, so the
// scan line keeps pace with the music rather than crawling through a bar.
const BAR_PAGE_BEATS = 4;
const HALF_BAR_PAGE_BEATS = 2;
const HALF_BAR_PAGES_ABOVE_BPM = 150;

export function beatsPerPageFor(bpm: number): number {
  if (bpm > HALF_BAR_PAGES_ABOVE_BPM) {
    return HALF_BAR_PAGE_BEATS;
  }

  return BAR_PAGE_BEATS;
}

/**
 * Where the scan line turns, in slots from the first beat. Regular pages start
 * on the earliest bar or half-bar line a page of their length turns on, so
 * every turn lands on one. Before it a lead-in page runs bottom to top from the
 * start of the track, at whatever speed reaches the top exactly on that line.
 */
export interface PageTurns {
  /** The start of the track: zero, or before the first beat. */
  leadInSlot: number;
  /** Where the first regular page starts. */
  firstPageSlot: number;
  slotsPerPage: number;
}

export function pageTurnsOf(grid: BeatGrid): PageTurns {
  const beatsPerPage = beatsPerPageFor(grid.bpm);

  return {
    leadInSlot: -offsetTicksOf(grid) / TICKS_PER_SLOT,
    firstPageSlot: (grid.downbeatPhase % beatsPerPage) * SLOTS_PER_BEAT,
    slotsPerPage: beatsPerPage * SLOTS_PER_BEAT,
  };
}

/** Ticks count from the start of the track, slots from the first beat. */
export function offsetTicksOf(grid: BeatGrid): number {
  return Math.round(grid.firstBeatSec / secondsPerTick(grid.bpm));
}

export function secondsPerTick(bpm: number): number {
  return 60 / (bpm * TIME_BASE);
}

/**
 * Where the scan line stands when it reaches a slot: 0 is the top edge of the
 * playfield, 1 the bottom. Notes are static and the beam sweeps, so this is
 * also where the note is drawn, and two notes sharing a y are drawn on top of
 * each other however far apart in time they are.
 *
 * Pages alternate direction, which means the beam folds back at every page
 * boundary. Time is therefore not a proxy for distance up the screen: two
 * notes either side of a fold are seconds apart and at the very same height.
 */
export function scanYAt(slot: number, turns: PageTurns): number {
  if (slot < turns.firstPageSlot) {
    return 1 - (slot - turns.leadInSlot) / (turns.firstPageSlot - turns.leadInSlot);
  }

  const page = pageOfSlot(slot, turns);
  const phase = (slot - turns.firstPageSlot - page * turns.slotsPerPage) / turns.slotsPerPage;

  if (runsDownward(page)) {
    return phase;
  }

  return 1 - phase;
}

export interface ScanYRange {
  from: number;
  to: number;
}

/** The band of playfield a note covers; a hold tail may run through a fold. */
export function scanYRange(fromSlot: number, toSlot: number, turns: PageTurns): ScanYRange {
  const start = scanYAt(fromSlot, turns);
  const end = scanYAt(toSlot, turns);
  const edges = foldEdgesBetween(fromSlot, toSlot, turns);

  return {
    from: Math.min(start, end, ...edges),
    to: Math.max(start, end, ...edges),
  };
}

/** Distance between two bands, zero once they touch. */
export function scanYGap(first: ScanYRange, second: ScanYRange): number {
  return Math.max(0, first.from - second.to, second.from - first.to);
}

/**
 * The extremes a span reaches are the fold points it passes, and a fold is
 * always an edge of the playfield.
 */
function foldEdgesBetween(fromSlot: number, toSlot: number, turns: PageTurns): number[] {
  const firstPage = pageOfSlot(fromSlot, turns);
  const lastPage = pageOfSlot(toSlot, turns);

  if (lastPage <= firstPage) {
    return [];
  }

  if (lastPage - firstPage > 1) {
    return [0, 1];
  }

  if (runsDownward(firstPage)) {
    return [1];
  }

  return [0];
}

/** The lead-in counts as page -1, which like every odd page runs upwards. */
function pageOfSlot(slot: number, turns: PageTurns): number {
  if (slot < turns.firstPageSlot) {
    return -1;
  }

  return Math.floor((slot - turns.firstPageSlot) / turns.slotsPerPage);
}

function runsDownward(page: number): boolean {
  return ((page % 2) + 2) % 2 === 0;
}
