import type { Voice } from "../dsp/onsets";
import { ONE_HAND_MIN_SEC, SLOTS_PER_BEAT, type NoteEvent, type NoteKind } from "./select";
import {
  pageOfSlot,
  scanYAt,
  scanYGap,
  scanYRange,
  slotsByPage,
  slotsPerPageAt,
  type PagedGrid,
  type PageTurns,
  type ScanYRange,
} from "./pageGeometry";

// Notes are drawn at x * screenWidth with a fixed pixel radius, so on the
// narrowest screen the game targets a note body spans about MIN_NOTE_GAP of the
// playfield. The margins keep a note body fully on screen.
const PLAYFIELD_MIN_X = 0.08;
const PLAYFIELD_MAX_X = 0.92;
const CENTRE_X = 0.5;
// Half-widths of what gets drawn, as a share of the playfield. Two things
// clear each other once they are the sum of their half-widths apart, so two
// note bodies need a full body between them and a hold tail, being a narrow
// slab, needs much less.
const NOTE_HALF_WIDTH = 0.1;
const HOLD_TAIL_HALF_WIDTH = 0.03;
// Drag nodes are drawn smaller than a tap, so they clear their neighbours at a
// smaller distance. Nodes of the same drag are one gesture and are exempt from
// each other.
const CHAIN_HALF_WIDTH = NOTE_HALF_WIDTH * 0.62;

// A note body and its shadow stand about this tall, as a share of the
// playfield. Two notes closer than this vertically need horizontal clearance;
// in between, the two bodies trace an ellipse, which is what requiredGap solves.
const NOTE_HEIGHT = 0.17;

// Seconds a note is on screen around its own hit time. Two notes further apart
// than this never share the screen, so they may sit at the same height.
const CO_VISIBLE_SEC = 1.3;

// When no patterned position is clear, positions are tried outwards from the
// preferred one in these steps.
const NUDGE_STEP = 0.04;
const NUDGE_STEPS = 20;

// Which hand plays which register holds for a four-bar phrase, then the hands
// swap. Swapping every bar would put the end of one bar and the start of the
// next, which share the strip of screen around their page turn, on the same side.
const SLOTS_PER_PHRASE = SLOTS_PER_BEAT * 16;

// Each hand keeps to its own half of the screen, short of the centre line, so
// a glance tells the player which hand a note is for.
const LEFT_REACH_MAX_X = 0.44;
const RIGHT_REACH_MIN_X = 0.56;

// A hand's notes come in clusters: a short column or stair in one spot, then
// the next cluster somewhere else in the same half. The spot cycles through
// these anchors, given for the left hand and mirrored for the right.
const CLUSTER_ANCHORS = [0.3, 0.16, 0.38, 0.22, 0.34, 0.12];
const CLUSTER_MAX_NOTES = 4;
// A hand resting longer than this starts a new cluster, except under a
// build-up, whose column or ladder carries on across longer rests.
const CLUSTER_GAP_SLOTS = SLOTS_PER_BEAT;
const BUILD_UP_GAP_SLOTS = SLOTS_PER_BEAT * 2;
// A stair steps this far between notes a note's height apart; closer notes
// step just far enough to clear each other.
const STAIR_STEP = 0.07;
const STAIR_MARGIN = 0.01;

// Music repeats itself in half bars, and so does the chart: a half bar whose
// single notes mostly fall where an earlier one's did takes that half bar's
// shape again, as it was, mirrored onto the other hands, moved along their
// halves, or both, by turns. A shape whose hand's notes sit in the outer part
// of its half moves inwards, else outwards.
const MOTIF_SLOTS = SLOTS_PER_BEAT * 2;
const MOTIF_MIN_NOTES = 2;
const MOTIF_MIN_SHARED = 0.6;
const MOTIF_SHIFT = 0.1;
const HAND_MIDDLE_X = 0.26;
const MOTIF_TRANSFORMS: MotifTransform[] = ["same", "mirror", "shift", "mirrorShift"];

// The furthest a cluster ever steps: the sidestep that clears a note level
// with the last. A repeated note further than this from its hand's last note
// would break the cluster that hand is playing.
const MAX_CLUSTER_STEP = 2 * NOTE_HALF_WIDTH + STAIR_MARGIN;

// A hold this long sits at the edge of its side, out of the way of the hand
// that keeps tapping.
const LONG_HOLD_SLOTS = SLOTS_PER_BEAT * 2;
const LEFT_EDGE_X = 0.12;
const RIGHT_EDGE_X = 0.88;

// Chords are mirrored about the centre line. These are half the distance
// between the outer members, preferred first: a snare pair close in the middle,
// a kick pair wide.
const PAIR_HALF_GAPS: Record<Voice, number[]> = {
  low: [0.3, 0.2, 0.38, 0.12],
  mid: [0.12, 0.22, 0.32, 0.38],
  high: [0.22, 0.32, 0.12, 0.38],
};
const HELD_PAIR_HALF_GAPS = [0.38, 0.3, 0.22];
const TRIPLE_HALF_GAPS = [0.22, 0.3, 0.38];
// Where a chord level with another on screen finds every width taken, which
// two pages turning fast can bring about, it spreads to the playfield's edges.
const WIDEST_HALF_GAP = CENTRE_X - PLAYFIELD_MIN_X;

// A right-hand drag runs along its lane; a left-hand one is mirrored. A drag
// blocked on its line tries moving towards the centre, then towards the edge.
// A lone drag in a loud passage may take the wide lane across the whole
// playfield; two drags at once keep to the outer lanes, clear of each other.
const HAND_LANE: Lane = { centre: 0.72, bulge: 0.16, curveBulge: 0.14, slideStep: 0.1, shifts: [0, -0.1, 0.06] };
const WIDE_LANE: Lane = { centre: 0.5, bulge: 0.3, curveBulge: 0.26, slideStep: 0.15, shifts: [0, -0.1, 0.06] };
const PAIR_LANE: Lane = { centre: 0.74, bulge: 0.12, curveBulge: 0.1, slideStep: 0.08, shifts: [0, 0.06] };
// A drag with this many trailing nodes is a sweep; fewer make a slide.
const SWEEP_MIN_TRAILING_NODES = 3;
// A drag lasting this share of a page or more bows out across each page it
// crosses, the other way on every page, so its run down one page and back up
// the next draws an oval rather than doubling back over itself. The trail is
// drawn straight from node to node, so a page's arc shows only with a node
// near the page's middle and one either side of it.
const PAGE_SWEEP_MIN_PAGES = 0.5;
const PAGE_SWEEP_MIN_NODES_PER_PAGE = 3;
const PAGE_MIDDLE_FROM = 0.3;
const PAGE_MIDDLE_TO = 0.7;
// Sections take turns at the shape their sweeps bow in, each song starting
// from its own.
const SWEEP_FAMILIES: SweepFamily[] = ["arc", "wave", "zigzag"];
// A drag follows the melody where the melody has a shape to follow: its notes
// spread across enough of the register, and either move as a line, most steps
// carrying on the way the step before went, or repeat as a figure, most notes
// close to the note one to four places before. Noise in the pitch estimate
// does neither.
const CONTOUR_MIN_NODES = 4;
const CONTOUR_MIN_RANGE = 0.15;
const CONTOUR_MIN_LINE_SHARE = 0.6;
const CONTOUR_MAX_LAG = 4;
const CONTOUR_MIN_STEPS = 3;
const CONTOUR_CLOSE_SHARE_OF_RANGE = 0.2;
const CONTOUR_MIN_FIGURE_SHARE = 0.7;
// A short drag bends the way its melody moves once it moves this far.
const CONTOUR_MIN_TREND = 0.1;
// A melody drag puts each node in one of this many columns across its lane.
const STAR_COLUMNS = 4;
// How far a finger can be asked to slide, in playfield widths per second.
const MAX_DRAG_SPEED = 2;
// A finger lands this far from where it let go without travelling, and beyond
// that covers this many playfield widths a second: slower than a slide, since
// a jump has to land on its note rather than run through it.
const FINGER_REACH = 0.12;
const FINGER_SPEED = 1.5;

// Where the screen is crowded, a hand's cluster that does not line up in one
// column, an offset column or a stair, plays as one short drag: a line reads at
// a glance where scattered taps do not. Each keeps to one page, so the whole
// line is in view at once. The screen counts as crowded once this many notes
// are hit within the time it shows, centred on one of the cluster's taps.
const CROWDED_SCREEN_NOTES = 6;

