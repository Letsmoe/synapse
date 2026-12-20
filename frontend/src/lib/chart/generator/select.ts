import type { Voice } from "../dsp/onsets";
import type { Section } from "../dsp/structure";
import type { Swell } from "../dsp/swells";
import type { BeatGrid } from "../dsp/tempo";
import type { DifficultySpec } from "./difficulty";
import { barLineFrom, pageOfSlot, pageTurnsOf, slotsByPage, slotsPerPageAt, SLOTS_PER_BEAT } from "./pageGeometry";
import type { GridOnset } from "./quantize";

export { SLOTS_PER_BEAT };

const SLOTS_PER_HALF_BAR = SLOTS_PER_BEAT * 2;

const VOICE_PRIORITY: Record<Voice, number> = {
  low: 1,
  mid: 0.95,
  high: 0.8,
};

const SUBDIVISION_PRIORITY: Record<number, number> = {
  1: 1.15,
  2: 1,
  3: 0.85,
  4: 0.8,
};

export const MIN_HOLD_BEATS = 0.75;
const MAX_HOLD_BEATS = 4;
// Hold tails end on a half-beat line, where the music lets go of a note.
const HOLD_END_GRID_SLOTS = SLOTS_PER_BEAT / 2;

// A hold ties up a hand until it releases, and releasing then tapping again
// takes longer than tapping twice, so this floor applies at every difficulty.
// Without it back to back holds are unplayable at the faster settings.
export const HOLD_RELEASE_SEC = 0.18;
// A loud mix saturates every register's strength, so strength alone would put a
// third note on every beat of a drop. Three at once is kept for the hit that
// opens a section, with all three registers landing hard together.
const TRIPLE_CHORD_STRENGTH = 2.4;
const SECTION_OPENING_SLOTS = SLOTS_PER_BEAT;
// Onset detection turns up the odd weak blip in a decay or a room tail. They
// are not hits a player can hear, so they never earn a note however much room
// the budget has left.
const MIN_ONSET_STRENGTH = 0.5;
// Each page earns notes in proportion to how much is going on: the full
// density where the track is loudest, down to this share of it where it is
// quietest.
const QUIET_DENSITY = 0.2;
// Following a drag is half the work of tapping a note.
const DRAG_NODE_COST = 0.5;
// A build-up is charted as densely as the loudest part of the track, however
// quietly it starts: the free hand's column or ladder is what carries it.
const BUILD_UP_DENSITY = 1;

// Drags follow a stream in the mid or high register. The low register is the
// kick, which the other hand keeps tapping underneath.
const DRAG_VOICES: Voice[] = ["mid", "high"];
// A sweep follows eighths or anything faster. Sparser nodes read as separate
// notes joined by a line rather than as one gesture.
const MAX_SWEEP_SPACING_SLOTS = SLOTS_PER_BEAT / 2;
// A busy mix masks notes of a stream around every drum hit, so a stream
// carries on across a gap of up to a beat as long as it stays on its own step.
// It must still average more than one note a beat: an eighth stream with a
// note lost to every other drum hit keeps 1.25, offbeats alone are a rhythm
// at 1.
const MAX_STREAM_GAP_SLOTS = SLOTS_PER_BEAT;
const MIN_STREAM_NOTES_PER_BEAT = 1.2;
// A sweep follows a stream for up to two pages, through the page turn between
// them, so a long run reads as one gesture rather than a string of short ones.
const SWEEP_WINDOW_PAGES = 2;
// Shorter than a page, a run is a fill rather than a texture.
const MIN_SWEEP_PAGES = 1;
// Sweeps go on every window of a stream if they fit the section's allowance,
// else on every second one, and so on, so they come back on a steady rhythm.
const SWEEP_PERIODS_WINDOWS = [1, 2, 4, 8];
// A sweep takes at most this share of its page's notes and leaves the rest to
// the free hand. On a quieter page it keeps every second step of its stream,
// or every fourth, until it fits, but never thins below what draws its arc.
const SWEEP_PAGE_SHARE = 0.7;
const MIN_SWEEP_NODES_PER_PAGE = 3;
// Where the track is this loud a stream in each register gets its own sweep,
// one for each hand, and a lone sweep may cross the whole playfield.
const LOUD_SWEEP_LEVEL = 0.9;
// Two registers sharing this share of their notes are one instrument heard in
// both, which one hand sweeps, rather than two streams for two hands.
const SAME_STREAM_SHARE = 0.7;
// A slide is two or three sixteenths or triplets that lead into a beat.
const MAX_SLIDE_SPACING_SLOTS = SLOTS_PER_BEAT / 3;
const MIN_SLIDE_NOTES = 2;
const MAX_SLIDE_NOTES = 3;
// Through a bridge the higher difficulties glide: long drags that carry a hand
// slowly across whole pages, a node on each beat, half the pace of the eighths
// a sweep follows. A glide takes two bars of one register from a bar line,
// where that register sounds on most of their beats.
const GLIDE_BEATS = 8;
const GLIDE_MIN_NODES = 6;

// A section quieter than this on average is an intro, a bridge or an outro.
const CALM_SECTION_LOUDNESS = 0.5;

// One hand cannot tap faster than this. It is all the free hand gets under a
// drag or a build-up hold, and what makes a fast run alternate hands.
export const ONE_HAND_MIN_SEC = 0.16;

// A build-up hold runs at most this long; past it the free hand has carried
// the chart alone for long enough.
const MAX_SWELL_HOLD_BEATS = 16;
const MIN_SWELL_HOLD_BEATS = 4;

export type NoteKind = "tap" | "hold" | "drag";

/**
 * How far across the playfield a drag may run: its hand's own half, the whole
 * playfield for a lone sweep in a loud passage, or the outer part of its half
 * for one of two sweeps played at once.
 */
export type DragReach = "half" | "whole" | "pair";

export interface NoteEvent {
  slot: number;
  kind: NoteKind;
  voice: Voice;
  strength: number;
  /** Hold length in slots; zero for taps and drags. */
  durationSlots: number;
  chordSize: number;
  /** Slot offsets of the drag's trailing nodes, relative to slot. */
  dragNodeSlots: number[];
  /** Pitch within the register, 0..1, at the drag's head and at each node; empty for other notes. */
  dragPitches: number[];
  reach: DragReach;
  /** Whether the drag glides through a bridge, bowing across every page whatever its nodes. */
  isGlide: boolean;
}

export interface SectionEvents {
  section: Section;
  /** Long holds over a swell, which the layout reserves before anything else. */
  buildUps: NoteEvent[];
  events: NoteEvent[];
}

