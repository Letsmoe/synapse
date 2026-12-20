import type { Chart, ChartNote, PageEntry } from "../../game/chart";
import { NoteType } from "../../game/types";
import type { Section } from "../dsp/structure";
import type { BeatGrid } from "../dsp/tempo";
import type { AudioAnalysis } from "../analyze";
import { specForDifficulty, type Difficulty, type DifficultySpec } from "./difficulty";
import {
  buildUpHand,
  chainCrowdedClusters,
  isOnRight,
  mirroredX,
  newLayoutState,
  placedFits,
  placeEvents,
  rememberPlaced,
  reserveHold,
  reservePlaced,
  type LayoutState,
  type PlacedNote,
} from "./layout";
import {
  holdClearanceSlots,
  holdSlotsWithin,
  isCalm,
  selectEvents,
  SLOTS_PER_BEAT,
  type NoteEvent,
  type NoteKind,
  type SectionEvents,
} from "./select";
import {
  BAR_PAGE_BEATS,
  beatsPerPageFor,
  HALF_BAR_PAGE_BEATS,
  offsetTicksOf,
  pageTurnsOf,
  pageTurnsWith,
  scanDirectionOf,
  secondsPerTick,
  TICKS_PER_SLOT,
  TIME_BASE,
  type PagedGrid,
  type PageSpeed,
  type PageStretch,
  type PageTurns,
} from "./pageGeometry";

export { beatsPerPageFor, TIME_BASE };

const FALLBACK_BPM = 120;

// Where pages may change speed, a calm section, an intro, a bridge or an outro,
// turns its pages every bar; a louder one turns them every half bar. A section
// too short to settle into keeps the speed before it.
const MIN_PAGE_SPEED_BEATS = 16;

const NOTE_TYPE_BY_KIND: Record<NoteKind, NoteType> = {
  tap: NoteType.Tap,
  hold: NoteType.Hold,
  drag: NoteType.Chain,
};

export function buildChart(analysis: AudioAnalysis, difficulty: Difficulty): Chart {
  if (!analysis.grid) {
    return emptyChart(analysis.durationSec);
  }

  const spec = specForDifficulty(difficulty);
  const grid = { ...analysis.grid, turns: pageTurnsFor(analysis, difficulty) };
  const placed = clampHoldTails(placeAllSections(analysis, grid, spec), spec, grid);

  return {
    bpm: grid.bpm,
    time_base: TIME_BASE,
    start_offset_time: 0,
    length: analysis.durationSec,
    page_list: buildPageList(grid, analysis.durationSec),
    note_list: toNoteList(withShortDrags(placed, spec, grid), offsetTicksOf(grid)),
  };
}

/** Crowded clusters play as short drags wherever the difficulty has drags at all. */
function withShortDrags(placed: PlacedNote[], spec: DifficultySpec, grid: PagedGrid): PlacedNote[] {
  if (!spec.allowDrags) {
    return placed;
  }

  return chainCrowdedClusters(placed, grid, holdClearanceSlots(spec, grid));
}

/**
 * Where the scan line turns. Chaos speeds its pages up through the loud
 * sections and slows them down through the quiet ones; every other difficulty
 * keeps one speed for the whole track.
 */
export function pageTurnsFor(analysis: AudioAnalysis, difficulty: Difficulty): PageTurns {
  const grid = analysis.grid!;
  const steady = [{ fromBeat: 0, beatsPerPage: beatsPerPageFor(grid.bpm) }];

  if (!specForDifficulty(difficulty).changesPageSpeed || analysis.sections.length === 0) {
    return pageTurnsWith(grid, steady);
  }

  return pageTurnsWith(grid, sectionSpeeds(analysis));
}

function sectionSpeeds(analysis: AudioAnalysis): PageSpeed[] {
  return analysis.sections
    .filter((section, index) => index === 0 || section.endBeat - section.startBeat >= MIN_PAGE_SPEED_BEATS)
    .map((section) => ({ fromBeat: section.startBeat, beatsPerPage: sectionPageBeats(section, analysis.loudness) }));
}

function sectionPageBeats(section: Section, loudness: number[]): number {
  if (isCalm(section, loudness)) {
    return BAR_PAGE_BEATS;
  }

  return HALF_BAR_PAGE_BEATS;
}