export type Hand = "left" | "right";

/** Where a right-hand drag runs: its line, how far each shape strays from it, and where it may move to. */
interface Lane {
  centre: number;
  bulge: number;
  curveBulge: number;
  slideStep: number;
  shifts: number[];
}

/** How a page-long sweep strays from its line down each page. */
type SweepFamily = "arc" | "wave" | "zigzag";

type MotifTransform = "same" | "mirror" | "shift" | "mirrorShift";

/** A half bar's single notes as first laid out, for later half bars to repeat. */
interface Motif {
  /** Where each single note went, by its slot in the half bar and its kind. */
  xs: Map<string, number>;
  /** How far a shift moves each hand's notes, in the left hand's terms. */
  shifts: Record<Hand, number>;
  /** Half bars that have taken this shape, counting the first. */
  uses: number;
}

/**
 * Through a build-up the free hand plays one long cluster: a column stacked
 * in one spot, or a ladder stepping across its half and back. Build-ups take
 * the two by turns.
 */
interface BuildUp {
  fromSlot: number;
  toSlot: number;
  isLadder: boolean;
}

export interface DragNode {
  slot: number;
  x: number;
}

export interface PlacedNote {
  slot: number;
  kind: NoteKind;
  /** One x per member; a chord has several, everything else exactly one. */
  xs: number[];
  durationSlots: number;
  dragNodes: DragNode[];
}

/** A patch of playfield that is already taken. */
interface Occupancy {
  fromSlot: number;
  toSlot: number;
  scanY: ScanYRange;
  x: number;
  halfWidth: number;
}

interface SlotSpan {
  fromSlot: number;
  toSlot: number;
}

/** Where a hand last played, and the cluster it is building there. */
interface HandState {
  lastSlot: number;
  /** Where the hand let go of its last note: a tap's spot, a hold's, a drag's last node. */
  lastX: number;
  /** When it let go: a tap's slot, a hold's end, a drag's last node. */
  letGoSlot: number;
  lastVoice: Voice | null;
  clusterSize: number;
  /** Which way along the screen a stair is heading: 1 right, -1 left. */
  clusterDirection: number;
  clusterCount: number;
}

/** A hand tied up by a drag or a single hold, from its first slot to its last. */
interface BusyHand {
  fromSlot: number;
  toSlot: number;
  hand: Hand;
}

/** Placement carries across section boundaries so the hands never teleport. */
export interface LayoutState {
  occupied: Occupancy[];
  hands: Record<Hand, HandState>;
  busyHands: BusyHand[];
  buildUps: BuildUp[];
  dragCount: number;
  /**
   * Nonzero while a repeated section is laid out afresh. It swaps the hands
   * and moves the clusters, so the repeat plays differently from its source.
   */
  variation: number;
  /** Which sweep family the song's first section starts from. */
  songStyle: number;
  /** The section being laid out, which turns the sweep family. */
  sectionIndex: number;
  /** Slots of every note the track is to play, for a drag to see how soon its hand may be wanted again. */
  upcomingSlots: number[];
}

export function newLayoutState(songStyle: number): LayoutState {
  return {
    occupied: [],
    hands: { left: idleHand(), right: idleHand() },
    busyHands: [],
    buildUps: [],
    dragCount: 0,
    variation: 0,
    songStyle,
    sectionIndex: 0,
    upcomingSlots: [],
  };
}

function idleHand(): HandState {
  return {
    lastSlot: Number.NEGATIVE_INFINITY,
    lastX: 0,
    letGoSlot: Number.NEGATIVE_INFINITY,
    lastVoice: null,
    clusterSize: 0,
    clusterDirection: 1,
    clusterCount: 0,
  };
}

export function placeEvents(events: NoteEvent[], grid: PagedGrid, state: LayoutState): PlacedNote[] {
  const motifs: Motif[] = [];

  return eventsByHalfBar(events, grid).flatMap((halfBar) => placeHalfBar(halfBar, motifs, grid, state));
}

export function rememberPlaced(note: PlacedNote, grid: PagedGrid, state: LayoutState): void {
  registerOccupancy(note, grid, state);
  pruneOccupancy(note.slot, grid, state);
}

/**
 * Returns null when the playfield has no room left around this moment. A note
 * drawn under another one cannot be read or hit, so dropping it is better than
 * placing it.
 */
function placeEvent(event: NoteEvent, wantedX: number | null, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  state.busyHands = state.busyHands.filter((hand) => hand.toSlot >= event.slot);

  const note = buildNote(event, wantedX, grid, state);

  if (!note) {
    return null;
  }

  rememberPlaced(note, grid, state);

  return note;
}

function buildNote(event: NoteEvent, wantedX: number | null, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  if (event.kind === "drag") {
    return placeDrag(event, grid, state);
  }

  if (event.chordSize > 1) {
    return placeChord(event, grid, state);
  }

  if (wantedX !== null) {
    const repeated = placeRepeated(event, wantedX, grid, state);

    if (repeated) return repeated;
  }

  return placeSingle(event, grid, state);
}

// ── Motifs ──────────────────────────────────────────────────────────────────

function eventsByHalfBar(events: NoteEvent[], grid: PagedGrid): NoteEvent[][] {
  const groups: NoteEvent[][] = [];
  let lastStart = Number.NaN;

  for (const event of events) {
    const start = halfBarStartOf(event.slot, grid);

    if (start !== lastStart) groups.push([]);

    groups[groups.length - 1].push(event);
    lastStart = start;
  }

  return groups;
}

function halfBarStartOf(slot: number, grid: PagedGrid): number {
  const downbeatSlot = grid.downbeatPhase * SLOTS_PER_BEAT;

  return downbeatSlot + Math.floor((slot - downbeatSlot) / MOTIF_SLOTS) * MOTIF_SLOTS;
}

/** A half bar like an earlier one repeats its shape; any other is laid out afresh and becomes a motif itself. */
function placeHalfBar(events: NoteEvent[], motifs: Motif[], grid: PagedGrid, state: LayoutState): PlacedNote[] {
  const start = halfBarStartOf(events[0].slot, grid);
  const keys = events.map((event) => motifKeyOf(event, start, state));
  const motif = closestMotif(motifs, keys);

  if (!motif) {
    const placed = events.map((event) => placeEvent(event, null, grid, state));

    addMotif(motifs, keys, placed);

    return placed.filter((note) => note !== null);
  }

  const wanted = motifPositions(motif, keys, events, grid, state);

  motif.uses++;

  return events.flatMap((event, index) => {
    const note = placeEvent(event, wanted[index], grid, state);

    if (!note) return [];

    return [note];
  });
}

/** Single notes take part in motifs, except under a build-up, where the column or ladder rules. */
function motifKeyOf(event: NoteEvent, halfBarStart: number, state: LayoutState): string | null {
  if (event.kind === "drag" || event.chordSize > 1 || buildUpAt(event.slot, state)) {
    return null;
  }

  return `${event.slot - halfBarStart}:${event.kind}`;
}

/** The motif sharing the most notes with the half bar, the latest of equals, if it shares enough. */
function closestMotif(motifs: Motif[], keys: (string | null)[]): Motif | null {
  const present = keys.filter((key) => key !== null);
  let best: Motif | null = null;
  let bestShare = MOTIF_MIN_SHARED;

  for (const motif of motifs) {
    const shared = present.filter((key) => motif.xs.has(key)).length;
    const share = shared / (motif.xs.size + present.length - shared);

    if (shared >= MOTIF_MIN_NOTES && share >= bestShare) {
      best = motif;
      bestShare = share;
    }
  }

  return best;
}

function addMotif(motifs: Motif[], keys: (string | null)[], placed: (PlacedNote | null)[]): void {
  const xs = new Map<string, number>();

  keys.forEach((key, index) => {
    const note = placed[index];

    if (key !== null && note) xs.set(key, note.xs[0]);
  });

  if (xs.size < MOTIF_MIN_NOTES) {
    return;
  }

  motifs.push({ xs, shifts: { left: shiftFor([...xs.values()], "left"), right: shiftFor([...xs.values()], "right") }, uses: 1 });
}

/** Inwards for a hand whose notes keep to the outer part of its half, else outwards. */
function shiftFor(xs: number[], hand: Hand): number {
  const locals = xs.filter((x) => handAt(x) === hand).map((x) => fromLeft(x, hand));
  const mean = locals.reduce((total, local) => total + local, 0) / Math.max(1, locals.length);

  if (mean < HAND_MIDDLE_X) {
    return MOTIF_SHIFT;
  }

  return -MOTIF_SHIFT;
}