/**
 * Selection counts pages at the track's steady speed: where chaos turns its
 * pages faster or slower, that changes how the chart reads, not what it plays.
 */
export function selectEvents(
  quantized: GridOnset[],
  swells: Swell[],
  loudness: number[],
  sections: Section[],
  spec: DifficultySpec,
  grid: BeatGrid,
): SectionEvents[] {
  return sections.map((section, index) => {
    return selectSectionEvents(quantized, swells, loudness, section, isBridge(sections, index, loudness), spec, grid);
  });
}

/** Whether a section is quiet on average: an intro, a bridge or an outro. */
export function isCalm(section: Section, loudness: number[]): boolean {
  let total = 0;

  for (let beat = section.startBeat; beat < section.endBeat; beat++) {
    total += loudnessAt(loudness, beat);
  }

  return total / (section.endBeat - section.startBeat) < CALM_SECTION_LOUDNESS;
}

/** A quiet section with louder music both before and after it, unlike an intro or an outro. */
function isBridge(sections: Section[], index: number, loudness: number[]): boolean {
  if (!isCalm(sections[index], loudness)) {
    return false;
  }

  const isLoud = (section: Section) => !isCalm(section, loudness);

  return sections.slice(0, index).some(isLoud) && sections.slice(index + 1).some(isLoud);
}

/** How loud the section is beat by beat, the notes that earns each of its pages, and whether it is a bridge. */
interface SectionDynamics {
  loudness: number[];
  quotas: PageQuotas;
  isBridge: boolean;
}

/**
 * Build-up holds and drags are planned first, since each claims a hand for a
 * stretch; taps then fill each page's quota from what is left, including drum
 * hits under them, which the other hand plays.
 */
function selectSectionEvents(
  quantized: GridOnset[],
  swells: Swell[],
  loudness: number[],
  section: Section,
  isBridge: boolean,
  spec: DifficultySpec,
  grid: BeatGrid,
): SectionEvents {
  const candidates = candidatesFor(quantized, section, spec);
  const swellHolds = planSwellHolds(swells, section, spec, grid);
  const dynamics = { loudness, quotas: pageQuotas(section, loudness, swellHolds.spans, spec, grid), isBridge };
  const drags = planDrags(candidates, swellHolds, section, dynamics, spec, grid);
  const tapCandidates = candidates.filter((onset) => !drags.claimed.has(onsetKey(onset)));
  const ranked = coverHalfBarsFirst(rankByPriority(tapCandidates), grid);
  const busy = { oneHanded: [...drags.spans, ...swellHolds.spans], bothHands: drags.handsFullSpans, sweeping: drags.sweepingSpans };
  const chosen = chooseSlots(ranked, busy, pageRooms(dynamics.quotas, drags, swellHolds, grid), spec, grid);
  const sounds = { chosen, all: groupBySlot(tapCandidates) };
  const taps = limitHolds(buildTapEvents(sounds, drags, swellHolds, section, spec, grid), spec);

  return { section, buildUps: swellHolds.events, events: [...drags.events, ...taps].sort(byPlayOrder) };
}

/** Drags and holds first at a shared slot, so the layout knows which hand is busy. */
function byPlayOrder(first: NoteEvent, second: NoteEvent): number {
  if (first.slot !== second.slot) {
    return first.slot - second.slot;
  }

  return KIND_ORDER[first.kind] - KIND_ORDER[second.kind];
}

const KIND_ORDER: Record<NoteKind, number> = { drag: 0, hold: 1, tap: 2 };

function slotOf(onset: GridOnset): number {
  return Math.round(onset.beatPosition * SLOTS_PER_BEAT);
}

function onsetKey(onset: GridOnset): string {
  return keyFor(onset.voice, slotOf(onset));
}

function keyFor(voice: Voice, slot: number): string {
  return `${voice}@${slot}`;
}

// ── Candidate filtering and ranking ─────────────────────────────────────────

function candidatesFor(
  quantized: GridOnset[],
  section: Section,
  spec: DifficultySpec,
): GridOnset[] {
  return quantized.filter((onset) => {
    if (onset.beatPosition < section.startBeat) return false;
    if (onset.beatPosition >= section.endBeat) return false;
    if (!spec.voices.includes(onset.voice)) return false;
    if (onset.strength < MIN_ONSET_STRENGTH) return false;

    return spec.allowedSubdivisions.includes(onset.subdivision);
  });
}

/**
 * Ranking, rather than a hard density gate, is what keeps the chart both full
 * and under control: the loudest and most metrically important hits are taken
 * first and the budget simply runs out on the rest. A sound that rings long
 * enough to hold is a melody or pad note heard through the beat, so it goes
 * ahead of any drum, however loud and well placed.
 */
function rankByPriority(candidates: GridOnset[]): GridOnset[] {
  return [...candidates].sort((first, second) => {
    if (rings(first) !== rings(second)) {
      return Number(rings(second)) - Number(rings(first));
    }

    return priorityOf(second) - priorityOf(first);
  });
}

/**
 * Every half bar gets its best hit before any half bar gets a second, so a
 * page is never left empty while its neighbours fill up.
 */
function coverHalfBarsFirst(ranked: GridOnset[], grid: BeatGrid): GridOnset[] {
  const covered = new Set<number>();
  const leaders: GridOnset[] = [];
  const rest: GridOnset[] = [];

  for (const onset of ranked) {
    const halfBar = halfBarOf(slotOf(onset), grid);

    if (covered.has(halfBar)) {
      rest.push(onset);
      continue;
    }

    covered.add(halfBar);
    leaders.push(onset);
  }

  return [...leaders, ...rest];
}

function priorityOf(onset: GridOnset): number {
  return (
    onset.strength *
    VOICE_PRIORITY[onset.voice] *
    onset.metricWeight *
    SUBDIVISION_PRIORITY[onset.subdivision]
  );
}

// ── Page quotas ─────────────────────────────────────────────────────────────

/** Notes each page may hold, by page index. */
type PageQuotas = Map<number, number>;

/**
 * Every beat earns notes by how loud it is, or in full under a build-up, and
 * each page gets what its beats earn, rounded as a running total so the pages
 * add up to the section's whole.
 */
function pageQuotas(
  section: Section,
  loudness: number[],
  buildUps: SlotSpan[],
  spec: DifficultySpec,
  grid: BeatGrid,
): PageQuotas {
  const turns = pageTurnsOf(grid);
  const quotas: PageQuotas = new Map();
  let earned = 0;
  let handedOut = 0;

  for (let beat = section.startBeat; beat < section.endBeat; beat++) {
    const page = pageOfSlot(beat * SLOTS_PER_BEAT, turns);

    earned += grid.beatPeriodSec * spec.targetNotesPerSecond * beatDensity(beat, loudness, buildUps);
    quotas.set(page, quotaOf(quotas, page) + Math.round(earned) - handedOut);
    handedOut = Math.round(earned);
  }

  return quotas;
}