function emptyChart(durationSec: number): Chart {
  return {
    bpm: FALLBACK_BPM,
    time_base: TIME_BASE,
    start_offset_time: 0,
    length: durationSec,
    page_list: buildPageList(fallbackGrid(durationSec), durationSec),
    note_list: [],
  };
}

function fallbackGrid(durationSec: number): PagedGrid {
  const beatPeriodSec = 60 / FALLBACK_BPM;
  const grid: BeatGrid = {
    bpm: FALLBACK_BPM,
    beatPeriodSec,
    firstBeatSec: 0,
    beatCount: Math.floor(durationSec / beatPeriodSec),
    downbeatPhase: 0,
  };

  return { ...grid, turns: pageTurnsOf(grid) };
}

// ── Sections ────────────────────────────────────────────────────────────────

/**
 * Sections the structure analysis marked as repeats keep the rhythm of the
 * section they repeat, which is what makes a returning chorus recognisable,
 * but never its look. Each return mirrors the latest appearance onto the
 * other hands, or lays the source's notes out afresh, by turns.
 */
interface SectionPlan {
  /** The section this one returns to, or -1 when it is charted from its own music. */
  sourceIndex: number;
  /** How many times the source has come back, counting this one. */
  repeats: number;
}

/** Where a section's music was last charted. */
interface Appearance {
  notes: PlacedNote[];
  section: Section;
}

function placeAllSections(analysis: AudioAnalysis, grid: PagedGrid, spec: DifficultySpec): PlacedNote[] {
  const sectionEvents = selectEvents(analysis.onsetsOnGrid, analysis.swells, analysis.loudness, analysis.sections, spec, grid);
  const plans = planSections(sectionEvents);
  const state = newLayoutState(grid.beatCount);

  const sounding = soundingSlotsOf(analysis);

  state.upcomingSlots = plannedSlots(sectionEvents, plans, sounding);

  const buildUps = reserveBuildUps(sectionEvents, plans, sounding, grid, state);
  const latest: Appearance[] = [];
  const perSection: PlacedNote[][] = [];

  sectionEvents.forEach((entry, index) => {
    state.sectionIndex = index;

    const notes = notesForSection(sectionEvents, plans[index], index, latest, sounding, grid, state);

    latest[appearanceIndex(plans[index], index)] = { notes, section: entry.section };
    perSection.push(notes, buildUps[index]);
  });

  return perSection.flat();
}

function planSections(sectionEvents: SectionEvents[]): SectionPlan[] {
  const repeatCounts = sectionEvents.map(() => 0);

  return sectionEvents.map((entry) => {
    const sourceIndex = entry.section.repeatOfIndex;

    if (sourceIndex < 0 || !canReplay(sectionEvents[sourceIndex], entry)) {
      return { sourceIndex: -1, repeats: 0 };
    }

    repeatCounts[sourceIndex]++;

    return { sourceIndex, repeats: repeatCounts[sourceIndex] };
  });
}

/**
 * A return is charted afresh where it glides and its source does not, or the
 * other way round: a bridge glides wherever its music first came.
 */
function canReplay(source: SectionEvents, entry: SectionEvents): boolean {
  if (isSilent(source)) {
    return false;
  }

  return glides(source) === glides(entry);
}

/** Every note the plans are to play, a replayed section's taken from its source. */
function plannedSlots(sectionEvents: SectionEvents[], plans: SectionPlan[], sounding: Set<number>): number[] {
  return sectionEvents.flatMap((_, index) => {
    return plannedEvents(sectionEvents, plans[index], index, sounding).map((event) => event.slot);
  });
}

function plannedEvents(sectionEvents: SectionEvents[], plan: SectionPlan, index: number, sounding: Set<number>): NoteEvent[] {
  const entry = sectionEvents[index];

  if (plan.sourceIndex < 0) {
    return [...entry.events, ...entry.buildUps];
  }

  const source = sectionEvents[plan.sourceIndex];

  return eventsOnto([...source.events, ...source.buildUps], source.section, entry.section, sounding);
}

function isSilent(entry: SectionEvents): boolean {
  return entry.events.length === 0 && entry.buildUps.length === 0;
}

function glides(entry: SectionEvents): boolean {
  return entry.events.some((event) => event.isGlide);
}