/**
 * Where each note of the half bar goes under the transform due, or the next
 * one round that clears more of them, or none for a note the motif lacks.
 */
function motifPositions(
  motif: Motif,
  keys: (string | null)[],
  events: NoteEvent[],
  grid: PagedGrid,
  state: LayoutState,
): (number | null)[] {
  const due = motif.uses + state.variation;
  let best: (number | null)[] = [];
  let bestClear = -1;

  for (let turn = 0; turn < MOTIF_TRANSFORMS.length; turn++) {
    const transform = MOTIF_TRANSFORMS[modulo(due + turn, MOTIF_TRANSFORMS.length)];
    const xs = keys.map((key) => transformedX(motif, key, transform));
    const clear = xs.filter((x, index) => x !== null && repeatFits(events[index], x, grid, state)).length;

    if (clear > bestClear) {
      best = xs;
      bestClear = clear;
    }
  }

  return best;
}

function transformedX(motif: Motif, key: string | null, transform: MotifTransform): number | null {
  if (key === null) {
    return null;
  }

  const x = motif.xs.get(key);

  if (x === undefined) {
    return null;
  }

  const hand = handAt(x);
  let local = fromLeft(x, hand);
  let target = hand;

  if (transform === "shift" || transform === "mirrorShift") local += motif.shifts[hand];

  if (transform === "mirror" || transform === "mirrorShift") target = otherHand(hand);

  return clampToPlayfield(fromLeft(local, target));
}

/**
 * A repeated note keeps to its hand's half and close to the cluster the hand
 * is playing, and only a hand free and rested enough plays it.
 */
function repeatFits(event: NoteEvent, x: number, grid: PagedGrid, state: LayoutState): boolean {
  const hand = handAt(x);
  const endSlot = event.slot + event.durationSlots;

  if (!isInReach(x, hand) || isBusy(hand, { fromSlot: event.slot, toSlot: endSlot }, state)) {
    return false;
  }

  if (!keepsUp(hand, event.slot, grid, state) || breaksCluster(state.hands[hand], event.slot, x)) {
    return false;
  }

  return bodyFits(x, event.slot, endSlot, grid, state) && isReachable(x, hand, event.slot, grid, state);
}

function breaksCluster(handState: HandState, slot: number, x: number): boolean {
  return slot - handState.lastSlot <= CLUSTER_GAP_SLOTS && Math.abs(x - handState.lastX) > MAX_CLUSTER_STEP;
}

function placeRepeated(event: NoteEvent, x: number, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  if (!repeatFits(event, x, grid, state)) {
    return null;
  }

  return singleNote(event, handAt(x), x, state);
}

// ── Hands ───────────────────────────────────────────────────────────────────

export function isOnRight(x: number): boolean {
  return x > CENTRE_X;
}

function handAt(x: number): Hand {
  if (isOnRight(x)) {
    return "right";
  }

  return "left";
}

function otherHand(hand: Hand): Hand {
  if (hand === "left") {
    return "right";
  }

  return "left";
}

/** Mirrored about the centre line; 1 - 0.92 rounds to just short of the left edge, so it is clamped back on. */
export function mirroredX(x: number): number {
  return clampToPlayfield(1 - x);
}

/** A position given for the left hand, mirrored onto the right hand's half when it is the right's. */
function fromLeft(leftX: number, hand: Hand): number {
  if (hand === "right") {
    return 1 - leftX;
  }

  return leftX;
}

/** A position given for the right hand, mirrored onto the left hand's half when it is the left's. */
function fromRight(rightX: number, hand: Hand): number {
  if (hand === "left") {
    return 1 - rightX;
  }

  return rightX;
}

/** Along the screen towards the centre line. */
function inwardsFor(hand: Hand): number {
  if (hand === "right") {
    return -1;
  }

  return 1;
}

function isInReach(x: number, hand: Hand): boolean {
  if (hand === "right") {
    return x >= RIGHT_REACH_MIN_X;
  }

  return x <= LEFT_REACH_MAX_X;
}

/** The kick is the left hand's and the rest the right's, swapped every other phrase. */
function homeHand(voice: Voice, slot: number, grid: PagedGrid, variation: number): Hand {
  const fromDownbeat = slot - grid.downbeatPhase * SLOTS_PER_BEAT;
  const phrase = Math.floor(fromDownbeat / SLOTS_PER_PHRASE);
  const swapped = modulo(phrase + variation, 2) === 1;
  let hand: Hand = "right";

  if (voice === "low") {
    hand = "left";
  }

  if (swapped) {
    return otherHand(hand);
  }

  return hand;
}

function isBusy(hand: Hand, span: SlotSpan, state: LayoutState): boolean {
  return state.busyHands.some((busy) => {
    return busy.hand === hand && span.fromSlot <= busy.toSlot && span.toSlot >= busy.fromSlot;
  });
}

/**
 * The register's own hand unless it is tied up, or it would have to tap again
 * faster than one hand can while the other hand has been resting longer.
 */
function handFor(event: NoteEvent, grid: PagedGrid, state: LayoutState): Hand | null {
  const span = { fromSlot: event.slot, toSlot: event.slot + event.durationSlots };
  const home = homeHand(event.voice, event.slot, grid, state.variation);
  const other = otherHand(home);

  if (isBusy(home, span, state)) {
    return freeOrNull(other, span, state);
  }

  if (isBusy(other, span, state) || keepsUp(home, event.slot, grid, state)) {
    return home;
  }

  if (state.hands[other].lastSlot < state.hands[home].lastSlot) {
    return other;
  }

  return home;
}

function freeOrNull(hand: Hand, span: SlotSpan, state: LayoutState): Hand | null {
  if (isBusy(hand, span, state)) {
    return null;
  }

  return hand;
}

function keepsUp(hand: Hand, slot: number, grid: PagedGrid, state: LayoutState): boolean {
  const restSec = ((slot - state.hands[hand].lastSlot) / SLOTS_PER_BEAT) * grid.beatPeriodSec;

  return restSec >= ONE_HAND_MIN_SEC;
}

// ── Fingers ─────────────────────────────────────────────────────────────────

/** Whether the hand can get from where it let go to the position by the slot. */
function isReachable(x: number, hand: Hand, slot: number, grid: PagedGrid, state: LayoutState): boolean {
  const handState = state.hands[hand];

  return Math.abs(x - handState.lastX) <= fingerTravel(slot - handState.letGoSlot, grid);
}

/** The nearest position to the wanted one the hand can get to by the slot. */
function withinReach(wanted: number, hand: Hand, slot: number, grid: PagedGrid, state: LayoutState): number {
  const handState = state.hands[hand];
  const reach = fingerTravel(slot - handState.letGoSlot, grid);

  return Math.min(handState.lastX + reach, Math.max(handState.lastX - reach, wanted));
}

/** How far a finger gets in this many slots. */
function fingerTravel(slots: number, grid: PagedGrid): number {
  return FINGER_REACH + FINGER_SPEED * (slots / SLOTS_PER_BEAT) * grid.beatPeriodSec;
}

/** How far a position lies from the middle of its hand's half, from where all of the half is close at hand. */
function distanceHome(x: number, hand: Hand): number {
  return Math.abs(x - fromLeft(HAND_MIDDLE_X, hand));
}

/** How far a finger gets after a slot before the track's next note, without end once the track is over. */
function travelBeforeNextNote(afterSlot: number, grid: PagedGrid, state: LayoutState): number {
  const later = state.upcomingSlots.filter((slot) => slot > afterSlot);

  if (later.length === 0) {
    return Number.POSITIVE_INFINITY;
  }

  return fingerTravel(Math.min(...later) - afterSlot, grid);
}

// ── Build-up holds ──────────────────────────────────────────────────────────

/** A build-up is held by the kick's hand, so the other hand keeps its taps where they were. */
export function buildUpHand(slot: number, grid: PagedGrid, variation: number): Hand {
  return homeHand("low", slot, grid, variation);
}

/**
 * Lays out a build-up hold at the edge of its hand's side ahead of every other
 * note, so the notes leading into it make way for its tail rather than the
 * other way round. Leaves the hand's clusters alone: it is idle until then.
 */