function beatDensity(beat: number, loudness: number[], buildUps: SlotSpan[]): number {
  const slot = beat * SLOTS_PER_BEAT;

  if (buildUps.some((span) => slot >= span.fromSlot && slot < span.toSlot)) {
    return BUILD_UP_DENSITY;
  }

  return densityAt(loudness, beat);
}

function densityAt(loudness: number[], beat: number): number {
  if (beat < 0 || beat >= loudness.length) {
    return QUIET_DENSITY;
  }

  return QUIET_DENSITY + (1 - QUIET_DENSITY) * loudness[beat];
}

function quotaOf(quotas: PageQuotas, page: number): number {
  const quota = quotas.get(page);

  if (quota === undefined) {
    return 0;
  }

  return quota;
}

function totalOf(quotas: PageQuotas): number {
  let total = 0;

  for (const quota of quotas.values()) {
    total += quota;
  }

  return total;
}

/** What each page has left for taps once drags and build-up holds have taken their share. */
function pageRooms(quotas: PageQuotas, drags: DragPlan, swellHolds: SwellPlan, grid: BeatGrid): PageQuotas {
  const turns = pageTurnsOf(grid);
  const rooms: PageQuotas = new Map(quotas);

  for (const slot of drags.busySlots) {
    const page = pageOfSlot(slot, turns);

    rooms.set(page, quotaOf(rooms, page) - DRAG_NODE_COST);
  }

  for (const hold of swellHolds.events) {
    const page = pageOfSlot(hold.slot, turns);

    rooms.set(page, quotaOf(rooms, page) - 1);
  }

  return rooms;
}

/** Mean loudness over the beats a run of slots covers. */
function loudnessOver(slots: number[], loudness: number[]): number {
  const fromBeat = Math.floor(slots[0] / SLOTS_PER_BEAT);
  const toBeat = Math.floor(slots[slots.length - 1] / SLOTS_PER_BEAT);
  let total = 0;

  for (let beat = fromBeat; beat <= toBeat; beat++) {
    total += loudnessAt(loudness, beat);
  }

  return total / (toBeat - fromBeat + 1);
}

function loudnessAt(loudness: number[], beat: number): number {
  if (beat < 0 || beat >= loudness.length) {
    return 0;
  }

  return loudness[beat];
}

// ── Drags ───────────────────────────────────────────────────────────────────

interface DragRun {
  voice: Voice;
  /** The head and nodes. */
  slots: number[];
  /** Every note of the stream the run follows, including those thinned out of it. */
  covered: number[];
  reach: DragReach;
  isGlide: boolean;
}

interface DragPlan {
  events: NoteEvent[];
  /** Onsets a drag plays, by voice and slot, which no tap may play again. */
  claimed: Set<string>;
  spans: SlotSpan[];
  /**
   * Where no hand is free to tap: two sweeps overlap, or a lone sweep crosses
   * the whole playfield and the dragging hand reaches into the other's half.
   */
  handsFullSpans: SlotSpan[];
  /** Every slot a drag head or node lands on, ascending. */
  busySlots: number[];
  /**
   * Where a sweep or a glide keeps one hand running: that takes all of a
   * player's attention, so the other hand only marks the half bars.
   */
  sweepingSpans: SlotSpan[];
}

/** Strength and pitch of every drag candidate, by voice and slot. */
interface DragSounds {
  strengths: Map<string, number>;
  pitches: Map<string, number>;
}

/**
 * Drags keep clear of build-up holds, which already tie up a hand, and of the
 * section's opening beat, which belongs to the chord that opens it. A bridge
 * glides where the difficulty has glides; any other section sweeps its streams
 * and slides into its beats.
 */
function planDrags(
  candidates: GridOnset[],
  swellHolds: SwellPlan,
  section: Section,
  dynamics: SectionDynamics,
  spec: DifficultySpec,
  grid: BeatGrid,
): DragPlan {
  const plan: DragPlan = { events: [], claimed: new Set(), spans: [], handsFullSpans: [], busySlots: [], sweepingSpans: [] };

  if (!spec.allowDrags) {
    return plan;
  }

  const dragCandidates = candidates.filter((onset) => !opensSection(slotOf(onset), section));
  const sounds = soundsByKey(dragCandidates);

  if (spec.glidesBridges && dynamics.isBridge) {
    const glides = glideRuns(dragCandidates, swellHolds.spans, section, grid);

    plan.sweepingSpans = glides.map(spanOf);

    return withRuns(plan, glides, sounds);
  }

  const room = Math.floor(totalOf(dynamics.quotas) * spec.dragShare);
  const byWindow = sweepsByWindow(dragCandidates, swellHolds.spans, dynamics, spec, grid, sounds.strengths);
  const sweeps = chooseSweeps(byWindow, section, grid, room);
  const slides = chooseSlides(dragCandidates, sweeps, swellHolds.spans, sounds.strengths, room - nodeTotal(sweeps));

  withRuns(plan, [...sweeps, ...slides], sounds);
  plan.handsFullSpans = [...overlapsWithin(sweeps), ...sweeps.filter((run) => run.reach === "whole").map(spanOf)];
  plan.sweepingSpans = sweeps.map(spanOf);

  return plan;
}

function withRuns(plan: DragPlan, runs: DragRun[], sounds: DragSounds): DragPlan {
  runs.forEach((run) => addRun(plan, run, sounds));
  plan.busySlots.sort((first, second) => first - second);

  return plan;
}

function soundsByKey(candidates: GridOnset[]): DragSounds {
  const sounds: DragSounds = { strengths: new Map(), pitches: new Map() };

  for (const onset of candidates) {
    sounds.strengths.set(onsetKey(onset), onset.strength);
    sounds.pitches.set(onsetKey(onset), onset.pitchNorm);
  }

  return sounds;
}

function spanOf(run: DragRun): SlotSpan {
  return { fromSlot: run.slots[0], toSlot: run.slots[run.slots.length - 1] };
}

/** Where any two of the runs overlap. */
function overlapsWithin(runs: DragRun[]): SlotSpan[] {
  const overlaps: SlotSpan[] = [];

  runs.forEach((first, index) => {
    for (const second of runs.slice(index + 1)) {
      const fromSlot = Math.max(first.slots[0], second.slots[0]);
      const toSlot = Math.min(first.slots[first.slots.length - 1], second.slots[second.slots.length - 1]);

      if (fromSlot <= toSlot) overlaps.push({ fromSlot, toSlot });
    }
  });

  return overlaps;
}