/** Every appearance of the same music is filed under its first one. */
function appearanceIndex(plan: SectionPlan, index: number): number {
  if (plan.sourceIndex < 0) {
    return index;
  }

  return plan.sourceIndex;
}

/**
 * Build-up holds are laid out for the whole track before any other note, so
 * the notes leading into one make way for its tail. A return treats them the
 * way it treats the rest of its notes.
 */
function reserveBuildUps(
  sectionEvents: SectionEvents[],
  plans: SectionPlan[],
  sounding: Set<number>,
  grid: PagedGrid,
  state: LayoutState,
): PlacedNote[][] {
  const latest: Appearance[] = [];

  return sectionEvents.map((entry, index) => {
    const notes = buildUpsForSection(sectionEvents, plans[index], index, latest, sounding, grid, state);

    latest[appearanceIndex(plans[index], index)] = { notes, section: entry.section };

    return notes;
  });
}

function buildUpsForSection(
  sectionEvents: SectionEvents[],
  plan: SectionPlan,
  index: number,
  latest: Appearance[],
  sounding: Set<number>,
  grid: PagedGrid,
  state: LayoutState,
): PlacedNote[] {
  const section = sectionEvents[index].section;

  if (plan.sourceIndex < 0) {
    return reserveHolds(sectionEvents[index].buildUps, 0, grid, state);
  }

  if (plan.repeats % 2 === 1) {
    return mirroredOnto(latest[plan.sourceIndex], section, sounding).filter((note) => reservePlaced(note, grid, state));
  }

  const source = sectionEvents[plan.sourceIndex];

  return reserveHolds(eventsOnto(source.buildUps, source.section, section, sounding), plan.repeats, grid, state);
}

function reserveHolds(events: NoteEvent[], variation: number, grid: PagedGrid, state: LayoutState): PlacedNote[] {
  return events.flatMap((event) => {
    const note = reserveHold(event, buildUpHand(event.slot, grid, variation), grid, state);

    if (!note) return [];

    return [note];
  });
}

function notesForSection(
  sectionEvents: SectionEvents[],
  plan: SectionPlan,
  index: number,
  latest: Appearance[],
  sounding: Set<number>,
  grid: PagedGrid,
  state: LayoutState,
): PlacedNote[] {
  const section = sectionEvents[index].section;

  if (plan.sourceIndex < 0) {
    return placeEvents(sectionEvents[index].events, grid, state);
  }

  if (plan.repeats % 2 === 1) {
    return keepFitting(mirroredOnto(latest[plan.sourceIndex], section, sounding), grid, state);
  }

  const source = sectionEvents[plan.sourceIndex];

  return placeVaried(eventsOnto(source.events, source.section, section, sounding), plan.repeats, grid, state);
}

/**
 * The latest appearance's notes moved onto this section and mirrored onto the
 * other hands, less any hit the music here does not play.
 */
function mirroredOnto(latest: Appearance, section: Section, sounding: Set<number>): PlacedNote[] {
  const shift = (section.startBeat - latest.section.startBeat) * SLOTS_PER_BEAT;
  const endSlot = section.endBeat * SLOTS_PER_BEAT;

  return latest.notes
    .map((note) => shiftNote(mirroredNote(note), shift))
    .filter((note) => lastSlotOf(note) < endSlot)
    .flatMap((note) => soundingNote(note, sounding));
}

/** Slots where the track sounds, in any register. */
function soundingSlotsOf(analysis: AudioAnalysis): Set<number> {
  return new Set(analysis.onsetsOnGrid.map((onset) => Math.round(onset.beatPosition * SLOTS_PER_BEAT)));
}

/**
 * A repeat can differ from its source here and there, so a copied note whose
 * head finds no sound is dropped, and a copied drag keeps only the nodes that
 * do; with no node left it is dropped too.
 */
function soundingNote(note: PlacedNote, sounding: Set<number>): PlacedNote[] {
  if (!sounding.has(note.slot)) {
    return [];
  }

  const dragNodes = note.dragNodes.filter((node) => sounding.has(node.slot));

  if (note.kind === "drag" && dragNodes.length === 0) {
    return [];
  }

  return [{ ...note, dragNodes }];
}