export function reserveHold(event: NoteEvent, hand: Hand, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  const endSlot = event.slot + event.durationSlots;
  const fits = (x: number) => isInReach(x, hand) && bodyFits(x, event.slot, endSlot, grid, state);
  const x = nudged(edgeOf(hand), fits);

  if (x === null) {
    return null;
  }

  const note = { slot: event.slot, kind: event.kind, xs: [x], durationSlots: event.durationSlots, dragNodes: [] };

  claimHold(note, grid, state);

  return note;
}

/** Reserves an already laid out hold, as a mirrored replay brings it back; false if it no longer fits. */
export function reservePlaced(note: PlacedNote, grid: PagedGrid, state: LayoutState): boolean {
  if (!placedFits(note, grid, state)) {
    return false;
  }

  claimHold(note, grid, state);

  return true;
}

/**
 * Not pruned like an ordinary placement: reservations are made for the whole
 * track up front, and pruning from a late one would drop the early ones.
 */
function claimHold(note: PlacedNote, grid: PagedGrid, state: LayoutState): void {
  const span = { fromSlot: note.slot, toSlot: note.slot + note.durationSlots, hand: handAt(note.xs[0]) };

  registerOccupancy(note, grid, state);
  state.busyHands.push(span);
  state.buildUps.push({ fromSlot: span.fromSlot, toSlot: span.toSlot, isLadder: state.buildUps.length % 2 === 1 });
}

/** The build-up held at a slot, if any. */
function buildUpAt(slot: number, state: LayoutState): BuildUp | undefined {
  return state.buildUps.find((buildUp) => slot >= buildUp.fromSlot && slot <= buildUp.toSlot);
}

// ── Single notes ────────────────────────────────────────────────────────────

/**
 * A single note goes to its hand's cluster: the next step of the stair or
 * column the hand is building, or the next anchor once the hand has rested,
 * the first of them the finger can get to. A hand with no clear spot in reach
 * passes the note to the other hand's cluster, if that hand is free and
 * rested, before it is pushed aside, as little out of reach as it can be.
 */
function placeSingle(event: NoteEvent, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  const hand = handFor(event, grid, state);

  if (hand === null) {
    return null;
  }

  const fits = singleFits(event, hand, grid, state);
  const candidates = singleCandidates(event, hand, grid, state);
  const preferred = candidates.find(reachableFits(event, hand, grid, state));

  if (preferred !== undefined) {
    return singleNote(event, hand, preferred, state);
  }

  const passed = passedOn(event, otherHand(hand), grid, state);

  if (passed) {
    return passed;
  }

  const x = nudged(withinReach(candidates[0], hand, event.slot, grid, state), fits);

  if (x === null) {
    return null;
  }

  return singleNote(event, hand, x, state);
}

function singleFits(event: NoteEvent, hand: Hand, grid: PagedGrid, state: LayoutState): (x: number) => boolean {
  const endSlot = event.slot + event.durationSlots;

  return (x) => isInReach(x, hand) && bodyFits(x, event.slot, endSlot, grid, state);
}

/** Fits, and the finger can get there from where it let go. */
function reachableFits(event: NoteEvent, hand: Hand, grid: PagedGrid, state: LayoutState): (x: number) => boolean {
  const fits = singleFits(event, hand, grid, state);

  return (x) => fits(x) && isReachable(x, hand, event.slot, grid, state);
}

function passedOn(event: NoteEvent, hand: Hand, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  const span = { fromSlot: event.slot, toSlot: event.slot + event.durationSlots };

  if (isBusy(hand, span, state) || !keepsUp(hand, event.slot, grid, state)) {
    return null;
  }

  const x = singleCandidates(event, hand, grid, state).find(reachableFits(event, hand, grid, state));

  if (x === undefined) {
    return null;
  }

  return singleNote(event, hand, x, state);
}

function singleNote(event: NoteEvent, hand: Hand, x: number, state: LayoutState): PlacedNote {
  rememberSingle(event, hand, x, state);

  if (event.durationSlots > 0) {
    state.busyHands.push({ fromSlot: event.slot, toSlot: event.slot + event.durationSlots, hand });
  }

  return { slot: event.slot, kind: event.kind, xs: [x], durationSlots: event.durationSlots, dragNodes: [] };
}

/** Screen positions in order of preference. */
function singleCandidates(event: NoteEvent, hand: Hand, grid: PagedGrid, state: LayoutState): number[] {
  const handState = state.hands[hand];
  const candidates: number[] = [];

  if (event.durationSlots >= LONG_HOLD_SLOTS) {
    candidates.push(edgeOf(hand));
  }

  if (continuesCluster(handState, event.slot, state)) {
    candidates.push(...clusterSteps(event, handState, hand, grid, state));
  } else {
    candidates.push(...anchorsFrom(handState.clusterCount + state.variation, hand));
  }

  return candidates.map(clampToPlayfield);
}

function edgeOf(hand: Hand): number {
  if (hand === "right") {
    return RIGHT_EDGE_X;
  }

  return LEFT_EDGE_X;
}

/** A cluster runs to CLUSTER_MAX_NOTES, or for as long as the hand keeps playing under a build-up. */
function continuesCluster(handState: HandState, slot: number, state: LayoutState): boolean {
  if (buildUpAt(slot, state)) {
    return slot - handState.lastSlot <= BUILD_UP_GAP_SLOTS;
  }

  if (handState.clusterSize >= CLUSTER_MAX_NOTES) {
    return false;
  }

  return slot - handState.lastSlot <= CLUSTER_GAP_SLOTS;
}

/** Every anchor, starting from the one this cluster is due. */
function anchorsFrom(first: number, hand: Hand): number[] {
  const anchors: number[] = [];

  for (let offset = 0; offset < CLUSTER_ANCHORS.length; offset++) {
    anchors.push(fromLeft(CLUSTER_ANCHORS[(first + offset) % CLUSTER_ANCHORS.length], hand));
  }

  return anchors;
}

/** The cluster's next step, turning back at the edge of the hand's half, and its reverse. */
function clusterSteps(
  event: NoteEvent,
  handState: HandState,
  hand: Hand,
  grid: PagedGrid,
  state: LayoutState,
): number[] {
  const step = clusterStepFor(event, handState, grid, state);
  const onwards = handState.lastX + handState.clusterDirection * step;
  const back = handState.lastX - handState.clusterDirection * step;
  const sidesteps = sidestepsFrom(handState);

  if (!isInReach(onwards, hand) || clampToPlayfield(onwards) !== onwards) {
    return [back, onwards, ...sidesteps.reverse()];
  }

  return [onwards, back, ...sidesteps];
}

/** Where a blocked step goes before anything is pushed: a full width beside the last note, still in the cluster. */
function sidestepsFrom(handState: HandState): number[] {
  return [
    handState.lastX + handState.clusterDirection * MAX_CLUSTER_STEP,
    handState.lastX - handState.clusterDirection * MAX_CLUSTER_STEP,
  ];
}

/**
 * A note stacking on the last sidesteps only as far as it must to clear it; any
 * other steps along a stair. Measured on screen, since around a page turn two
 * notes a beat apart can sit level.
 */
function clusterStepFor(event: NoteEvent, handState: HandState, grid: PagedGrid, state: LayoutState): number {
  const turns = grid.turns;
  const heightGap = Math.abs(scanYAt(event.slot, turns) - scanYAt(handState.lastSlot, turns));
  let clearance = 0;

  if (heightGap < NOTE_HEIGHT) {
    clearance = requiredGapAt(heightGap, 2 * NOTE_HALF_WIDTH) + STAIR_MARGIN;
  }

  if (stacksOn(event, handState, state)) {
    return clearance;
  }

  return Math.max(clearance, STAIR_STEP);
}

/** A repeated hit stacks in a column and a change of sound steps on, except under a build-up, whose shape decides. */
function stacksOn(event: NoteEvent, handState: HandState, state: LayoutState): boolean {
  const buildUp = buildUpAt(event.slot, state);

  if (buildUp) {
    return !buildUp.isLadder;
  }

  return event.voice === handState.lastVoice;
}

/**
 * A stair keeps heading the way it moved; a column's sidestep comes back on
 * the next note, so the column zigzags instead of drifting.
 */