function voiceSlots(candidates: GridOnset[], voice: Voice): number[] {
  return candidates
    .filter((onset) => onset.voice === voice)
    .map(slotOf)
    .sort((first, second) => first - second);
}

/** Maximal runs of at least two slots at one exact spacing no wider than maxSpacing. */
function evenRuns(slots: number[], maxSpacing: number): number[][] {
  const runs: number[][] = [];
  let start = 0;

  while (start < slots.length - 1) {
    const run = evenRunFrom(slots, start, maxSpacing);

    if (run.length >= 2) {
      runs.push(run);
    }

    start += Math.max(1, run.length);
  }

  return runs;
}

function evenRunFrom(slots: number[], start: number, maxSpacing: number): number[] {
  const spacing = slots[start + 1] - slots[start];

  if (spacing > maxSpacing) {
    return [slots[start]];
  }

  const run = [slots[start]];

  for (let index = start + 1; index < slots.length; index++) {
    if (slots[index] - slots[index - 1] !== spacing) break;

    run.push(slots[index]);
  }

  return run;
}

function isHalfBarLine(slot: number, grid: BeatGrid): boolean {
  return slot === grid.downbeatPhase * SLOTS_PER_BEAT + halfBarOf(slot, grid) * SLOTS_PER_HALF_BAR;
}

function halfBarOf(slot: number, grid: BeatGrid): number {
  return Math.floor((slot - grid.downbeatPhase * SLOTS_PER_BEAT) / SLOTS_PER_HALF_BAR);
}

interface SlotSpan {
  fromSlot: number;
  toSlot: number;
}

function inSpans(spans: SlotSpan[], slot: number): boolean {
  return spans.some((span) => slot >= span.fromSlot && slot <= span.toSlot);
}

function overlapsSpans(spans: SlotSpan[], fromSlot: number, toSlot: number): boolean {
  return spans.some((span) => fromSlot <= span.toSlot && toSlot >= span.fromSlot);
}

// ── Build-up holds ──────────────────────────────────────────────────────────

interface SwellPlan {
  events: NoteEvent[];
  spans: SlotSpan[];
}

/** A swell starting in the section is held at its edge while the other hand plays on. */
function planSwellHolds(swells: Swell[], section: Section, spec: DifficultySpec, grid: BeatGrid): SwellPlan {
  const plan: SwellPlan = { events: [], spans: [] };

  if (!spec.allowHolds) {
    return plan;
  }

  for (const swell of swells) {
    const startBeat = holdStartBeat(swell, section);

    if (startBeat === null) continue;

    const hold = swellHold(swell, startBeat, section, spec, grid);

    if (!hold || overlapsSpans(plan.spans, hold.slot, hold.slot + hold.durationSlots)) continue;

    plan.events.push(hold);
    plan.spans.push({ fromSlot: hold.slot, toSlot: hold.slot + hold.durationSlots });
  }

  return plan;
}

/**
 * Where in the section a swell is held from: where it starts, or the section's
 * own start for a swell that starts too close to the end of the section before
 * to be held there.
 */
function holdStartBeat(swell: Swell, section: Section): number | null {
  if (swell.startBeat >= section.startBeat && swell.startBeat < section.endBeat) {
    return swell.startBeat;
  }

  const lead = section.startBeat - swell.startBeat;

  if (lead > 0 && lead < MIN_SWELL_HOLD_BEATS && swell.endBeat > section.startBeat) {
    return section.startBeat;
  }

  return null;
}

function swellHold(
  swell: Swell,
  startBeat: number,
  section: Section,
  spec: DifficultySpec,
  grid: BeatGrid,
): NoteEvent | null {
  const slot = startBeat * SLOTS_PER_BEAT;
  const endBeat = Math.min(swell.endBeat, section.endBeat, startBeat + MAX_SWELL_HOLD_BEATS);
  const durationSlots = holdSlotsWithin(slot, endBeat * SLOTS_PER_BEAT - slot - holdClearanceSlots(spec, grid));

  if (durationSlots < MIN_SWELL_HOLD_BEATS * SLOTS_PER_BEAT) {
    return null;
  }

  return {
    slot,
    kind: "hold",
    voice: swell.voice,
    strength: 1,
    durationSlots,
    chordSize: 1,
    dragNodeSlots: [],
    dragPitches: [],
    reach: "half",
    isGlide: false,
  };
}

/**
 * Runs of one voice on a steady step no wider than maxSpacing, carrying on
 * across a masked note or two, so a stream is not cut short by the mix.
 */
function streamRuns(slots: number[], maxSpacing: number): number[][] {
  const runs: number[][] = [];
  let start = 0;

  while (start < slots.length - 1) {
    const run = streamFrom(slots, start, maxSpacing);

    if (run.length >= 2) {
      runs.push(run);
    }

    start += Math.max(1, run.length);
  }

  return runs;
}

function streamFrom(slots: number[], start: number, maxSpacing: number): number[] {
  const step = slots[start + 1] - slots[start];

  if (step > maxSpacing) {
    return [slots[start]];
  }

  const run = [slots[start]];

  for (let index = start + 1; index < slots.length; index++) {
    if (!continuesStream(slots[index] - slots[index - 1], step)) break;

    run.push(slots[index]);
  }

  return run;
}

function continuesStream(gap: number, step: number): boolean {
  return gap % step === 0 && gap <= MAX_STREAM_GAP_SLOTS;
}

/** Windows of SWEEP_WINDOW_PAGES pages, counted from the first page turn. */
function sweepWindowOf(slot: number, grid: BeatGrid): number {
  return Math.floor(pageOfSlot(slot, pageTurnsOf(grid)) / SWEEP_WINDOW_PAGES);
}

/**
 * Streams cut at window lines and thinned to their pages' quotas, the best
 * in each register kept, the longest and then the loudest.
 */
function sweepsByWindow(
  candidates: GridOnset[],
  swellSpans: SlotSpan[],
  dynamics: SectionDynamics,
  spec: DifficultySpec,
  grid: BeatGrid,
  strengths: Map<string, number>,
): Map<number, DragRun[]> {
  const byWindow = new Map<number, DragRun[]>();

  for (const voice of DRAG_VOICES) {
    const chunks = streamRuns(voiceSlots(candidates, voice), MAX_SWEEP_SPACING_SLOTS).flatMap(
      (run) => splitAtWindows(run, grid),
    );

    chunks
      .filter((chunk) => isSweep(chunk, spec, grid))
      .filter((chunk) => !overlapsSpans(swellSpans, chunk[0], chunk[chunk.length - 1]))
      .map((chunk) => sweepRun(chunk, voice, dynamics.quotas, grid))
      .filter((run) => run.slots.length >= spec.minDragNotes)
      .forEach((run) => keepBetterSweep(byWindow, run, grid, strengths));
  }

  return keptPerWindow(byWindow, dynamics.loudness, strengths);
}