function soundingEvent(event: NoteEvent, sounding: Set<number>): NoteEvent[] {
  if (!sounding.has(event.slot)) {
    return [];
  }

  const kept = event.dragNodeSlots.flatMap((offset, index) => {
    if (!sounding.has(event.slot + offset)) return [];

    return [index];
  });

  if (event.kind === "drag" && kept.length === 0) {
    return [];
  }

  const dragNodeSlots = kept.map((index) => event.dragNodeSlots[index]);
  const dragPitches = event.dragPitches.filter((_, index) => index === 0 || kept.includes(index - 1));

  return [{ ...event, dragNodeSlots, dragPitches }];
}

/** The source's events moved onto this section, less any hit the music here does not play. */
function eventsOnto(events: NoteEvent[], sourceSection: Section, section: Section, sounding: Set<number>): NoteEvent[] {
  const shift = (section.startBeat - sourceSection.startBeat) * SLOTS_PER_BEAT;
  const endSlot = section.endBeat * SLOTS_PER_BEAT;

  return events
    .map((event) => ({ ...event, slot: event.slot + shift }))
    .filter((event) => lastEventSlotOf(event) < endSlot)
    .flatMap((event) => soundingEvent(event, sounding));
}

/** Laid out with the hands and clusters moved, so the notes land somewhere new. */
function placeVaried(events: NoteEvent[], variation: number, grid: PagedGrid, state: LayoutState): PlacedNote[] {
  state.variation = variation;

  const notes = placeEvents(events, grid, state);

  state.variation = 0;

  return notes;
}

function lastEventSlotOf(event: NoteEvent): number {
  const nodes = event.dragNodeSlots;

  if (nodes.length > 0) {
    return event.slot + nodes[nodes.length - 1];
  }

  return event.slot + event.durationSlots;
}

function mirroredNote(note: PlacedNote): PlacedNote {
  return {
    ...note,
    xs: note.xs.map(mirroredX),
    dragNodes: note.dragNodes.map((node) => ({ ...node, x: mirroredX(node.x) })),
  };
}

/**
 * The replay is verbatim, so its opening can land on top of whatever the
 * previous section ended with. Those few notes are dropped rather than moved,
 * which would break the very repetition the replay exists for.
 */
function keepFitting(notes: PlacedNote[], grid: PagedGrid, state: LayoutState): PlacedNote[] {
  const kept: PlacedNote[] = [];

  for (const note of notes) {
    if (!placedFits(note, grid, state)) continue;

    rememberPlaced(note, grid, state);
    kept.push(note);
  }

  return kept;
}

function lastSlotOf(note: PlacedNote): number {
  const nodes = note.dragNodes;

  if (nodes.length > 0) {
    return nodes[nodes.length - 1].slot;
  }

  return note.slot + note.durationSlots;
}

function shiftNote(note: PlacedNote, shift: number): PlacedNote {
  return {
    ...note,
    slot: note.slot + shift,
    dragNodes: note.dragNodes.map((node) => ({ ...node, slot: node.slot + shift })),
  };
}

/**
 * Note selection runs per section, so a hold at the end of one section cannot
 * see the first note of the next and a replayed section can land in front of a
 * different note than its source did. Tails are therefore trimmed once at the
 * end, where the whole chart is visible.
 */
function clampHoldTails(
  placed: PlacedNote[],
  spec: DifficultySpec,
  grid: BeatGrid,
): PlacedNote[] {
  const sorted = [...placed].sort((first, second) => first.slot - second.slot);
  const clearance = holdClearanceSlots(spec, grid);

  return sorted.map((note, index) => {
    if (note.kind !== "hold") return note;

    return clampHold(note, nextClash(sorted, index), clearance);
  });
}

/** The first later note the holding hand would have to play. */
function nextClash(sorted: PlacedNote[], index: number): PlacedNote | undefined {
  const hold = sorted[index];

  for (let later = index + 1; later < sorted.length; later++) {
    if (sorted[later].slot > hold.slot && clashesWith(hold, sorted, later)) return sorted[later];
  }

  return undefined;
}

/**
 * A lone single tap on the far side is the free hand's to play. Anything else,
 * or anything at all under a held pair, needs the holding hand.
 */
function clashesWith(hold: PlacedNote, sorted: PlacedNote[], index: number): boolean {
  const other = sorted[index];

  if (hold.xs.length > 1 || other.xs.length > 1 || other.kind !== "tap") {
    return true;
  }

  if (sharesItsSlot(sorted, index)) {
    return true;
  }

  return isOnRight(other.xs[0]) === isOnRight(hold.xs[0]);
}