function rememberSingle(event: NoteEvent, hand: Hand, x: number, state: LayoutState): void {
  const handState = state.hands[hand];

  if (!continuesCluster(handState, event.slot, state)) {
    startCluster(handState, hand, event, x);
    return;
  }

  const moved = x - handState.lastX;

  if (moved !== 0 && stacksOn(event, handState, state)) {
    handState.clusterDirection = -Math.sign(moved);
  } else if (moved !== 0) {
    handState.clusterDirection = Math.sign(moved);
  }

  handState.clusterSize++;
  handState.lastSlot = event.slot;
  handState.letGoSlot = event.slot + event.durationSlots;
  handState.lastX = x;
  handState.lastVoice = event.voice;
}

/** Clusters head inwards and outwards by turns. */
function startCluster(handState: HandState, hand: Hand, event: NoteEvent, x: number): void {
  handState.clusterCount++;
  handState.clusterSize = 1;
  handState.clusterDirection = inwardsFor(hand);

  if (handState.clusterCount % 2 === 0) {
    handState.clusterDirection = -inwardsFor(hand);
  }

  handState.lastSlot = event.slot;
  handState.letGoSlot = event.slot + event.durationSlots;
  handState.lastX = x;
  handState.lastVoice = event.voice;
}

// ── Chords ──────────────────────────────────────────────────────────────────

/**
 * Mirrored about the centre line at the first spacing that is clear and that
 * both hands can get to, else the first that is clear, else a single note:
 * one hand per side is what makes a chord read as a chord, and losing the
 * accent beats losing the hit. Each hand starts a cluster from its own member.
 */
function placeChord(event: NoteEvent, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  const span = { fromSlot: event.slot, toSlot: event.slot + event.durationSlots };

  if (isBusy("left", span, state) || isBusy("right", span, state)) {
    return placeSingle({ ...event, chordSize: 1 }, grid, state);
  }

  const xs = chordSpacing(event, span, grid, state);

  if (xs === undefined) {
    return placeSingle({ ...event, chordSize: 1 }, grid, state);
  }

  rememberChord(event, xs, state);

  return chordNote(event, xs);
}

function chordSpacing(event: NoteEvent, span: SlotSpan, grid: PagedGrid, state: LayoutState): number[] | undefined {
  const spacings = [...chordHalfGaps(event), WIDEST_HALF_GAP].map((halfGap) => mirroredChord(halfGap, event.chordSize));
  const clear = spacings.filter((xs) => xs.every((x) => bodyFits(x, span.fromSlot, span.toSlot, grid, state)));
  const reachable = clear.find((xs) => chordIsReachable(xs, event.slot, grid, state));

  if (reachable !== undefined) {
    return reachable;
  }

  return clear[0];
}

/** Each hand can get to its outer member. */
function chordIsReachable(xs: number[], slot: number, grid: PagedGrid, state: LayoutState): boolean {
  return isReachable(xs[0], "left", slot, grid, state) && isReachable(xs[xs.length - 1], "right", slot, grid, state);
}

function chordHalfGaps(event: NoteEvent): number[] {
  if (event.chordSize > 2) {
    return TRIPLE_HALF_GAPS;
  }

  if (event.durationSlots > 0) {
    return HELD_PAIR_HALF_GAPS;
  }

  return PAIR_HALF_GAPS[event.voice];
}

function mirroredChord(halfGap: number, chordSize: number): number[] {
  if (chordSize > 2) {
    return [CENTRE_X - halfGap, CENTRE_X, CENTRE_X + halfGap];
  }

  return [CENTRE_X - halfGap, CENTRE_X + halfGap];
}

/** A held pair ties up both hands until it lets go. */
function rememberChord(event: NoteEvent, xs: number[], state: LayoutState): void {
  for (const x of [xs[0], xs[xs.length - 1]]) {
    const hand = handAt(x);

    startCluster(state.hands[hand], hand, event, x);

    if (event.durationSlots > 0) {
      state.busyHands.push({ fromSlot: event.slot, toSlot: event.slot + event.durationSlots, hand });
    }
  }
}

function chordNote(event: NoteEvent, xs: number[]): PlacedNote {
  return { slot: event.slot, kind: event.kind, xs, durationSlots: event.durationSlots, dragNodes: [] };
}

// ── Drags ───────────────────────────────────────────────────────────────────

/**
 * The drag takes a shape whose head and nodes all clear what is on screen,
 * the one the finger can best follow; failing every shape, each node goes to
 * the nearest clear spot. A node with nowhere to go is left out, since a node
 * buried under another note is worse than none, and with half the drag left
 * out the drag is dropped.
 */
function placeDrag(event: NoteEvent, grid: PagedGrid, state: LayoutState): PlacedNote | null {
  const slots = dragSlots(event);
  const span = { fromSlot: slots[0], toSlot: slots[slots.length - 1] };
  const hands = dragHands(event, span, grid, state);
  const shape = clearDragShape(event, slots, hands, grid, state);

  if (!shape) {
    return null;
  }

  rememberDrag(event, shape, state);

  return {
    slot: event.slot,
    kind: "drag",
    xs: [shape.xs[0]],
    durationSlots: 0,
    dragNodes: shape.slots.slice(1).map((slot, index) => ({ slot, x: shape.xs[index + 1] })),
  };
}

/**
 * Where a drag's head and nodes go and the hand that plays it, which a drag
 * across the playfield no longer shows by its head.
 */
interface DragShape {
  hand: Hand;
  slots: number[];
  xs: number[];
}

/**
 * Drags change hands from one to the next, starting from the register's own
 * hand; a hand tied up anywhere along the drag is never asked to drag.
 */
function dragHands(event: NoteEvent, span: SlotSpan, grid: PagedGrid, state: LayoutState): Hand[] {
  let preferred = homeHand(event.voice, event.slot, grid, state.variation);

  if (modulo(state.dragCount, 2) === 1) {
    preferred = otherHand(preferred);
  }

  return [preferred, otherHand(preferred)].filter((hand) => !isBusy(hand, span, state));
}

/**
 * Of the shapes that clear the screen, hand by hand in order of preference,
 * the first the finger can follow, else the one it comes nearest to following;
 * failing every shape, each node pushed into the clear.
 */
function clearDragShape(
  event: NoteEvent,
  slots: number[],
  hands: Hand[],
  grid: PagedGrid,
  state: LayoutState,
): DragShape | null {
  const shapes = hands.flatMap((hand) => dragShapes(event, slots, hand, grid, state).map((xs) => ({ hand, slots, xs })));
  const clear = shapes.filter((shape) => dragFits(slots, shape.xs, grid, state.occupied));
  const easiest = leastStrained(clear, travelBeforeNextNote(slots[slots.length - 1], grid, state), grid, state);

  if (easiest) {
    return easiest;
  }

  for (const hand of hands) {
    const shape = nearestClearDrag(slots, fallbackShape(event, slots, hand, grid, state), hand, grid, state);

    if (shape) return shape;
  }

  return null;
}

/** The first shape of least strain. */
function leastStrained(shapes: DragShape[], homeTravel: number, grid: PagedGrid, state: LayoutState): DragShape | null {
  const strains = shapes.map((shape) => dragStrain(shape, homeTravel, grid, state));
  const least = strains.indexOf(Math.min(...strains));

  if (least < 0) {
    return null;
  }

  return shapes[least];
}

/**
 * How far the finger falls short of following a drag: how much further than it
 * can reach the head lies from where the hand let go, plus how much further the
 * last node lies from the middle of its half than the hand gets by the next
 * note. Zero for a drag it can follow.
 */
function dragStrain(shape: DragShape, homeTravel: number, grid: PagedGrid, state: LayoutState): number {
  const handState = state.hands[shape.hand];
  const headReach = fingerTravel(shape.slots[0] - handState.letGoSlot, grid);
  const headStrain = Math.max(0, Math.abs(shape.xs[0] - handState.lastX) - headReach);
  const tailStrain = Math.max(0, distanceHome(shape.xs[shape.xs.length - 1], shape.hand) - homeTravel);

  return headStrain + tailStrain;
}

function dragSlots(event: NoteEvent): number[] {
  return [event.slot, ...event.dragNodeSlots.map((offset) => event.slot + offset)];
}

/**
 * Screen positions for the head and every node, one array per shape, in order
 * of preference, on the drag line first and then shifted off it.
 */
function dragShapes(event: NoteEvent, slots: number[], hand: Hand, grid: PagedGrid, state: LayoutState): number[][] {
  return localDragShapes(event, slots, grid, state).map((xs) => xs.map((x) => clampToPlayfield(fromRight(x, hand))));
}

/**
 * Shapes for a right-hand drag: a constellation of its melody where the
 * melody has a shape, else a smooth sweep, curve or slide, bowing out and in
 * by turns from one drag to the next.
 */