/**
 * One sweep per window, so both hands are never dragging at once, except
 * where the track is loud: there each register's stream gets a hand, and a
 * stream with no partner may sweep the whole playfield.
 */
function keptPerWindow(
  byWindow: Map<number, DragRun[]>,
  loudness: number[],
  strengths: Map<string, number>,
): Map<number, DragRun[]> {
  const kept = new Map<number, DragRun[]>();

  for (const [window, runs] of byWindow) {
    const ranked = [...runs].sort((first, second) => sweepScore(second, strengths) - sweepScore(first, strengths));
    const isLoud = loudnessOver(ranked[0].slots, loudness) >= LOUD_SWEEP_LEVEL;

    if (!isLoud) {
      kept.set(window, [ranked[0]]);
      continue;
    }

    const together = [ranked[0], ...ranked.slice(1).filter((run) => !isSameStream(ranked[0], run))];

    kept.set(window, together);
    together.forEach((run) => {
      run.reach = loudReach(together.length);
    });
  }

  return kept;
}

/** Whether two runs share most of the notes either plays. */
function isSameStream(first: DragRun, second: DragRun): boolean {
  const firstSlots = new Set(first.covered);
  const shared = second.covered.filter((slot) => firstSlots.has(slot)).length;

  return shared / (first.covered.length + second.covered.length - shared) >= SAME_STREAM_SHARE;
}

function loudReach(sweepCount: number): DragReach {
  if (sweepCount > 1) {
    return "pair";
  }

  return "whole";
}

function sweepRun(chunk: number[], voice: Voice, quotas: PageQuotas, grid: BeatGrid): DragRun {
  return { voice, slots: thinnedSweep(chunk, quotas, grid), covered: chunk, reach: "half", isGlide: false };
}

/** The stream's notes the sweep plays, thinned page by page to what each page's quota allows. */
function thinnedSweep(chunk: number[], quotas: PageQuotas, grid: BeatGrid): number[] {
  const turns = pageTurnsOf(grid);
  const step = smallestStep(chunk);

  return slotsByPage(chunk, turns).flatMap((pageSlots) => {
    const allowed = sweepNodesAllowed(quotaOf(quotas, pageOfSlot(pageSlots[0], turns)));

    return thinnedPage(pageSlots, chunk[0], step, allowed);
  });
}

function smallestStep(slots: number[]): number {
  let step = Infinity;

  for (let index = 1; index < slots.length; index++) {
    step = Math.min(step, slots[index] - slots[index - 1]);
  }

  return step;
}

function sweepNodesAllowed(quota: number): number {
  return Math.max(MIN_SWEEP_NODES_PER_PAGE, Math.floor((quota * SWEEP_PAGE_SHARE) / DRAG_NODE_COST));
}

/** Every second step of the stream, then every fourth and so on, counted from the head, until the page fits. */
function thinnedPage(pageSlots: number[], head: number, step: number, allowed: number): number[] {
  let stride = step;
  let kept = pageSlots;

  while (kept.length > allowed) {
    stride *= 2;
    kept = pageSlots.filter((slot) => (slot - head) % stride === 0);
  }

  return kept;
}

function splitAtWindows(run: number[], grid: BeatGrid): number[][] {
  const chunks: number[][] = [];

  for (const slot of run) {
    const current = chunks[chunks.length - 1];

    if (current && sweepWindowOf(current[0], grid) === sweepWindowOf(slot, grid)) {
      current.push(slot);
      continue;
    }

    chunks.push([slot]);
  }

  return chunks;
}

/** Long enough to fill a page and dense enough to be a stream, counting the last note's own step. */
function isSweep(chunk: number[], spec: DifficultySpec, grid: BeatGrid): boolean {
  if (chunk.length < spec.minDragNotes) {
    return false;
  }

  const lengthSlots = chunk[chunk.length - 1] - chunk[0] + (chunk[1] - chunk[0]);

  if (lengthSlots < slotsPerPageAt(chunk[0], pageTurnsOf(grid)) * MIN_SWEEP_PAGES) {
    return false;
  }

  return chunk.length / (lengthSlots / SLOTS_PER_BEAT) >= MIN_STREAM_NOTES_PER_BEAT;
}

function keepBetterSweep(
  byWindow: Map<number, DragRun[]>,
  run: DragRun,
  grid: BeatGrid,
  strengths: Map<string, number>,
): void {
  const window = sweepWindowOf(run.slots[0], grid);
  const runs = byWindow.get(window);

  if (!runs) {
    byWindow.set(window, [run]);
    return;
  }

  const rival = runs.findIndex((other) => other.voice === run.voice);

  if (rival < 0) {
    runs.push(run);
    return;
  }

  if (sweepScore(runs[rival], strengths) >= sweepScore(run, strengths)) return;

  runs[rival] = run;
}

/** Length first; mean strength only separates runs of equal length. */
function sweepScore(run: DragRun, strengths: Map<string, number>): number {
  return run.slots.length + meanStrength(run, strengths) * 0.5;
}

function meanStrength(run: DragRun, strengths: Map<string, number>): number {
  const total = run.slots.reduce((sum, slot) => sum + strengths.get(keyFor(run.voice, slot))!, 0);

  return total / run.slots.length;
}

function chooseSweeps(
  byWindow: Map<number, DragRun[]>,
  section: Section,
  grid: BeatGrid,
  room: number,
): DragRun[] {
  const windows = [...byWindow.keys()].sort((first, second) => first - second);
  const firstWindow = sweepWindowOf(section.startBeat * SLOTS_PER_BEAT, grid);

  for (const period of SWEEP_PERIODS_WINDOWS) {
    const picked = windows
      .filter((window) => (window - firstWindow) % period === 0)
      .flatMap((window) => byWindow.get(window)!);

    if (nodeTotal(picked) <= room) return picked;
  }

  return [];
}

function nodeTotal(runs: DragRun[]): number {
  return runs.reduce((total, run) => total + run.slots.length, 0);
}

/**
 * Short quick runs that land on a beat, loudest first, while the drag
 * allowance lasts. A slide never overlaps another drag or a build-up hold.
 */