function sharesItsSlot(sorted: PlacedNote[], index: number): boolean {
  const slot = sorted[index].slot;
  const before = sorted[index - 1];
  const after = sorted[index + 1];

  return (before !== undefined && before.slot === slot) || (after !== undefined && after.slot === slot);
}

function clampHold(note: PlacedNote, next: PlacedNote | undefined, clearance: number): PlacedNote {
  if (!next) {
    return note;
  }

  const durationSlots = holdSlotsWithin(note.slot, Math.min(note.durationSlots, next.slot - note.slot - clearance));

  if (durationSlots <= 0) {
    return { ...note, kind: "tap", durationSlots: 0 };
  }

  return { ...note, durationSlots };
}

// ── Chart assembly ──────────────────────────────────────────────────────────

function toNoteList(placed: PlacedNote[], offsetTicks: number): ChartNote[] {
  const notes = placed.flatMap((note) => toChartNotes(note, offsetTicks));

  notes.sort((first, second) => startTickOf(first) - startTickOf(second));
  notes.forEach((note, index) => {
    note.id = index;
  });

  return notes;
}

function startTickOf(note: ChartNote): number {
  if (note.nodes && note.nodes.length > 0) {
    return note.nodes[0].tick;
  }

  return note.tick!;
}

function toChartNotes(note: PlacedNote, offsetTicks: number): ChartNote[] {
  const tick = offsetTicks + note.slot * TICKS_PER_SLOT;

  if (note.kind === "drag") {
    return [dragNote(note, tick, offsetTicks)];
  }

  return note.xs.map((x) => memberNote(note, tick, x));
}

/** A held pair holds both members, one under each hand. */
function memberNote(note: PlacedNote, tick: number, x: number): ChartNote {
  return {
    type: NOTE_TYPE_BY_KIND[note.kind],
    tick,
    x,
    duration: note.durationSlots * TICKS_PER_SLOT,
  };
}

function dragNote(note: PlacedNote, tick: number, offsetTicks: number): ChartNote {
  const head = { tick, x: note.xs[0], duration: 0 };
  const tail = note.dragNodes.map((node) => ({
    tick: offsetTicks + node.slot * TICKS_PER_SLOT,
    x: node.x,
    duration: 0,
  }));

  return { type: NoteType.Chain, nodes: [head, ...tail] };
}

// ── Pages ───────────────────────────────────────────────────────────────────

/**
 * Every page turns on a bar line, or a half-bar line when pages are half a bar.
 * The lead-in page runs bottom to top so the scan line reaches the top exactly
 * on the first of them, where the first regular top to bottom page takes over.
 */
function buildPageList(grid: PagedGrid, durationSec: number): PageEntry[] {
  const turns = grid.turns;
  const offsetTicks = offsetTicksOf(grid);
  const totalTicks = Math.floor(durationSec / secondsPerTick(grid.bpm));
  const firstPageTick = offsetTicks + turns.firstPageSlot * TICKS_PER_SLOT;
  const pages: PageEntry[] = [];

  if (firstPageTick > 0) {
    pages.push({ start_tick: 0, end_tick: firstPageTick, scan_line_direction: 1 });
  }

  turns.stretches.forEach((stretch, index) => {
    const next = turns.stretches[index + 1];
    let endTick = totalTicks;

    if (next) endTick = Math.min(totalTicks, offsetTicks + next.fromSlot * TICKS_PER_SLOT);

    pages.push(...stretchPages(stretch, offsetTicks, endTick));
  });

  return pages;
}

function stretchPages(stretch: PageStretch, offsetTicks: number, endTick: number): PageEntry[] {
  const ticksPerPage = stretch.slotsPerPage * TICKS_PER_SLOT;
  const pages: PageEntry[] = [];
  let page = stretch.firstPage;

  for (let tick = offsetTicks + stretch.fromSlot * TICKS_PER_SLOT; tick < endTick; tick += ticksPerPage) {
    pages.push({ start_tick: tick, end_tick: tick + ticksPerPage, scan_line_direction: scanDirectionOf(page) });
    page++;
  }

  return pages;
}