function localDragShapes(event: NoteEvent, slots: number[], grid: PagedGrid, state: LayoutState): number[][] {
  return lanesFor(event).flatMap((lane) => {
    return laneShapes(event, slots, grid, lane, state).flatMap((xs) => {
      return lane.shifts.map((shift) => xs.map((x) => x + shift));
    });
  });
}

/** A drag free to cross the playfield that finds no room there keeps to its own half. */
function lanesFor(event: NoteEvent): Lane[] {
  if (event.reach === "whole") {
    return [WIDE_LANE, HAND_LANE];
  }

  if (event.reach === "pair") {
    return [PAIR_LANE];
  }

  return [HAND_LANE];
}

/** The lane a drag that fits nowhere keeps to. */
function ownLaneOf(event: NoteEvent): Lane {
  if (event.reach === "pair") {
    return PAIR_LANE;
  }

  return HAND_LANE;
}

function laneShapes(event: NoteEvent, slots: number[], grid: PagedGrid, lane: Lane, state: LayoutState): number[][] {
  const first = modulo(state.dragCount + state.variation, 2) * 2 - 1;

  if (event.isGlide) {
    return glideShapes(slots, grid.turns, lane, first);
  }

  const smooth = smoothShapes(event, slots, grid, lane, first, sweepFamilyFor(state));

  if (!hasContour(event.dragPitches)) {
    return smooth;
  }

  return [starShape(event.dragPitches, slots, grid, lane, 1), starShape(event.dragPitches, slots, grid, lane, -1), ...smooth];
}

/**
 * A glide bows out across every page it crosses and back, the other way on the
 * next page, so its run down one page and up the next draws an oval across the
 * turn. It keeps the arc however few its nodes: on a fast page a glide has one
 * at the page's edge and one at its middle, and that is enough to draw it.
 */
function glideShapes(slots: number[], turns: PageTurns, lane: Lane, first: number): number[][] {
  return [pageSweepShape(slots, turns, lane, "arc", -first), pageSweepShape(slots, turns, lane, "arc", first)];
}

function sweepFamilyFor(state: LayoutState): SweepFamily {
  return SWEEP_FAMILIES[modulo(state.songStyle + state.sectionIndex + state.variation, SWEEP_FAMILIES.length)];
}

/** Every family, the given one first, for a sweep its own family has no room for. */
function familiesFrom(family: SweepFamily): SweepFamily[] {
  const first = SWEEP_FAMILIES.indexOf(family);

  return SWEEP_FAMILIES.map((_, index) => SWEEP_FAMILIES[(first + index) % SWEEP_FAMILIES.length]);
}

/** The shape a drag that fits nowhere is pushed into the clear from: its first in its own lane. */
function fallbackShape(event: NoteEvent, slots: number[], hand: Hand, grid: PagedGrid, state: LayoutState): number[] {
  const xs = laneShapes(event, slots, grid, ownLaneOf(event), state)[0];

  return xs.map((x) => clampToPlayfield(fromRight(x, hand)));
}

function smoothShapes(
  event: NoteEvent,
  slots: number[],
  grid: PagedGrid,
  lane: Lane,
  first: number,
  family: SweepFamily,
): number[][] {
  const turns = grid.turns;

  if (isPageSweep(slots, turns)) {
    return familiesFrom(family).flatMap((each) => [
      pageSweepShape(slots, turns, lane, each, -first),
      pageSweepShape(slots, turns, lane, each, first),
    ]);
  }

  const direction = contourDirection(event.dragPitches, -first);

  if (event.dragNodeSlots.length >= SWEEP_MIN_TRAILING_NODES) {
    return [curveShape(slots, lane, direction), curveShape(slots, lane, -direction)];
  }

  return [slideShape(slots.length, lane, direction), slideShape(slots.length, lane, -direction)];
}

// ── Melody contours ─────────────────────────────────────────────────────────

function hasContour(pitches: number[]): boolean {
  if (pitches.length < CONTOUR_MIN_NODES) {
    return false;
  }

  const range = Math.max(...pitches) - Math.min(...pitches);

  if (range < CONTOUR_MIN_RANGE) {
    return false;
  }

  return movesAsLine(pitches) || repeatsAsFigure(pitches, range);
}

function movesAsLine(pitches: number[]): boolean {
  let carriedOn = 0;

  for (let index = 2; index < pitches.length; index++) {
    const before = pitches[index - 1] - pitches[index - 2];
    const step = pitches[index] - pitches[index - 1];

    if (before * step > 0) carriedOn++;
  }

  return carriedOn / (pitches.length - 2) >= CONTOUR_MIN_LINE_SHARE;
}

function repeatsAsFigure(pitches: number[], range: number): boolean {
  for (let lag = 1; lag <= CONTOUR_MAX_LAG && pitches.length - lag >= CONTOUR_MIN_STEPS; lag++) {
    if (closeShare(pitches, lag, range * CONTOUR_CLOSE_SHARE_OF_RANGE) >= CONTOUR_MIN_FIGURE_SHARE) return true;
  }

  return false;
}

/** The share of notes within the closeness of the note lag places before them. */
function closeShare(pitches: number[], lag: number, closeness: number): number {
  let close = 0;

  for (let index = lag; index < pitches.length; index++) {
    if (Math.abs(pitches[index] - pitches[index - lag]) <= closeness) close++;
  }

  return close / (pitches.length - lag);
}

/** Outwards for a melody that rises from head to last node, inwards for one that falls. */
function contourDirection(pitches: number[], fallback: number): number {
  if (pitches.length < 2) {
    return fallback;
  }

  const rise = pitches[pitches.length - 1] - pitches[0];

  if (Math.abs(rise) < CONTOUR_MIN_TREND) {
    return fallback;
  }

  return Math.sign(rise);
}

/**
 * Each node in the column its pitch ranks in among the drag's own notes,
 * higher further out for orientation 1, so the trail draws the melody like a
 * constellation. A jump too wide for a finger to slide in the time between
 * two nodes is cut short.
 */
function starShape(pitches: number[], slots: number[], grid: PagedGrid, lane: Lane, orientation: number): number[] {
  const lowest = Math.min(...pitches);
  const range = Math.max(...pitches) - lowest;
  const xs: number[] = [];

  pitches.forEach((pitch, index) => {
    const column = Math.round(((pitch - lowest) / range) * (STAR_COLUMNS - 1));
    const wanted = lane.centre + orientation * lane.bulge * ((2 * column) / (STAR_COLUMNS - 1) - 1);

    xs.push(withinSlideOf(xs, wanted, slots, index, grid));
  });

  return xs;
}

function withinSlideOf(xs: number[], wanted: number, slots: number[], index: number, grid: PagedGrid): number {
  if (index === 0) {
    return wanted;
  }

  const previous = xs[index - 1];
  const gapSec = ((slots[index] - slots[index - 1]) / SLOTS_PER_BEAT) * grid.beatPeriodSec;
  const reach = MAX_DRAG_SPEED * gapSec;

  return Math.min(previous + reach, Math.max(previous - reach, wanted));
}

// ── Smooth shapes ───────────────────────────────────────────────────────────

function isPageSweep(slots: number[], turns: PageTurns): boolean {
  if (slots[slots.length - 1] - slots[0] < slotsPerPageAt(slots[0], turns) * PAGE_SWEEP_MIN_PAGES) {
    return false;
  }

  return slotsByPage(slots, turns).every((pageSlots) => showsArc(pageSlots, turns));
}

function showsArc(pageSlots: number[], turns: PageTurns): boolean {
  if (pageSlots.length < PAGE_SWEEP_MIN_NODES_PER_PAGE) {
    return false;
  }

  return pageSlots.some((slot) => {
    const scanY = scanYAt(slot, turns);

    return scanY >= PAGE_MIDDLE_FROM && scanY <= PAGE_MIDDLE_TO;
  });
}

/**
 * Across each page from the drag line at one page edge to the line again at
 * the other, straying out by the family's profile on the way and the other
 * way on the next page.
 */
function pageSweepShape(slots: number[], turns: PageTurns, lane: Lane, family: SweepFamily, bow: number): number[] {
  const headPage = pageOfSlot(slots[0], turns);

  return slots.map((slot) => {
    let side = bow;

    if (modulo(pageOfSlot(slot, turns) - headPage, 2) === 1) {
      side = -bow;
    }

    return lane.centre + side * lane.bulge * sweepProfile(family, scanYAt(slot, turns));
  });
}