function chooseSlides(
  candidates: GridOnset[],
  sweeps: DragRun[],
  swellSpans: SlotSpan[],
  strengths: Map<string, number>,
  room: number,
): DragRun[] {
  const slides = DRAG_VOICES.flatMap((voice) => slideRuns(voiceSlots(candidates, voice), voice))
    .filter((run) => !sweeps.some((sweep) => runsOverlap(sweep, run)))
    .filter((run) => !overlapsSpans(swellSpans, run.slots[0], run.slots[run.slots.length - 1]))
    .sort((first, second) => meanStrength(second, strengths) - meanStrength(first, strengths));
  const picked: DragRun[] = [];
  let remaining = room;

  for (const run of slides) {
    if (run.slots.length > remaining) continue;
    if (picked.some((other) => runsOverlap(other, run))) continue;

    picked.push(run);
    remaining -= run.slots.length;
  }

  return picked;
}

function slideRuns(slots: number[], voice: Voice): DragRun[] {
  return evenRuns(slots, MAX_SLIDE_SPACING_SLOTS)
    .filter((run) => run.length >= MIN_SLIDE_NOTES && run.length <= MAX_SLIDE_NOTES)
    .filter((run) => leadsIntoBeat(run) && quietBefore(slots, run))
    .map((run): DragRun => ({ voice, slots: run, covered: run, reach: "half", isGlide: false }));
}

function leadsIntoBeat(run: number[]): boolean {
  const spacing = run[1] - run[0];

  return (run[run.length - 1] + spacing) % SLOTS_PER_BEAT === 0;
}

/** Nothing in the same voice just before, so the slide starts a gesture of its own. */
function quietBefore(slots: number[], run: number[]): boolean {
  const spacing = run[1] - run[0];
  const from = run[0] - 2 * spacing;

  return !slots.some((slot) => slot >= from && slot < run[0]);
}

/** A glide on every two bars of the bridge, from its first bar line, whose register sounds on enough of their beats. */
function glideRuns(candidates: GridOnset[], swellSpans: SlotSpan[], section: Section, grid: BeatGrid): DragRun[] {
  const runs: DragRun[] = [];

  for (let beat = barLineFrom(section.startBeat, grid); beat + GLIDE_BEATS <= section.endBeat; beat += GLIDE_BEATS) {
    const run = glideFrom(candidates, beat);

    if (!run || overlapsSpans(swellSpans, run.slots[0], run.slots[run.slots.length - 1])) continue;

    runs.push(run);
  }

  return runs;
}

/** The register heard on most of the two bars' beats, the lower of equals, if it is heard on enough of them. */
function glideFrom(candidates: GridOnset[], fromBeat: number): DragRun | null {
  const byVoice = DRAG_VOICES.map((voice) => ({ voice, slots: beatSlotsOf(candidates, voice, fromBeat) }));
  const best = byVoice.reduce((kept, next) => {
    if (next.slots.length > kept.slots.length) return next;

    return kept;
  });

  if (best.slots.length < GLIDE_MIN_NODES) {
    return null;
  }

  return { voice: best.voice, slots: best.slots, covered: best.slots, reach: "half", isGlide: true };
}

/** The voice's notes on the beat over the two bars from fromBeat. */
function beatSlotsOf(candidates: GridOnset[], voice: Voice, fromBeat: number): number[] {
  const fromSlot = fromBeat * SLOTS_PER_BEAT;
  const toSlot = (fromBeat + GLIDE_BEATS) * SLOTS_PER_BEAT;

  return voiceSlots(candidates, voice).filter((slot) => {
    return slot >= fromSlot && slot < toSlot && slot % SLOTS_PER_BEAT === 0;
  });
}

function runsOverlap(first: DragRun, second: DragRun): boolean {
  const firstEnd = first.slots[first.slots.length - 1];
  const secondEnd = second.slots[second.slots.length - 1];

  return first.slots[0] <= secondEnd && second.slots[0] <= firstEnd;
}

function addRun(plan: DragPlan, run: DragRun, sounds: DragSounds): void {
  const head = run.slots[0];

  plan.events.push({
    slot: head,
    kind: "drag",
    voice: run.voice,
    strength: sounds.strengths.get(keyFor(run.voice, head))!,
    durationSlots: 0,
    chordSize: 1,
    dragNodeSlots: run.slots.slice(1).map((slot) => slot - head),
    dragPitches: run.slots.map((slot) => sounds.pitches.get(keyFor(run.voice, slot))!),
    reach: run.reach,
    isGlide: run.isGlide,
  });
  run.covered.forEach((slot) => plan.claimed.add(keyFor(run.voice, slot)));
  plan.spans.push({ fromSlot: head, toSlot: run.slots[run.slots.length - 1] });
  plan.busySlots.push(...run.slots);
}

// ── Slot selection ──────────────────────────────────────────────────────────

type SlotMap = Map<number, GridOnset[]>;

/**
 * Where a drag or a build-up hold leaves a single hand to tap, where two sweeps
 * leave none, and where a sweep leaves the free hand only the half bars.
 */
interface BusySpans {
  oneHanded: SlotSpan[];
  bothHands: SlotSpan[];
  sweeping: SlotSpan[];
}

/** Each page takes the best of its onsets until its room runs out. */
function chooseSlots(
  ranked: GridOnset[],
  busy: BusySpans,
  rooms: PageQuotas,
  spec: DifficultySpec,
  grid: BeatGrid,
): SlotMap {
  const turns = pageTurnsOf(grid);
  const room: SelectionRoom = {
    minimumGapSlots: gapSlots(spec, grid),
    oneHandGapSlots: Math.max(gapSlots(spec, grid), oneHandGapSlots(grid)),
    busy,
    chords: Math.floor(openRoom(rooms) * spec.chordShare),
  };
  const chosen: SlotMap = new Map();

  for (const onset of ranked) {
    const page = pageOfSlot(slotOf(onset), turns);

    if (quotaOf(rooms, page) <= 0) continue;
    if (inSpans(busy.sweeping, slotOf(onset)) && !isHalfBarLine(slotOf(onset), grid)) continue;
    if (!acceptOnset(chosen, onset, spec, room)) continue;

    rooms.set(page, quotaOf(rooms, page) - 1);
  }

  return chosen;
}

function openRoom(rooms: PageQuotas): number {
  let total = 0;

  for (const room of rooms.values()) {
    total += Math.max(0, room);
  }

  return total;
}

/** What selection has left to hand out, spent as it walks the ranked onsets. */
interface SelectionRoom {
  minimumGapSlots: number;
  busy: BusySpans;
  oneHandGapSlots: number;
  chords: number;
}

