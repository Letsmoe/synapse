import type { BeatGrid } from "../dsp/tempo";

/** Every grid position is a whole number of twelfths, the common denominator of 1/3 and 1/4. */
export const SLOTS_PER_BEAT = 12;
export const TIME_BASE = 480;
export const TICKS_PER_SLOT = TIME_BASE / SLOTS_PER_BEAT;

// A page spans a bar. Fast songs turn the page every half bar instead, so the
// scan line keeps pace with the music rather than crawling through a bar.
export const BAR_PAGE_BEATS = 4;
export const HALF_BAR_PAGE_BEATS = 2;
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
  /** Runs of pages of one length, in order; the first starts at firstPageSlot. */
  stretches: PageStretch[];
}

export interface PageStretch {
  fromSlot: number;
  /** The index of the stretch's first page. */
  firstPage: number;
  slotsPerPage: number;
}

/** From fromBeat on, pages last beatsPerPage beats. */
export interface PageSpeed {
  fromBeat: number;
  beatsPerPage: number;
}

/** The beat grid a chart is laid out on, with the pages the scan line turns on. */
export interface PagedGrid extends BeatGrid {
  turns: PageTurns;
}

export function pageTurnsOf(grid: BeatGrid): PageTurns {
  return pageTurnsWith(grid, [{ fromBeat: 0, beatsPerPage: beatsPerPageFor(grid.bpm) }]);
}

/**
 * Pages at each speed from its beat on. The first speed sets the first page;
 * each later one takes over on the first bar line at or after its beat, which
 * pages of every length turn on.
 */
export function pageTurnsWith(grid: BeatGrid, speeds: PageSpeed[]): PageTurns {
  const firstBeatsPerPage = speeds[0].beatsPerPage;
  const firstPageSlot = (grid.downbeatPhase % firstBeatsPerPage) * SLOTS_PER_BEAT;
  const stretches = [{ fromSlot: firstPageSlot, firstPage: 0, slotsPerPage: firstBeatsPerPage * SLOTS_PER_BEAT }];

  for (const speed of speeds.slice(1)) {
    addStretch(stretches, barLineFrom(speed.fromBeat, grid) * SLOTS_PER_BEAT, speed.beatsPerPage * SLOTS_PER_BEAT);
  }

  return { leadInSlot: -offsetTicksOf(grid) / TICKS_PER_SLOT, firstPageSlot, stretches };
}

function addStretch(stretches: PageStretch[], fromSlot: number, slotsPerPage: number): void {
  const last = stretches[stretches.length - 1];

  if (fromSlot <= last.fromSlot || slotsPerPage === last.slotsPerPage) {
    return;
  }

  const firstPage = last.firstPage + (fromSlot - last.fromSlot) / last.slotsPerPage;

  stretches.push({ fromSlot, firstPage, slotsPerPage });
}

/** The first bar line at or after a beat. */
export function barLineFrom(beat: number, grid: BeatGrid): number {
  const bars = Math.ceil((beat - grid.downbeatPhase) / BAR_PAGE_BEATS);

  return grid.downbeatPhase + bars * BAR_PAGE_BEATS;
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

  const stretch = stretchAt(slot, turns);
  const pageInStretch = Math.floor((slot - stretch.fromSlot) / stretch.slotsPerPage);
  const phase = (slot - stretch.fromSlot - pageInStretch * stretch.slotsPerPage) / stretch.slotsPerPage;

  if (runsDownward(stretch.firstPage + pageInStretch)) {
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

/** Consecutive slots grouped by the page they fall on. */
export function slotsByPage(slots: number[], turns: PageTurns): number[][] {
  const groups: number[][] = [];
  let lastPage = Number.NaN;

  for (const slot of slots) {
    const page = pageOfSlot(slot, turns);

    if (page !== lastPage) groups.push([]);

    groups[groups.length - 1].push(slot);
    lastPage = page;
  }

  return groups;
}

/** The lead-in counts as page -1, which like every odd page runs upwards. */
export function pageOfSlot(slot: number, turns: PageTurns): number {
  if (slot < turns.firstPageSlot) {
    return -1;
  }

  const stretch = stretchAt(slot, turns);

  return stretch.firstPage + Math.floor((slot - stretch.fromSlot) / stretch.slotsPerPage);
}

/** How long the page a slot falls on lasts; the lead-in counts as a page of the first length. */
export function slotsPerPageAt(slot: number, turns: PageTurns): number {
  return stretchAt(slot, turns).slotsPerPage;
}

/** The scan line runs top to bottom on even pages, bottom to top on odd ones and the lead-in. */
export function scanDirectionOf(page: number): number {
  if (runsDownward(page)) {
    return -1;
  }

  return 1;
}

function stretchAt(slot: number, turns: PageTurns): PageStretch {
  let found = turns.stretches[0];

  for (const stretch of turns.stretches) {
    if (stretch.fromSlot <= slot) found = stretch;
  }

  return found;
}

function runsDownward(page: number): boolean {
  return ((page % 2) + 2) % 2 === 0;
}