/**
 * How far out a sweep stands at each height of the page, zero at both edges:
 * half a sine for an arc, a whole one for a wave, and for a zigzag straight
 * lines out, across and back.
 */
function sweepProfile(family: SweepFamily, scanY: number): number {
  if (family === "wave") {
    return Math.sin(2 * Math.PI * scanY);
  }

  if (family === "zigzag") {
    return triangleWave(scanY);
  }

  return Math.sin(Math.PI * scanY);
}

function triangleWave(phase: number): number {
  if (phase < 0.25) {
    return 4 * phase;
  }

  if (phase < 0.75) {
    return 2 - 4 * phase;
  }

  return 4 * phase - 4;
}

/** A quarter sine across the drag line, outwards for direction 1, steep first and easing off. */
function curveShape(slots: number[], lane: Lane, direction: number): number[] {
  return progressOf(slots).map((progress) => {
    return lane.centre + direction * lane.curveBulge * (2 * Math.sin((Math.PI / 2) * progress) - 1);
  });
}

/** Each node's place in the drag's time, from 0 at the head to 1 at the last node. */
function progressOf(slots: number[]): number[] {
  const first = slots[0];
  const length = slots[slots.length - 1] - first;

  return slots.map((slot) => (slot - first) / length);
}

/** A straight line across the drag line, outwards for direction 1. */
function slideShape(nodeCount: number, lane: Lane, direction: number): number[] {
  const middle = (nodeCount - 1) / 2;
  const xs: number[] = [];

  for (let index = 0; index < nodeCount; index++) {
    xs.push(lane.centre + direction * lane.slideStep * (index - middle));
  }

  return xs;
}

function dragFits(slots: number[], xs: number[], grid: PagedGrid, occupied: Occupancy[]): boolean {
  const headSpan = { fromSlot: slots[0], toSlot: slots[0] };

  if (!isClear(xs[0], headSpan, NOTE_HALF_WIDTH, grid, occupied)) {
    return false;
  }

  return slots.slice(1).every((slot, index) => {
    return isClear(xs[index + 1], { fromSlot: slot, toSlot: slot }, CHAIN_HALF_WIDTH, grid, occupied);
  });
}

/** Each node of the wanted shape moved to the nearest clear spot within the hand's reach, or left out. */
function nearestClearDrag(
  slots: number[],
  wanted: number[],
  hand: Hand,
  grid: PagedGrid,
  state: LayoutState,
): DragShape | null {
  const head = nudged(wanted[0], (x) => isInReach(x, hand) && bodyFits(x, slots[0], slots[0], grid, state));

  if (head === null) {
    return null;
  }

  const kept: DragShape = { hand, slots: [slots[0]], xs: [head] };

  for (let index = 1; index < slots.length; index++) {
    const span = { fromSlot: slots[index], toSlot: slots[index] };
    const x = nudged(wanted[index], (candidate) => {
      return isInReach(candidate, hand) && isClear(candidate, span, CHAIN_HALF_WIDTH, grid, state.occupied);
    });

    if (x === null) continue;

    kept.slots.push(slots[index]);
    kept.xs.push(x);
  }

  if (kept.slots.length < Math.max(2, slots.length / 2)) {
    return null;
  }

  return kept;
}

/** The dragging hand ends up at the last node, and starts a cluster afresh after it. */
function rememberDrag(event: NoteEvent, shape: DragShape, state: LayoutState): void {
  const handState = state.hands[shape.hand];
  const lastSlot = shape.slots[shape.slots.length - 1];

  state.busyHands.push({ fromSlot: shape.slots[0], toSlot: lastSlot, hand: shape.hand });
  state.dragCount++;
  handState.lastSlot = lastSlot;
  handState.letGoSlot = lastSlot;
  handState.lastX = shape.xs[shape.xs.length - 1];
  handState.lastVoice = event.voice;
  handState.clusterSize = CLUSTER_MAX_NOTES;
}

// ── Short drags ─────────────────────────────────────────────────────────────

/**
 * Where the screen is crowded, each hand's cluster of taps that does not line
 * up in one column becomes one short drag, straightened from its first tap to
 * its last where that line is clear and slow enough to slide, else through the
 * taps where they are. Takes the whole chart's notes in time order, holds
 * already trimmed, so each line clears what comes after it as well as what
 * came before.
 */
export function chainCrowdedClusters(notes: PlacedNote[], grid: PagedGrid, holdClearanceSlots: number): PlacedNote[] {
  const footprints = notes.map((note) => footprintOf(note, grid.turns));
  const chained: (PlacedNote | null)[] = [...notes];

  for (const cluster of crowdedClusters(notes, grid, holdClearanceSlots)) {
    const drag = shortDrag(cluster.map((index) => notes[index]), othersOf(footprints, cluster), grid);

    if (drag) replaceCluster(cluster, drag, chained, footprints, grid.turns);
  }

  return chained.filter((note) => note !== null);
}

/** Puts the drag in place of the cluster's taps, and its footprint in place of theirs. */
function replaceCluster(
  cluster: number[],
  drag: PlacedNote,
  chained: (PlacedNote | null)[],
  footprints: Occupancy[][],
  turns: PageTurns,
): void {
  for (const index of cluster) {
    chained[index] = null;
    footprints[index] = [];
  }

  chained[cluster[0]] = drag;
  footprints[cluster[0]] = footprintOf(drag, turns);
}

/** Every hand's clusters that are not one column and come clear of any hold, on a crowded screen, earliest first. */
function crowdedClusters(notes: PlacedNote[], grid: PagedGrid, holdClearanceSlots: number): number[][] {
  const clusters = [...handClusters(notes, "left", grid.turns), ...handClusters(notes, "right", grid.turns)];

  return clusters
    .filter((cluster) => !isOneColumn(cluster, notes) && !isDuringHold(cluster, notes, holdClearanceSlots))
    .filter((cluster) => cluster.some((index) => isCrowded(notes, notes[index].slot, grid)))
    .sort((first, second) => first[0] - second[0]);
}

/**
 * A hand's runs of single taps on one page, as indexes into the notes: each
 * tap within a beat of the one before, as many as a cluster holds. Any other
 * note the hand plays ends the run.
 */
function handClusters(notes: PlacedNote[], hand: Hand, turns: PageTurns): number[][] {
  const clusters: number[][] = [[]];

  notes.forEach((note, index) => {
    if (touchesHalf(note, hand)) extendClusters(clusters, notes, index, turns);
  });

  return clusters.filter((cluster) => cluster.length > 1);
}

/** A tap that follows on joins the latest cluster, a later one starts the next, and any other note closes it. */
function extendClusters(clusters: number[][], notes: PlacedNote[], index: number, turns: PageTurns): void {
  const note = notes[index];
  const current = clusters[clusters.length - 1];

  if (!isSingleTap(note)) {
    clusters.push([]);
    return;
  }

  if (current.length > 0 && !joinsCluster(notes[current[current.length - 1]], current.length, note, turns)) {
    clusters.push([index]);
    return;
  }

  current.push(index);
}

function touchesHalf(note: PlacedNote, hand: Hand): boolean {
  return note.xs.some((x) => handAt(x) === hand) || note.dragNodes.some((node) => handAt(node.x) === hand);
}

function isSingleTap(note: PlacedNote): boolean {
  return note.kind === "tap" && note.xs.length === 1;
}

function joinsCluster(last: PlacedNote, size: number, note: PlacedNote, turns: PageTurns): boolean {
  if (size >= CLUSTER_MAX_NOTES || note.slot - last.slot > CLUSTER_GAP_SLOTS) {
    return false;
  }

  return pageOfSlot(note.slot, turns) === pageOfSlot(last.slot, turns);
}

function isOneColumn(cluster: number[], notes: PlacedNote[]): boolean {
  return cluster.every((index) => notes[index].xs[0] === notes[cluster[0]].xs[0]);
}

/**
 * While one hand holds, and until it is free again, the other plays only taps,
 * which is what hold tails were trimmed for. That keeps build-ups' columns and
 * ladders taps too.
 */
function isDuringHold(cluster: number[], notes: PlacedNote[], holdClearanceSlots: number): boolean {
  return cluster.some((index) => isHeldAt(notes[index].slot, notes, holdClearanceSlots));
}