function gapSlots(spec: DifficultySpec, grid: BeatGrid): number {
  const gapBeats = spec.minNoteIntervalSec / grid.beatPeriodSec;

  return Math.max(1, Math.round(gapBeats * SLOTS_PER_BEAT));
}

function oneHandGapSlots(grid: BeatGrid): number {
  return Math.ceil((ONE_HAND_MIN_SEC / grid.beatPeriodSec) * SLOTS_PER_BEAT);
}

/** A single free hand takes no chords and needs its own pace. */
function acceptOnset(
  chosen: SlotMap,
  onset: GridOnset,
  spec: DifficultySpec,
  room: SelectionRoom,
): boolean {
  const slot = slotOf(onset);
  const existing = chosen.get(slot);
  const isOneHanded = inSpans(room.busy.oneHanded, slot);

  if (inSpans(room.busy.bothHands, slot)) {
    return false;
  }

  if (existing && isOneHanded) {
    return false;
  }

  if (existing) {
    return widenChord(existing, onset, spec, room);
  }

  if (hasNeighbourWithin(chosen, slot, gapFor(room, isOneHanded))) {
    return false;
  }

  chosen.set(slot, [onset]);

  return true;
}

/**
 * Several registers landing together is the normal case in mixed music, so a
 * chart that chords every one of them is a wall of doubles. Chords are an
 * accent, and the onsets arrive strongest first, so the allowance falls to the
 * hardest hits of the section. Turning one down leaves its place in the budget
 * for another slot.
 */
function widenChord(
  existing: GridOnset[],
  onset: GridOnset,
  spec: DifficultySpec,
  room: SelectionRoom,
): boolean {
  if (existing.length >= spec.maxNotesPerTick) return false;
  if (existing.length === 1 && room.chords <= 0) return false;

  if (existing.length === 1) {
    room.chords--;
  }

  existing.push(onset);

  return true;
}

function gapFor(room: SelectionRoom, isOneHanded: boolean): number {
  if (isOneHanded) {
    return room.oneHandGapSlots;
  }

  return room.minimumGapSlots;
}

/** Two taps closer than the difficulty's floor would fight for the same hand. */
function hasNeighbourWithin(chosen: SlotMap, slot: number, minimumGapSlots: number): boolean {
  for (let offset = 1; offset < minimumGapSlots; offset++) {
    if (chosen.has(slot - offset)) return true;
    if (chosen.has(slot + offset)) return true;
  }

  return false;
}

// ── Taps, chords and holds ──────────────────────────────────────────────────

/** What building one tap event needs to know about the rest of the section. */
interface TapContext {
  chosen: SlotMap;
  /** Every candidate onset at each slot, chosen or not, for what rings there. */
  all: SlotMap;
  slots: number[];
  /** For each slot, the next later slot whose chord needs both hands. */
  nextTwoHandedSlot: number[];
  drags: DragPlan;
  swellHolds: SwellPlan;
  section: Section;
  spec: DifficultySpec;
  grid: BeatGrid;
}

function groupBySlot(onsets: GridOnset[]): SlotMap {
  const bySlot: SlotMap = new Map();

  for (const onset of onsets) {
    const slot = slotOf(onset);
    const group = bySlot.get(slot);

    if (group) {
      group.push(onset);
    } else {
      bySlot.set(slot, [onset]);
    }
  }

  return bySlot;
}

/**
 * A single hold leaves the other hand free, so single taps carry on under it;
 * those taps can neither chord nor hold themselves.
 */
function buildTapEvents(
  sounds: { chosen: SlotMap; all: SlotMap },
  drags: DragPlan,
  swellHolds: SwellPlan,
  section: Section,
  spec: DifficultySpec,
  grid: BeatGrid,
): NoteEvent[] {
  const slots = [...sounds.chosen.keys()].sort((first, second) => first - second);
  const nextTwoHandedSlot = nextTwoHandedSlots(slots, sounds.chosen, section, spec);
  const context: TapContext = { ...sounds, slots, nextTwoHandedSlot, drags, swellHolds, section, spec, grid };
  const events: NoteEvent[] = [];
  let heldUntilSlot = -Infinity;

  for (let index = 0; index < slots.length; index++) {
    const built = buildTapEvent(context, index, slots[index] <= heldUntilSlot);

    heldUntilSlot = Math.max(heldUntilSlot, ...built.map((event) => event.slot + event.durationSlots));
    events.push(...built);
  }

  return events;
}

function nextTwoHandedSlots(
  slots: number[],
  chosen: SlotMap,
  section: Section,
  spec: DifficultySpec,
): number[] {
  const next: number[] = new Array(slots.length);
  let upcoming = Infinity;

  for (let index = slots.length - 1; index >= 0; index--) {
    next[index] = upcoming;

    const onsets = chosen.get(slots[index])!;

    if (chordSizeFor(onsets, opensSection(slots[index], section), spec) > 1) {
      upcoming = slots[index];
    }
  }

  return next;
}

function buildTapEvent(context: TapContext, index: number, underHold: boolean): NoteEvent[] {
  const slot = context.slots[index];
  const onsets = context.chosen.get(slot)!;

  if (underHold || isOneHanded(context, slot)) {
    return [tapEvent(slot, strongestOf(onsets), 1)];
  }

  const chordSize = chordSizeFor(onsets, opensSection(slot, context.section), context.spec);
  const tap = tapEvent(slot, strongestOf(onsets), chordSize);

  if (chordSize > 2 || !context.spec.allowHolds) {
    return [tap];
  }

  if (chordSize === 2 && onsets.every(rings)) {
    const pair = heldPair(tap, longestRinging(onsets), slotAfter(context.slots, index), context);

    if (pair) return [pair];
  }

  return heldWithCompanion(tap, onsets, context.nextTwoHandedSlot[index], context);
}

/**
 * Every member of the pair rings, so both hands hold and nothing else may come
 * before release. Without that much room the pair holds one-handed instead.
 */
function heldPair(tap: NoteEvent, ringer: GridOnset, clashSlot: number, context: TapContext): NoteEvent | null {
  const durationSlots = holdRoom(ringer, tap.slot, clashSlot, context);

  if (durationSlots <= 0) {
    return null;
  }

  return { ...tap, kind: "hold", durationSlots };
}

/**
 * Whatever rings longest at the slot holds as a single note, even a sound the
 * budget left out; in a chord the other member stays a tap for the free hand.
 */
function heldWithCompanion(
  tap: NoteEvent,
  onsets: GridOnset[],
  clashSlot: number,
  context: TapContext,
): NoteEvent[] {
  const ringer = longestRinging(context.all.get(tap.slot)!);
  const durationSlots = holdRoom(ringer, tap.slot, clashSlot, context);

  if (durationSlots <= 0) {
    return [tap];
  }

  const hold: NoteEvent = { ...tapEvent(tap.slot, ringer, 1), kind: "hold", durationSlots };
  const others = onsets.filter((onset) => onset.voice !== ringer.voice);

  if (tap.chordSize === 1 || others.length === 0) {
    return [hold];
  }

  return [hold, tapEvent(tap.slot, strongestOf(others), 1)];
}

function holdRoom(ringer: GridOnset, slot: number, clashSlot: number, context: TapContext): number {
  const nextSlot = Math.min(clashSlot, busySlotAfter(context.drags, slot), swellStartAfter(context.swellHolds, slot));

  return holdLengthFor(ringer, slot, nextSlot, context.spec, context.grid);
}

function rings(onset: GridOnset): boolean {
  return onset.sustainBeats >= MIN_HOLD_BEATS;
}

function longestRinging(onsets: GridOnset[]): GridOnset {
  return onsets.reduce((best, onset) => {
    if (onset.sustainBeats <= best.sustainBeats) return best;

    return onset;
  });
}

function slotAfter(slots: number[], index: number): number {
  const next = slots[index + 1];

  if (next === undefined) {
    return Infinity;
  }

  return next;
}

function busySlotAfter(drags: DragPlan, slot: number): number {
  const next = drags.busySlots.find((busy) => busy > slot);

  if (next === undefined) {
    return Infinity;
  }

  return next;
}

function swellStartAfter(swellHolds: SwellPlan, slot: number): number {
  const next = swellHolds.spans.find((span) => span.fromSlot > slot);

  if (next === undefined) {
    return Infinity;
  }

  return next.fromSlot;
}

/** One hand is dragging or holding a build-up, so the other has a single finger's worth to play. */
function isOneHanded(context: TapContext, slot: number): boolean {
  return inSpans(context.drags.spans, slot) || inSpans(context.swellHolds.spans, slot);
}

function opensSection(slot: number, section: Section): boolean {
  return slot < section.startBeat * SLOTS_PER_BEAT + SECTION_OPENING_SLOTS;
}

/** Chords are reserved for moments where several registers hit together and hard. */
function chordSizeFor(onsets: GridOnset[], opensSection: boolean, spec: DifficultySpec): number {
  if (onsets.length < 2) {
    return 1;
  }

  const combined = onsets.reduce((total, onset) => total + onset.strength, 0);

  if (combined < spec.chordStrength) {
    return 1;
  }

  if (opensSection && isTriple(onsets, combined, spec)) {
    return 3;
  }

  return Math.min(2, spec.maxNotesPerTick);
}

function isTriple(onsets: GridOnset[], combined: number, spec: DifficultySpec): boolean {
  return onsets.length >= 3 && spec.maxNotesPerTick >= 3 && combined >= TRIPLE_CHORD_STRENGTH;
}

function tapEvent(slot: number, leader: GridOnset, chordSize: number): NoteEvent {
  return {
    slot,
    kind: "tap",
    voice: leader.voice,
    strength: leader.strength,
    durationSlots: 0,
    chordSize,
    dragNodeSlots: [],
    dragPitches: [],
    reach: "half",
    isGlide: false,
  };
}

function strongestOf(onsets: GridOnset[]): GridOnset {
  return onsets.reduce((best, onset) => {
    if (onset.strength <= best.strength) return best;

    return onset;
  });
}

/**
 * A hold is only playable when the sound actually rings on and the holding hand
 * is not needed before the tail ends, so both conditions gate it.
 */
function holdLengthFor(
  ringer: GridOnset,
  slot: number,
  nextSlot: number,
  spec: DifficultySpec,
  grid: BeatGrid,
): number {
  if (!rings(ringer)) {
    return 0;
  }

  const longest = Math.min(
    ringer.sustainBeats * SLOTS_PER_BEAT,
    MAX_HOLD_BEATS * SLOTS_PER_BEAT,
    nextSlot - slot - holdClearanceSlots(spec, grid),
  );

  return holdSlotsWithin(slot, longest);
}

/** The longest hold from slot that ends on a half-beat line no later than longestSlots on. */
export function holdSlotsWithin(slot: number, longestSlots: number): number {
  const endSlot = Math.floor((slot + longestSlots) / HOLD_END_GRID_SLOTS) * HOLD_END_GRID_SLOTS;
  const durationSlots = endSlot - slot;

  if (durationSlots < MIN_HOLD_BEATS * SLOTS_PER_BEAT) {
    return 0;
  }

  return durationSlots;
}

export function holdClearanceSlots(spec: DifficultySpec, grid: BeatGrid): number {
  const releaseSec = Math.max(HOLD_RELEASE_SEC, spec.minNoteIntervalSec);

  return (releaseSec / grid.beatPeriodSec) * SLOTS_PER_BEAT;
}

/**
 * Plenty of music sustains, so a chart that holds every ringing note comes out
 * as a wall of them. Holds are an accent: only the longest few in a section
 * survive, counted per note so a held pair costs two, and the rest go back to
 * being taps.
 */
function limitHolds(events: NoteEvent[], spec: DifficultySpec): NoteEvent[] {
  const kept = new Set(longestHoldSlots(events, Math.floor(events.length * spec.holdShare)));
  const demoted = new Set(
    events.filter((event) => event.kind === "hold" && !kept.has(event.slot)).map((event) => event.slot),
  );

  return events.flatMap((event) => {
    if (!demoted.has(event.slot)) {
      return [event];
    }

    return demotedEvents(event, events);
  });
}

/**
 * A hold split off a chord rejoins the tap beside it as the chord it was, so
 * the pair is laid out mirrored rather than as two loose singles.
 */
function demotedEvents(event: NoteEvent, events: NoteEvent[]): NoteEvent[] {
  if (event.kind !== "hold") {
    return [];
  }

  const companions = events.filter((other) => other.slot === event.slot && other.kind !== "hold").length;

  return [{ ...event, kind: "tap", durationSlots: 0, chordSize: event.chordSize + companions }];
}

function longestHoldSlots(events: NoteEvent[], allowance: number): number[] {
  const holds = events
    .filter((event) => event.kind === "hold")
    .sort((first, second) => second.durationSlots - first.durationSlots);
  const kept: number[] = [];
  let remaining = allowance;

  for (const hold of holds) {
    if (hold.chordSize > remaining) continue;

    kept.push(hold.slot);
    remaining -= hold.chordSize;
  }

  return kept;
}