/** Whether some hold is down at a slot, or let go too recently for its hand to play again. */
function isHeldAt(slot: number, notes: PlacedNote[], holdClearanceSlots: number): boolean {
  return notes.some((note) => {
    return note.durationSlots > 0 && slot >= note.slot && slot < note.slot + note.durationSlots + holdClearanceSlots;
  });
}

/** Whether the notes hit around a slot, every chord member counted, fill the screen. */
function isCrowded(notes: PlacedNote[], slot: number, grid: PagedGrid): boolean {
  const reachSlots = (CO_VISIBLE_SEC / 2 / grid.beatPeriodSec) * SLOTS_PER_BEAT;
  let drawn = 0;

  for (const note of notes) {
    if (Math.abs(note.slot - slot) <= reachSlots) drawn += note.xs.length;
  }

  return drawn >= CROWDED_SCREEN_NOTES;
}

function othersOf(footprints: Occupancy[][], cluster: number[]): Occupancy[] {
  return footprints.filter((_, index) => !cluster.includes(index)).flat();
}

function shortDrag(taps: PlacedNote[], others: Occupancy[], grid: PagedGrid): PlacedNote | null {
  const slots = taps.map((tap) => tap.slot);
  const tapped = taps.map((tap) => tap.xs[0]);
  const shape = [straightened(slots, tapped), tapped].find((xs) => {
    return canSlide(slots, xs, grid) && dragFits(slots, xs, grid, others);
  });

  if (!shape) {
    return null;
  }

  return {
    slot: slots[0],
    kind: "drag",
    xs: [shape[0]],
    durationSlots: 0,
    dragNodes: slots.slice(1).map((slot, index) => ({ slot, x: shape[index + 1] })),
  };
}

/** Evenly in time along the line from the first position to the last, clamped where rounding at an edge leaves the playfield. */
function straightened(slots: number[], xs: number[]): number[] {
  const first = xs[0];
  const last = xs[xs.length - 1];

  return progressOf(slots).map((progress) => clampToPlayfield(first + (last - first) * progress));
}

function canSlide(slots: number[], xs: number[], grid: PagedGrid): boolean {
  return slots.slice(1).every((slot, index) => {
    const gapSec = ((slot - slots[index]) / SLOTS_PER_BEAT) * grid.beatPeriodSec;

    return Math.abs(xs[index + 1] - xs[index]) <= MAX_DRAG_SPEED * gapSec;
  });
}

// ── Overlap ─────────────────────────────────────────────────────────────────

/**
 * The nearest position to the wanted one that clears everything on screen
 * around it. Two notes drawn on top of each other are unreadable and
 * unhittable, so this overrides the pattern.
 */
function nudged(wanted: number, fits: (x: number) => boolean): number | null {
  const clear = candidateAnchors(wanted).find(fits);

  if (clear === undefined) {
    return null;
  }

  return clear;
}

/**
 * A note's head needs its full width of room. A hold's tail is drawn thin, so
 * across the rest of its span it only needs its own.
 */
function bodyFits(x: number, slot: number, endSlot: number, grid: PagedGrid, state: LayoutState): boolean {
  if (!isClear(x, { fromSlot: slot, toSlot: slot }, NOTE_HALF_WIDTH, grid, state.occupied)) {
    return false;
  }

  if (endSlot <= slot) {
    return true;
  }

  return isClear(x, { fromSlot: slot, toSlot: endSlot }, HOLD_TAIL_HALF_WIDTH, grid, state.occupied);
}

function isClear(x: number, span: SlotSpan, halfWidth: number, grid: PagedGrid, occupied: Occupancy[]): boolean {
  return worstClearance(x, span, halfWidth, grid, occupied) >= 0;
}

/**
 * Whether an already placed note still clears everything around it. A replayed
 * section keeps the notes of its source verbatim, so its first bar can land on
 * top of whatever the previous section ended with.
 */
export function placedFits(note: PlacedNote, grid: PagedGrid, state: LayoutState): boolean {
  const bodiesFit = note.xs.every((x) => bodyFits(x, note.slot, endSlotOf(note), grid, state));

  if (!bodiesFit) {
    return false;
  }

  return note.dragNodes.every((node) => {
    return isClear(node.x, { fromSlot: node.slot, toSlot: node.slot }, CHAIN_HALF_WIDTH, grid, state.occupied);
  });
}

/** The wanted position first, then alternating outwards from it. */
function candidateAnchors(anchor: number): number[] {
  const anchors = [clampToPlayfield(anchor)];

  for (let step = 1; step <= NUDGE_STEPS; step++) {
    anchors.push(clampToPlayfield(anchor + step * NUDGE_STEP));
    anchors.push(clampToPlayfield(anchor - step * NUDGE_STEP));
  }

  return anchors;
}

/** Negative when some note already on screen sits too close to this position. */
function worstClearance(
  x: number,
  span: SlotSpan,
  halfWidth: number,
  grid: PagedGrid,
  occupied: Occupancy[],
): number {
  const scanY = scanYRange(span.fromSlot, span.toSlot, grid.turns);
  let worst = Infinity;

  for (const taken of occupied) {
    if (!sharesTheScreen(taken, span, grid)) continue;

    const heightGap = scanYGap(taken.scanY, scanY);

    if (heightGap >= NOTE_HEIGHT) continue;

    worst = Math.min(worst, Math.abs(taken.x - x) - requiredGapAt(heightGap, halfWidth + taken.halfWidth));
  }

  return worst;
}

function sharesTheScreen(taken: Occupancy, span: SlotSpan, grid: PagedGrid): boolean {
  const slotGap = Math.max(0, taken.fromSlot - span.toSlot, span.fromSlot - taken.toSlot);

  return (slotGap / SLOTS_PER_BEAT) * grid.beatPeriodSec < CO_VISIBLE_SEC;
}

/**
 * Horizontal clearance two drawn things need at a given vertical separation.
 * Level with each other they must be their summed half-widths apart; a note
 * body's height apart they may share an x.
 */
function requiredGapAt(heightGap: number, summedHalfWidths: number): number {
  const closeness = 1 - (heightGap / NOTE_HEIGHT) * (heightGap / NOTE_HEIGHT);

  return summedHalfWidths * Math.sqrt(Math.max(0, closeness));
}

function registerOccupancy(note: PlacedNote, grid: PagedGrid, state: LayoutState): void {
  state.occupied.push(...footprintOf(note, grid.turns));
}

/**
 * A note claims a body-sized patch where it sits. A hold claims that patch too,
 * plus the narrow slab its tail runs down.
 */
function footprintOf(note: PlacedNote, turns: PageTurns): Occupancy[] {
  const headY = scanYRange(note.slot, note.slot, turns);
  const footprint: Occupancy[] = [];

  for (const x of note.xs) {
    footprint.push({ fromSlot: note.slot, toSlot: note.slot, scanY: headY, x, halfWidth: NOTE_HALF_WIDTH });
    footprint.push(...holdTailOf(note, x, turns));
  }

  for (const node of note.dragNodes) {
    const scanY = scanYRange(node.slot, node.slot, turns);

    footprint.push({ fromSlot: node.slot, toSlot: node.slot, scanY, x: node.x, halfWidth: CHAIN_HALF_WIDTH });
  }

  return footprint;
}

function holdTailOf(note: PlacedNote, x: number, turns: PageTurns): Occupancy[] {
  if (note.durationSlots <= 0) {
    return [];
  }

  const endSlot = note.slot + note.durationSlots;

  return [{ fromSlot: note.slot, toSlot: endSlot, scanY: scanYRange(note.slot, endSlot, turns), x, halfWidth: HOLD_TAIL_HALF_WIDTH }];
}

function pruneOccupancy(slot: number, grid: PagedGrid, state: LayoutState): void {
  const windowSlots = (CO_VISIBLE_SEC / grid.beatPeriodSec) * SLOTS_PER_BEAT;

  state.occupied = state.occupied.filter((taken) => taken.toSlot >= slot - windowSlots);
}

// ── Note geometry ───────────────────────────────────────────────────────────

function endSlotOf(note: PlacedNote): number {
  if (note.dragNodes.length > 0) {
    return note.dragNodes[note.dragNodes.length - 1].slot;
  }

  return note.slot + note.durationSlots;
}

function clampToPlayfield(x: number): number {
  return Math.min(PLAYFIELD_MAX_X, Math.max(PLAYFIELD_MIN_X, x));
}

function modulo(value: number, divisor: number): number {
  return ((value % divisor) + divisor) % divisor;
}
