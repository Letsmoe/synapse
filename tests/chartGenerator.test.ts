import { test, expect, describe } from "bun:test";
import { analyzeAudio, type AudioAnalysis } from "../frontend/src/lib/chart/analyze";
import { buildChart, pageTurnsFor } from "../frontend/src/lib/chart/generator/chart";
import {
  beatsPerPageFor,
  offsetTicksOf,
  pageTurnsOf,
  scanYAt,
  slotsPerPageAt,
  SLOTS_PER_BEAT,
  TICKS_PER_SLOT,
} from "../frontend/src/lib/chart/generator/pageGeometry";
import type { Section } from "../frontend/src/lib/chart/dsp/structure";
import { DIFFICULTIES, specForDifficulty } from "../frontend/src/lib/chart/generator/difficulty";
import { getScanLineY, tickToSeconds } from "../frontend/src/lib/game/chart";
import type { Chart, ChartNote } from "../frontend/src/lib/game/chart";
import { NoteType } from "../frontend/src/lib/game/types";
import type { Swell } from "../frontend/src/lib/chart/dsp/swells";
import { SAMPLE_RATE, synthesizeTrack, type BarLayer } from "./synthesizeTrack";

const TRACK_BPM = 128;
const OFFSET_SEC = 0.25;

const FULL_BAR: BarLayer[] = ["kick", "snare", "hats"];
const KICK_BAR: BarLayer[] = ["kick"];
const CHORD_BAR: BarLayer[] = ["kick", "snare", "hats", "chords"];
// About one and a half analysis frames.
const BAR_LINE_TOLERANCE_SEC = 0.015;

function repeatBar(layers: BarLayer[], count: number): BarLayer[][] {
  return Array.from({ length: count }, () => layers);
}

const track = synthesizeTrack({
  bpm: TRACK_BPM,
  offsetSec: OFFSET_SEC,
  bars: repeatBar(FULL_BAR, 32),
});

const analysis = analyzeAudio(track.mono, SAMPLE_RATE);

// A pad ringing through half of every bar is what a chart should hold, and an
// arpeggio of sixteenths is the steady stream it should sweep.
const HELD_BAR: BarLayer[] = ["kick", "snare", "hats", "pad"];
const STREAM_BAR: BarLayer[] = ["kick", "snare", "arpeggio"];

const heldAnalysis = analyzeAudio(
  synthesizeTrack({ bpm: TRACK_BPM, offsetSec: OFFSET_SEC, bars: repeatBar(HELD_BAR, 32) }).mono,
  SAMPLE_RATE,
);
const streamAnalysis = analyzeAudio(
  synthesizeTrack({ bpm: TRACK_BPM, offsetSec: OFFSET_SEC, bars: repeatBar(STREAM_BAR, 32) }).mono,
  SAMPLE_RATE,
);

// A drone coming in for eight bars lifts the track's floor the way a build-up
// does, and is what a chart should hold through.
const BUILD_UP_BAR: BarLayer[] = ["kick", "snare", "hats", "drone"];
const BUILD_UP_START_BEAT = 32;
const BUILD_UP_MIN_BEATS = 4;
// Too few beats before its section ends for a build-up to be held there.
const EARLY_SWELL_LEAD_BEATS = 2;
const buildUpAnalysis = analyzeAudio(
  synthesizeTrack({
    bpm: TRACK_BPM,
    offsetSec: OFFSET_SEC,
    bars: [...repeatBar(FULL_BAR, 8), ...repeatBar(BUILD_UP_BAR, 8), ...repeatBar(FULL_BAR, 8)],
  }).mono,
  SAMPLE_RATE,
);

// A riff under the arpeggio is a second stream at once, which a loud passage
// sweeps with both hands. Below expert the arpeggio is charted only on the
// eighths the riff plays too, which makes the two one stream.
const TWIN_STREAM_BAR: BarLayer[] = ["kick", "snare", "arpeggio", "riff"];
const twinStreamAnalysis = analyzeAudio(
  synthesizeTrack({ bpm: TRACK_BPM, offsetSec: OFFSET_SEC, bars: repeatBar(TWIN_STREAM_BAR, 32) }).mono,
  SAMPLE_RATE,
);
// A kick and a snare at this tempo bring back half bars whose shift outwards
// would take a hand's note past the edge of the playfield.
const KICK_SNARE_BAR: BarLayer[] = ["kick", "snare"];
const EDGE_SHIFT_BPM = 100;
const edgeShiftAnalysis = analyzeAudio(
  synthesizeTrack({ bpm: EDGE_SHIFT_BPM, offsetSec: OFFSET_SEC, bars: repeatBar(KICK_SNARE_BAR, 32) }).mono,
  SAMPLE_RATE,
);
// A page where the track is at its loudest earns several times the notes of
// one where it is at its quietest.
const LOUD_TO_QUIET_NOTES = 2;
// Loud enough to be charted fully, short of the loudness that lets drags
// cross the playfield.
const MODERATE_LOUDNESS = 0.6;
// A drag follows its melody when how far out each node sits rises and falls
// with the pitch of its note, or falls and rises where the outward shape had
// no room.
const MELODY_FOLLOW_CORRELATION = 0.8;
const MELODY_FOLLOW_SHARE = 0.5;

// Each hand keeps to its own half, short of the centre line.
const HAND_REACH_FROM_CENTRE = 0.05;
// Two quick taps by one hand belong to one cluster: a column or a short stair.
const CLUSTER_MAX_STEP = 0.22;
const CLUSTER_SHARE = 0.85;

// A build-up is charted as densely as the loudest passage, however quiet it is.
const BUILD_UP_DENSITY_GAIN = 2;
// Through a build-up the free hand's column or ladder carries on across rests
// of up to two beats.
const BUILD_UP_GAP_BEATS = 2;
// A second build-up, earlier in the track than the drone's, so the track has
// one of each shape: the first stacks a column, the next climbs a ladder.
const EARLY_BUILD_UP: Swell = { startBeat: 8, endBeat: 24, voice: "mid" };

// A half bar whose single taps fall where an earlier one's did takes its
// shape again: as it was, mirrored onto the other hand, shifted along each
// hand's half by this much, or both.
const MOTIF_SHIFT = 0.1;
const MOTIF_COPY_SHARE = 0.9;
const MOTIF_TRANSFORMS = ["same", "mirror", "shift", "mirrorShift"];
const HALF_BAR_BEATS = 2;
const BAR_BEATS = 4;

// Where the screen is crowded, a hand's cluster that does not line up plays as
// one short drag: a cluster's notes at most, each within a beat of the last,
// kept to the hand's half and to one page, and drawn straight unless the
// straight line has no room.
const SHORT_DRAG_MAX_NODES = 4;
const SHORT_DRAG_STRAIGHT_SHARE = 0.85;

// A riff alone for eight bars between two loud passages is a bridge, and the
// riff alone again at the end is an outro.
const LOUD_STREAM_BAR: BarLayer[] = ["kick", "snare", "hats", "arpeggio"];
const RIFF_BAR: BarLayer[] = ["riff"];
const bridgeAnalysis = analyzeAudio(
  synthesizeTrack({
    bpm: TRACK_BPM,
    offsetSec: OFFSET_SEC,
    bars: [
      ...repeatBar(LOUD_STREAM_BAR, 16),
      ...repeatBar(RIFF_BAR, 8),
      ...repeatBar(LOUD_STREAM_BAR, 16),
      ...repeatBar(RIFF_BAR, 8),
    ],
  }).mono,
  SAMPLE_RATE,
);
// Through a bridge the higher difficulties glide: long drags, a node on the
// beat at most, each lasting longer than a page and together carrying most
// of the bridge. A quiet outro may thin a sweep to the same pace, but its
// drags stay a texture.
const GLIDE_COVER_SHARE = 0.5;

// A player follows the chart with one finger per hand. A finger lands this far
// from where it let go without travelling, and beyond that covers this many
// playfield widths a second. While one finger holds or drags, the other keeps
// to its own side of it, this far clear; two drags at once may cross.
const FINGER_REACH = 0.12;
const FINGER_SPEED = 1.5;
const FINGER_GAP = 0.12;
const FINGER_TOLERANCE = 1e-6;

// A passage that comes back without the arpeggio in its last bars: the repeat
// is the same section, but its copy of the source's notes may only keep those
// the music still plays.
const ARPEGGIO_BAR: BarLayer[] = ["kick", "snare", "hats", "arpeggio"];
const fadingRepeatAnalysis = analyzeAudio(
  synthesizeTrack({
    bpm: TRACK_BPM,
    offsetSec: OFFSET_SEC,
    bars: [
      ...repeatBar(ARPEGGIO_BAR, 16),
      ...repeatBar(KICK_BAR, 8),
      ...repeatBar(ARPEGGIO_BAR, 12),
      ...repeatBar(FULL_BAR, 4),
      ...repeatBar(KICK_BAR, 8),
    ],
  }).mono,
  SAMPLE_RATE,
);

describe("audio analysis", () => {
  test("recovers the tempo of a synthetic track", () => {
    expect(analysis.grid).not.toBeNull();
    expect(analysis.grid!.bpm).toBeGreaterThan(TRACK_BPM * 0.98);
    expect(analysis.grid!.bpm).toBeLessThan(TRACK_BPM * 1.02);
  });

  test("locks the beat grid onto the first beat", () => {
    const { firstBeatSec, beatPeriodSec } = analysis.grid!;
    const phase = Math.abs(((OFFSET_SEC - firstBeatSec) / beatPeriodSec) % 1);

    expect(Math.min(phase, 1 - phase) * beatPeriodSec).toBeLessThan(0.03);
  });

  test("quantizes onsets onto known subdivisions", () => {
    expect(analysis.onsetsOnGrid.length).toBeGreaterThan(100);

    for (const onset of analysis.onsetsOnGrid) {
      expect([1, 2, 3, 4]).toContain(onset.subdivision);
    }
  });

  test("separates the three drum registers", () => {
    const voices = new Set(analysis.onsetsOnGrid.map((onset) => onset.voice));

    expect([...voices].sort()).toEqual(["high", "low", "mid"]);
  });
});

describe("chart building", () => {
  test.each(DIFFICULTIES)("%s places every note on a real hit", (difficulty) => {
    const chart = buildChart(analysis, difficulty);
    const times = noteTimes(chart);

    expect(times.length).toBeGreaterThan(20);

    for (const timeSec of times) {
      expect(nearestHitDistance(timeSec)).toBeLessThan(0.06);
    }
  });

  test.each(DIFFICULTIES)("%s honours its spacing and chord limits", (difficulty) => {
    const chart = buildChart(analysis, difficulty);
    const spec = specForDifficulty(difficulty);

    expectMinimumInterval(chart, spec.minNoteIntervalSec);
    expectChordWidth(chart, spec.maxNotesPerTick);
  });

  test.each(DIFFICULTIES)("%s stays under its density budget", (difficulty) => {
    const chart = buildChart(analysis, difficulty);
    const spec = specForDifficulty(difficulty);

    expect(hitCount(chart) / chart.length).toBeLessThanOrEqual(spec.targetNotesPerSecond * 1.1);
  });

  test("difficulty raises the note count monotonically", () => {
    const counts = DIFFICULTIES.map((difficulty) => hitCount(buildChart(analysis, difficulty)));

    for (let index = 1; index < counts.length; index++) {
      expect(counts[index]).toBeGreaterThan(counts[index - 1]);
    }
  });

  test.each(DIFFICULTIES)("%s keeps every note inside the playfield", (difficulty) => {
    for (const trackAnalysis of [analysis, edgeShiftAnalysis]) {
      const xs = allNoteX(buildChart(trackAnalysis, difficulty));

      expect(xs.filter((x) => x < 0.08 || x > 0.92)).toEqual([]);
    }
  });

  test.each(DIFFICULTIES)("%s never draws two notes on top of each other", (difficulty) => {
    const chart = buildChart(analysis, difficulty);

    expectNoOverlap(chart);
  });

  test.each(DIFFICULTIES)("%s keeps holds a minority of its notes", (difficulty) => {
    const chart = buildChart(heldAnalysis, difficulty);
    const spec = specForDifficulty(difficulty);
    const holds = chart.note_list.filter(isHold);

    expect(holds.length / chart.note_list.length).toBeLessThanOrEqual(spec.holdShare);
  });

  test("holds a sound that rings on", () => {
    expect(buildChart(heldAnalysis, "normal").note_list.filter(isHold).length).toBeGreaterThan(0);
  });

  test.each(DIFFICULTIES)("%s never holds a drum hit", (difficulty) => {
    expect(buildChart(analysis, difficulty).note_list.filter(isHold).length).toBe(0);
  });

  test("sweeps a steady stream", () => {
    const drags = buildChart(streamAnalysis, "chaos").note_list.filter(
      (note) => note.type === NoteType.Chain,
    );

    expect(drags.length).toBeGreaterThan(0);
  });

  test.each(["hard", "expert", "chaos"] as const)("%s sweeps a steady stream across a whole page", (difficulty) => {
    const chart = buildChart(streamAnalysis, difficulty);
    const pageTicks = beatsPerPageFor(chart.bpm) * chart.time_base;
    const spans = chart.note_list
      .filter((note) => note.nodes)
      .map((note) => note.nodes![note.nodes!.length - 1].tick - note.nodes![0].tick);

    expect(Math.max(0, ...spans)).toBeGreaterThanOrEqual(pageTicks);
  });

  test.each(DIFFICULTIES)("%s gives loud pages more notes than quiet ones", (difficulty) => {
    const half = Math.floor(analysis.loudness.length / 2);
    const loudness = analysis.loudness.map((_, beat) => Number(beat >= half));
    const chart = buildChart({ ...analysis, loudness }, difficulty);
    const quiet = hitsInBeatRange(chart, analysis, 0, half);
    const loud = hitsInBeatRange(chart, analysis, half, analysis.loudness.length);

    expect(quiet).toBeGreaterThan(0);
    expect(loud).toBeGreaterThanOrEqual(quiet * LOUD_TO_QUIET_NOTES);
  });

  test.each(["hard", "expert", "chaos"] as const)("%s thins a sweep's nodes where the track is quiet", (difficulty) => {
    const quietAnalysis = { ...streamAnalysis, loudness: streamAnalysis.loudness.map(() => 0) };
    const loudNodes = mostDragNodesOnAPage(buildChart(streamAnalysis, difficulty));
    const quietNodes = mostDragNodesOnAPage(buildChart(quietAnalysis, difficulty));

    expect(quietNodes).toBeGreaterThan(0);
    expect(quietNodes).toBeLessThan(loudNodes);
  });

  test.each(["hard", "expert", "chaos"] as const)("%s lets a lone sweep cross the playfield where the track is loud", (difficulty) => {
    const drags = buildChart(streamAnalysis, difficulty).note_list.filter((note) => note.nodes);

    expect(drags.some(crossesCentre)).toBe(true);
  });

  test.each(["expert", "chaos"] as const)("%s sweeps two loud streams with both hands at once", (difficulty) => {
    const chart = buildChart(twinStreamAnalysis, difficulty);

    expect(handPairs(chart).length).toBeGreaterThan(0);
  });

  test.each(["expert", "chaos"] as const)("%s taps nothing while both hands drag", (difficulty) => {
    const chart = buildChart(twinStreamAnalysis, difficulty);

    for (const [first, second] of handPairs(chart)) {
      const fromTick = Math.max(first.nodes![0].tick, second.nodes![0].tick);
      const toTick = Math.min(lastNodeTick(first), lastNodeTick(second));
      const taps = chart.note_list.filter((note) => !note.nodes && note.tick! >= fromTick && note.tick! <= toTick);

      expect(taps).toEqual([]);
    }
  });

  test.each(["hard", "expert", "chaos"] as const)("%s draws a melody's rise and fall along its drag", (difficulty) => {
    const melodic = withRisingMelody(streamAnalysis);
    const chart = buildChart(melodic, difficulty);
    const drags = chart.note_list.filter((note) => note.nodes && note.nodes.length >= 4);
    const following = drags.filter((drag) => {
      const pitches = drag.nodes!.map((node) => risingPitchAt(node.tick, chart, melodic));
      const outwards = drag.nodes!.map((node) => Math.abs(node.x - 0.5));

      return Math.abs(correlation(pitches, outwards)) >= MELODY_FOLLOW_CORRELATION;
    });

    expect(drags.length).toBeGreaterThan(0);
    expect(following.length / drags.length).toBeGreaterThanOrEqual(MELODY_FOLLOW_SHARE);
  });

  test("songs of different lengths sweep the same stream in different shapes", () => {
    const longer = analyzeAudio(
      synthesizeTrack({ bpm: TRACK_BPM, offsetSec: OFFSET_SEC, bars: repeatBar(STREAM_BAR, 33) }).mono,
      SAMPLE_RATE,
    );
    const first = firstDragXs(buildChart(streamAnalysis, "chaos"));
    const second = firstDragXs(buildChart(longer, "chaos"));

    expect(first.length).toBeGreaterThan(0);
    expect(second).not.toEqual(first);
  });

  test.each(DIFFICULTIES)("%s holds through a build-up", (difficulty) => {
    const chart = buildChart(buildUpAnalysis, difficulty);

    expect(buildUpHoldsFrom(chart, buildUpAnalysis, BUILD_UP_START_BEAT).length).toBe(1);
  });

  test.each(DIFFICULTIES)("%s holds a build-up that swells just before a section from the section's start", (difficulty) => {
    const earlySwells = buildUpAnalysis.swells.map((swell) => ({
      ...swell,
      startBeat: swell.startBeat - EARLY_SWELL_LEAD_BEATS,
    }));
    const earlyAnalysis = { ...buildUpAnalysis, swells: earlySwells };
    const chart = buildChart(earlyAnalysis, difficulty);

    expect(buildUpAnalysis.sections.some((section) => section.startBeat === BUILD_UP_START_BEAT)).toBe(true);
    expect(buildUpHoldsFrom(chart, earlyAnalysis, BUILD_UP_START_BEAT).length).toBe(1);
  });

  test.each(DIFFICULTIES)("%s leaves only the free hand to play during a build-up", (difficulty) => {
    expectHoldsRelease(buildChart(buildUpAnalysis, difficulty), specForDifficulty(difficulty).minNoteIntervalSec);
  });

  test.each(DIFFICULTIES)("%s charts a build-up as densely as the loudest passage", (difficulty) => {
    const quiet = { ...buildUpAnalysis, loudness: buildUpAnalysis.loudness.map(() => 0) };
    const chart = buildChart(quiet, difficulty);
    const unheld = buildChart({ ...quiet, swells: [] }, difficulty);
    const holds = buildUpHoldsFrom(chart, quiet, BUILD_UP_START_BEAT);

    expect(holds.length).toBe(1);
    expect(notesDuring(chart, holds[0]).length).toBeGreaterThan(notesDuring(unheld, holds[0]).length * BUILD_UP_DENSITY_GAIN);
  });

  test.each(DIFFICULTIES)("%s stacks one build-up's taps in a column and climbs the next one's on a ladder", (difficulty) => {
    const twice = { ...buildUpAnalysis, swells: [EARLY_BUILD_UP, ...buildUpAnalysis.swells] };
    const chart = buildChart(twice, difficulty);
    const column = freeHandSteps(chart, buildUpHoldsFrom(chart, twice, EARLY_BUILD_UP.startBeat)[0]);
    const ladder = freeHandSteps(chart, buildUpHoldsFrom(chart, twice, BUILD_UP_START_BEAT)[0]);
    const clustered = column.filter((step) => Math.abs(step) <= CLUSTER_MAX_STEP);

    expect(column.some((step) => step === 0)).toBe(true);
    expect(clustered.length).toBeGreaterThanOrEqual(column.length * CLUSTER_SHARE);
    expect(ladder.length).toBeGreaterThan(0);

    for (const step of ladder) {
      expect(step).not.toBe(0);
      expect(Math.abs(step)).toBeLessThanOrEqual(CLUSTER_MAX_STEP);
    }
  });

  test.each(DIFFICULTIES)("%s keeps every single tap in its hand's half", (difficulty) => {
    const singles = singleTaps(buildChart(analysis, difficulty));

    expect(singles.length).toBeGreaterThan(0);

    for (const note of singles) {
      expect(Math.abs(note.x! - 0.5)).toBeGreaterThanOrEqual(HAND_REACH_FROM_CENTRE);
    }
  });

  test.each(DIFFICULTIES)("%s groups a hand's quick taps into clusters", (difficulty) => {
    const chart = buildChart(analysis, difficulty);
    const steps = quickStepsPerHand(chart);
    const close = steps.filter((step) => step <= CLUSTER_MAX_STEP);

    expect(close.length).toBeGreaterThanOrEqual(steps.length * CLUSTER_SHARE);
  });

  test.each(["expert", "chaos"] as const)("%s draws a crowded hand's scattered cluster as one short drag", (difficulty) => {
    const chart = buildChart(streamAnalysis, difficulty);
    const shortDrags = shortDragsOf(chart);

    expect(shortDrags.length).toBeGreaterThan(0);

    for (const drag of shortDrags) {
      expect(new Set(drag.nodes!.map((node) => isOnRight(node.x))).size).toBe(1);
      expect(new Set(drag.nodes!.map((node) => pageIndexOf(chart, node.tick))).size).toBe(1);
    }
  });

  test.each(["expert", "chaos"] as const)("%s draws its short drags straight where there is room", (difficulty) => {
    const shortDrags = shortDragsOf(buildChart(streamAnalysis, difficulty));
    const straight = shortDrags.filter(isStraight);

    expect(shortDrags.length).toBeGreaterThan(0);
    expect(straight.length).toBeGreaterThanOrEqual(shortDrags.length * SHORT_DRAG_STRAIGHT_SHARE);
  });

  test.each(["normal", "hard"] as const)("%s keeps a cluster's taps where the screen has room", (difficulty) => {
    expect(shortDragsOf(buildChart(streamAnalysis, difficulty))).toEqual([]);
  });

  // Above normal the drum loop's half bars are their own mirror images, and the
  // copy two beats on sits level with them across a page turn, so most copies
  // have no room; the shape is asserted where the loop leaves it room.
  test.each(["easy", "normal"] as const)("%s repeats a half bar's shape where its rhythm returns, mirrored and shifted by turns", (difficulty) => {
    const copies = halfBarCopies(buildChart(analysis, difficulty), analysis);
    const found = copies.filter((transform) => transform !== null);

    expect(copies.length).toBeGreaterThan(0);
    expect(found.length).toBeGreaterThanOrEqual(copies.length * MOTIF_COPY_SHARE);
    expect(new Set(found)).toEqual(new Set(MOTIF_TRANSFORMS));
  });

  test.each(DIFFICULTIES)("%s keeps holds and drags clear of their neighbours", (difficulty) => {
    expectNoOverlap(buildChart(heldAnalysis, difficulty));
    expectNoOverlap(buildChart(streamAnalysis, difficulty));
  });

  test.each(DIFFICULTIES)("%s ends every hold on a half-beat line", (difficulty) => {
    const chart = buildChart(heldAnalysis, difficulty);
    const offsetTicks = offsetTicksOf(heldAnalysis.grid!);

    for (const hold of chart.note_list.filter(isHold)) {
      expect((hold.tick! + hold.duration! - offsetTicks) % (chart.time_base / 2)).toBe(0);
    }
  });

  test.each(DIFFICULTIES)("%s mirrors every chord about the centre", (difficulty) => {
    for (const source of [analysis, heldAnalysis]) {
      const pairs = tickGroups(buildChart(source, difficulty)).filter(isChordPair);

      pairs.forEach(({ notes }) => expect(notes[0].x! + notes[1].x!).toBeCloseTo(1, 9));
    }
  });

  test("strikes three-note chords only where a section opens", () => {
    const chordAnalysis = analyzeAudio(chordTrack(TRACK_BPM, OFFSET_SEC).mono, SAMPLE_RATE);
    const chart = buildChart(chordAnalysis, "chaos");
    const offsetTicks = offsetTicksOf(chordAnalysis.grid!);
    const openings = chordAnalysis.sections.map((section) => offsetTicks + section.startBeat * chart.time_base);
    const triples = tickGroups(chart).filter((group) => group.notes.length === 3);

    expect(triples.length).toBeGreaterThan(0);

    for (const triple of triples) {
      expect(openings.some((tick) => triple.tick >= tick && triple.tick < tick + chart.time_base)).toBe(true);
    }
  });

  test.each(DIFFICULTIES)("%s keeps drags a texture rather than the chart", (difficulty) => {
    const chart = buildChart(analysis, difficulty);
    const spec = specForDifficulty(difficulty);
    const dragNodes = chart.note_list
      .filter((note) => note.type === NoteType.Chain)
      .reduce((total, note) => total + (note.nodes?.length ?? 0), 0);

    expect(dragNodes / hitCount(chart)).toBeLessThanOrEqual(spec.dragShare + 0.15);
  });

  test.each(DIFFICULTIES)("%s leaves only the free hand to play during a hold", (difficulty) => {
    const chart = buildChart(heldAnalysis, difficulty);
    const spec = specForDifficulty(difficulty);

    expectHoldsRelease(chart, spec.minNoteIntervalSec);
  });

  test("pages tile the track without gaps", () => {
    const pages = buildChart(analysis, "hard").page_list;

    expect(pages.length).toBeGreaterThan(0);

    for (let index = 1; index < pages.length; index++) {
      expect(pages[index].start_tick).toBe(pages[index - 1].end_tick);
    }
  });

  test("note ids are handed out in play order", () => {
    const chart = buildChart(analysis, "expert");
    const times = noteTimes(chart);

    chart.note_list.forEach((note, index) => expect(note.id).toBe(index));

    for (let index = 1; index < times.length; index++) {
      expect(times[index]).toBeGreaterThanOrEqual(times[index - 1]);
    }
  });
});

describe("bar lines", () => {
  // Kick on every beat and the snare on two and four look alike from any beat,
  // so only the chord changing on the bar line says where the bar starts.
  test.each([
    [128, 0.9],
    [96, 0.4],
    [120, 1.25],
    [110, 1.5],
    [100, 2.1],
  ])("finds the bar line from the harmony at %d BPM after %ds", (bpm, offsetSec) => {
    const grid = analyzeAudio(chordTrack(bpm, offsetSec).mono, SAMPLE_RATE).grid!;
    const barStartBeat = Math.round((offsetSec - grid.firstBeatSec) / grid.beatPeriodSec);

    expect(grid.downbeatPhase).toBe(barStartBeat % 4);
  });

  // Fast songs turn every half bar, so their pages land on half-bar lines too.
  test.each([
    [120, 1.25, 4],
    [170, 0.6, 2],
  ])("turns a %d BPM track's page every %d beats, on its bar lines", (bpm, offsetSec, beatsPerPage) => {
    const chart = buildChart(analyzeAudio(chordTrack(bpm, offsetSec).mono, SAMPLE_RATE), "hard");
    const pageSec = (beatsPerPage * 60) / bpm;
    const [leadIn, ...pages] = chart.page_list;

    expect(leadIn.start_tick).toBe(0);
    expect(leadIn.scan_line_direction).toBe(1);

    for (const page of pages) {
      const pagesIn = (tickToSeconds(page.start_tick, chart.bpm, chart.time_base) - offsetSec) / pageSec;

      expect(page.end_tick - page.start_tick).toBe(beatsPerPage * chart.time_base);
      expect(Math.abs(pagesIn - Math.round(pagesIn)) * pageSec).toBeLessThan(BAR_LINE_TOLERANCE_SEC);
    }
  });

  // The layout keeps notes apart by where the scan line meets them, so its page
  // model must match the one the game draws, including a lead-in that is not a
  // whole page long and holds the beats before the first page turn.
  const pickupGrids = [
    { ...analysis.grid!, downbeatPhase: 3 },
    { ...analysis.grid!, bpm: 170, beatPeriodSec: 60 / 170, downbeatPhase: 3 },
  ];

  test("charts the beats before the first page turn", () => {
    const chart = buildChart({ ...analysis, grid: pickupGrids[0] }, "expert");
    const leadInEndSec = tickToSeconds(chart.page_list[0].end_tick, chart.bpm, chart.time_base);

    expect(noteTimes(chart).filter((timeSec) => timeSec < leadInEndSec).length).toBeGreaterThan(0);
  });

  test.each(pickupGrids)("lays notes out against the scan line the game draws at $bpm BPM", (pickupGrid) => {
    const chart = buildChart({ ...analysis, grid: pickupGrid }, "expert");
    const turns = pageTurnsOf(pickupGrid);
    const offsetTicks = offsetTicksOf(pickupGrid);

    for (let slot = 0; slot <= 6 * slotsPerPageAt(0, turns); slot++) {
      const timeSec = tickToSeconds(offsetTicks + slot * TICKS_PER_SLOT, chart.bpm, chart.time_base);
      const drawnY = getScanLineY(timeSec, chart.page_list, chart.bpm, chart.time_base);

      expect(scanYAt(slot, turns)).toBeCloseTo(drawnY, 9);
    }
  });

  test.each(DIFFICULTIES)("%s keeps notes before the first page turn apart", (difficulty) => {
    for (const pickupGrid of pickupGrids) {
      expectNoOverlap(buildChart({ ...analysis, grid: pickupGrid }, difficulty));
    }
  });
});

describe("finger movement", () => {
  const tracks: [string, AudioAnalysis][] = [
    ["steady", analysis],
    ["held", heldAnalysis],
    ["stream", streamAnalysis],
    ["twin stream", twinStreamAnalysis],
    ["build-up", buildUpAnalysis],
    ["bridge", bridgeAnalysis],
  ];

  test.each(DIFFICULTIES)("%s plays with two fingers, each getting from note to note in time", (difficulty) => {
    for (const [name, source] of tracks) {
      expect({ name, stuckAtSec: firstUnplayableSec(buildChart(source, difficulty)) }).toEqual({ name, stuckAtSec: null });
    }
  });

  test.each(["hard", "expert", "chaos"] as const)("%s leaves the free hand only the half bars while the other sweeps", (difficulty) => {
    for (const [name, source] of tracks) {
      expect({ name, offHalfBar: tapsOffHalfBarsDuringSweeps(buildChart(source, difficulty), source) }).toEqual({ name, offHalfBar: [] });
    }
  });
});

describe("sound", () => {
  test("the repeat with a passage gone is still found as a repeat", () => {
    expect(fadingRepeatAnalysis.sections.some((section) => section.repeatOfIndex >= 0)).toBe(true);
  });

  test.each(DIFFICULTIES)("%s puts a hit only where the music sounds, in a repeat as well", (difficulty) => {
    const chart = buildChart(fadingRepeatAnalysis, difficulty);
    const sounding = new Set(fadingRepeatAnalysis.onsetsOnGrid.map((onset) => Math.round(onset.beatPosition * SLOTS_PER_BEAT)));
    const offset = offsetTicksOf(fadingRepeatAnalysis.grid!);
    const silent = hitTicksOf(chart).filter((tick) => !sounding.has((tick - offset) / TICKS_PER_SLOT));

    expect(silent).toEqual([]);
  });
});

describe("musical structure", () => {
  const structured = synthesizeTrack({
    bpm: TRACK_BPM,
    offsetSec: OFFSET_SEC,
    bars: [...repeatBar(KICK_BAR, 16), ...repeatBar(FULL_BAR, 16), ...repeatBar(KICK_BAR, 16)],
  });
  const structuredAnalysis = analyzeAudio(structured.mono, SAMPLE_RATE);

  test("splits the track where the instrumentation changes", () => {
    expect(structuredAnalysis.sections.length).toBeGreaterThan(1);
  });

  test("recognises the returning section", () => {
    const repeats = structuredAnalysis.sections.filter((section) => section.repeatOfIndex >= 0);

    expect(repeats.length).toBeGreaterThan(0);
  });

  test("chaos turns pages a bar at a time through quiet sections and every half bar through loud ones", () => {
    const chart = buildChart(structuredAnalysis, "chaos");
    const [quietIntro, loud, quietOutro] = structuredAnalysis.sections;

    expect(meanLoudnessOf(structuredAnalysis, loud)).toBeGreaterThan(meanLoudnessOf(structuredAnalysis, quietIntro));
    expect(new Set(pageBeatsWithin(chart, structuredAnalysis, quietIntro))).toEqual(new Set([BAR_BEATS]));
    expect(new Set(pageBeatsWithin(chart, structuredAnalysis, loud))).toEqual(new Set([HALF_BAR_BEATS]));
    expect(new Set(pageBeatsWithin(chart, structuredAnalysis, quietOutro))).toEqual(new Set([BAR_BEATS]));
  });

  test.each(DIFFICULTIES.filter((difficulty) => difficulty !== "chaos"))("%s turns pages at one speed throughout", (difficulty) => {
    const chart = buildChart(structuredAnalysis, difficulty);
    const lengths = structuredAnalysis.sections.flatMap((section) => pageBeatsWithin(chart, structuredAnalysis, section));

    expect(new Set(lengths)).toEqual(new Set([beatsPerPageFor(chart.bpm)]));
  });

  test("chaos pages tile the track without gaps as their speed changes", () => {
    const pages = buildChart(structuredAnalysis, "chaos").page_list;

    for (let index = 1; index < pages.length; index++) {
      expect(pages[index].start_tick).toBe(pages[index - 1].end_tick);
    }
  });

  test("lays chaos notes out against the scan line the game draws as its pages change speed", () => {
    const chart = buildChart(structuredAnalysis, "chaos");
    const turns = pageTurnsFor(structuredAnalysis, "chaos");
    const offsetTicks = offsetTicksOf(structuredAnalysis.grid!);
    const endTick = chart.page_list[chart.page_list.length - 1].end_tick;

    expect(turns.stretches.length).toBeGreaterThan(1);

    for (let slot = 0; offsetTicks + slot * TICKS_PER_SLOT < endTick; slot++) {
      const timeSec = tickToSeconds(offsetTicks + slot * TICKS_PER_SLOT, chart.bpm, chart.time_base);
      const drawnY = getScanLineY(timeSec, chart.page_list, chart.bpm, chart.time_base);

      expect(scanYAt(slot, turns)).toBeCloseTo(drawnY, 9);
    }
  });

  test("a returning section replays the chart of its first appearance", () => {
    const chart = buildChart(structuredAnalysis, "hard");
    const repeated = structuredAnalysis.sections.find((section) => section.repeatOfIndex >= 0)!;
    const source = structuredAnalysis.sections[repeated.repeatOfIndex];
    const shiftTicks = (repeated.startBeat - source.startBeat) * chart.time_base;

    const inSource = ticksInBeatRange(chart, structuredAnalysis, source.startBeat, source.endBeat);
    const inRepeat = ticksInBeatRange(
      chart,
      structuredAnalysis,
      repeated.startBeat,
      repeated.endBeat,
    );

    // The replay is clipped at its own end and loses any opening note that
    // collides with what the previous section left on screen, so it is asserted
    // as a subsequence of the source rather than as an exact copy.
    const shifted = inSource.map((tick) => tick + shiftTicks);

    expect(inRepeat.length).toBeGreaterThan(0);
    expect(inRepeat.length).toBeGreaterThan(inSource.length * 0.8);
    expectSubsequence(inRepeat, shifted);
  });

  test("a returning section mirrors the chart of its first appearance", () => {
    const chart = buildChart(structuredAnalysis, "hard");
    const repeated = structuredAnalysis.sections.find((section) => section.repeatOfIndex >= 0)!;
    const source = structuredAnalysis.sections[repeated.repeatOfIndex];
    const shiftTicks = (repeated.startBeat - source.startBeat) * chart.time_base;
    const inSource = new Set(ticksInBeatRange(chart, structuredAnalysis, source.startBeat, source.endBeat));
    const inRepeat = new Set(ticksInBeatRange(chart, structuredAnalysis, repeated.startBeat, repeated.endBeat));
    const singles = singleTaps(chart);
    const sourceX = new Map(
      singles.filter((note) => inSource.has(note.tick!)).map((note) => [note.tick! + shiftTicks, note.x!] as const),
    );
    const matched = singles.filter((note) => inRepeat.has(note.tick!) && sourceX.has(note.tick!));
    const mirrored = matched.filter((note) => Math.abs(note.x! - (1 - sourceX.get(note.tick!)!)) < 1e-9);

    expect(matched.length).toBeGreaterThan(0);
    expect(mirrored.length).toBeGreaterThanOrEqual(matched.length * 0.8);
  });

  test("finds the bridge between the loud passages", () => {
    const [loud, bridge, loudAgain, outro] = bridgeAnalysis.sections;

    expect(bridgeAnalysis.sections.length).toBe(4);
    expect(meanLoudnessOf(bridgeAnalysis, bridge)).toBeLessThan(meanLoudnessOf(bridgeAnalysis, loud));
    expect(meanLoudnessOf(bridgeAnalysis, bridge)).toBeLessThan(meanLoudnessOf(bridgeAnalysis, loudAgain));
    expect(meanLoudnessOf(bridgeAnalysis, outro)).toBeLessThan(meanLoudnessOf(bridgeAnalysis, loudAgain));
  });

  test.each(["hard", "expert", "chaos"] as const)("%s glides through a bridge a beat at a time across whole pages", (difficulty) => {
    const chart = buildChart(bridgeAnalysis, difficulty);
    const bridge = bridgeAnalysis.sections[1];
    const glides = glidesWithin(chart, bridgeAnalysis, bridge);
    const pageTicks = Math.max(...pageBeatsWithin(chart, bridgeAnalysis, bridge)) * chart.time_base;
    const spans = glides.map((glide) => lastNodeTick(glide) - glide.nodes![0].tick);

    expect(glides.length).toBeGreaterThan(0);
    expect(glides.flatMap((glide) => glide.nodes!).filter((node) => !isOnBeat(chart, bridgeAnalysis, node.tick))).toEqual([]);
    expect(Math.min(...spans)).toBeGreaterThan(pageTicks);
    expect(glideShareOf(chart, bridgeAnalysis, bridge)).toBeGreaterThanOrEqual(GLIDE_COVER_SHARE);
  });

  test.each(["hard", "expert", "chaos"] as const)("%s carries a bridge on glides but not the outro", (difficulty) => {
    const chart = buildChart(bridgeAnalysis, difficulty);

    expect(glideShareOf(chart, bridgeAnalysis, bridgeAnalysis.sections[3])).toBeLessThan(GLIDE_COVER_SHARE);
  });

  test.each(["easy", "normal"] as const)("%s taps through a bridge", (difficulty) => {
    const chart = buildChart(bridgeAnalysis, difficulty);

    expect(glidesWithin(chart, bridgeAnalysis, bridgeAnalysis.sections[1])).toEqual([]);
  });

  test.each(DIFFICULTIES)("%s keeps a bridge's notes apart and inside the playfield", (difficulty) => {
    const chart = buildChart(bridgeAnalysis, difficulty);

    expectNoOverlap(chart);
    expect(allNoteX(chart).filter((x) => x < 0.08 || x > 0.92)).toEqual([]);
  });

  test("the busier half of a track carries more notes", () => {
    const rising = synthesizeTrack({
      bpm: TRACK_BPM,
      offsetSec: OFFSET_SEC,
      bars: [...repeatBar(KICK_BAR, 16), ...repeatBar(FULL_BAR, 16)],
    });
    const chart = buildChart(analyzeAudio(rising.mono, SAMPLE_RATE), "hard");
    const times = noteTimes(chart);
    const halfway = chart.length / 2;

    const early = times.filter((timeSec) => timeSec < halfway).length;
    const late = times.filter((timeSec) => timeSec >= halfway).length;

    expect(late).toBeGreaterThan(early);
  });
});

// ── Helpers ─────────────────────────────────────────────────────────────────

function chordTrack(bpm: number, offsetSec: number) {
  return synthesizeTrack({ bpm, offsetSec, bars: repeatBar(CHORD_BAR, 24) });
}

function startTickOf(note: ChartNote): number {
  if (note.nodes && note.nodes.length > 0) {
    return note.nodes[0].tick;
  }

  return note.tick!;
}

function noteTimes(chart: Chart): number[] {
  return chart.note_list.map((note) => tickToSeconds(startTickOf(note), chart.bpm, chart.time_base));
}

/** What the player actually hits: a drag counts once per node. */
function hitCount(chart: Chart): number {
  return chart.note_list.reduce((total, note) => {
    if (note.nodes) {
      return total + note.nodes.length;
    }

    return total + 1;
  }, 0);
}

function allNoteX(chart: Chart): number[] {
  return chart.note_list.flatMap((note) => {
    if (note.nodes) {
      return note.nodes.map((node) => node.x);
    }

    return [note.x!];
  });
}

function nearestHitDistance(timeSec: number): number {
  let nearest = Infinity;

  for (const hit of track.hitTimes) {
    nearest = Math.min(nearest, Math.abs(hit - timeSec));
  }

  return nearest;
}

/** Hits, counting every drag node, from the start of one beat to the start of another. */
function hitsInBeatRange(chart: Chart, source: AudioAnalysis, startBeat: number, endBeat: number): number {
  const startTick = offsetTicksOf(source.grid!) + startBeat * chart.time_base;
  const endTick = offsetTicksOf(source.grid!) + endBeat * chart.time_base;
  const ticks = chart.note_list.flatMap((note) => {
    if (note.nodes) {
      return note.nodes.map((node) => node.tick);
    }

    return [note.tick!];
  });

  return ticks.filter((tick) => tick >= startTick && tick < endTick).length;
}

function mostDragNodesOnAPage(chart: Chart): number {
  const nodeTicks = chart.note_list.filter((note) => note.nodes).flatMap((note) => note.nodes!.map((node) => node.tick));
  const perPage = chart.page_list.map((page) => {
    return nodeTicks.filter((tick) => tick >= page.start_tick && tick < page.end_tick).length;
  });

  return Math.max(0, ...perPage);
}

function crossesCentre(drag: ChartNote): boolean {
  const xs = drag.nodes!.map((node) => node.x);

  return Math.min(...xs) < 0.5 && Math.max(...xs) > 0.5;
}

function lastNodeTick(drag: ChartNote): number {
  return drag.nodes![drag.nodes!.length - 1].tick;
}

/** Drags played at the same time, one wholly on each half. */
function handPairs(chart: Chart): [ChartNote, ChartNote][] {
  const drags = chart.note_list.filter((note) => note.nodes);
  const pairs: [ChartNote, ChartNote][] = [];

  drags.forEach((first, index) => {
    for (const second of drags.slice(index + 1)) {
      const overlaps = first.nodes![0].tick <= lastNodeTick(second) && second.nodes![0].tick <= lastNodeTick(first);

      if (overlaps && onOppositeHalves(first, second)) pairs.push([first, second]);
    }
  });

  return pairs;
}

function onOppositeHalves(first: ChartNote, second: ChartNote): boolean {
  const firstSides = new Set(first.nodes!.map((node) => isOnRight(node.x)));
  const secondSides = new Set(second.nodes!.map((node) => isOnRight(node.x)));

  return firstSides.size === 1 && secondSides.size === 1 && [...firstSides][0] !== [...secondSides][0];
}

/** The stream track with its high register rising across every two beats, at a moderate loudness. */
function withRisingMelody(source: AudioAnalysis): AudioAnalysis {
  const onsetsOnGrid = source.onsetsOnGrid.map((onset) => ({ ...onset, pitchNorm: (onset.beatPosition % 2) / 2 }));

  return { ...source, onsetsOnGrid, loudness: source.loudness.map(() => MODERATE_LOUDNESS) };
}

function risingPitchAt(tick: number, chart: Chart, source: AudioAnalysis): number {
  const beat = (tick - offsetTicksOf(source.grid!)) / chart.time_base;

  return (beat % 2) / 2;
}

function correlation(first: number[], second: number[]): number {
  const firstMean = first.reduce((total, value) => total + value, 0) / first.length;
  const secondMean = second.reduce((total, value) => total + value, 0) / second.length;
  let together = 0;
  let firstSpread = 0;
  let secondSpread = 0;

  first.forEach((value, index) => {
    together += (value - firstMean) * (second[index] - secondMean);
    firstSpread += (value - firstMean) ** 2;
    secondSpread += (second[index] - secondMean) ** 2;
  });

  return together / Math.sqrt(firstSpread * secondSpread);
}

function firstDragXs(chart: Chart): number[] {
  const drag = chart.note_list.find((note) => note.nodes);

  if (!drag) {
    return [];
  }

  return drag.nodes!.map((node) => node.x);
}

function ticksInBeatRange(
  chart: Chart,
  source: AudioAnalysis,
  startBeat: number,
  endBeat: number,
): number[] {
  const offsetTicks = Math.round((source.grid!.firstBeatSec * chart.bpm * chart.time_base) / 60);
  const startTick = offsetTicks + startBeat * chart.time_base;
  const endTick = offsetTicks + endBeat * chart.time_base;

  return chart.note_list
    .map(startTickOf)
    .filter((tick) => tick >= startTick && tick < endTick);
}

function expectMinimumInterval(chart: Chart, minIntervalSec: number): void {
  const distinct = [...new Set(noteTimes(chart))].sort((first, second) => first - second);

  for (let index = 1; index < distinct.length; index++) {
    expect(distinct[index] - distinct[index - 1]).toBeGreaterThan(minIntervalSec * 0.95);
  }
}

// What a note takes up on screen, as a share of the playfield. Notes are
// static and the beam sweeps over them, so two of them at the same height are
// drawn on top of each other however far apart in time they are.
const NOTE_HEIGHT = 0.17;
const NOTE_HALF_WIDTH = 0.1;
const HOLD_TAIL_HALF_WIDTH = 0.03;
// A drag node is drawn smaller than a tap, so it clears its neighbours at a
// smaller distance.
const CHAIN_HALF_WIDTH = NOTE_HALF_WIDTH * 0.62;
const CO_VISIBLE_SEC = 1.3;

function requiredGapAt(heightGap: number, halfWidths: number): number {
  const closeness = 1 - (heightGap / NOTE_HEIGHT) ** 2;

  return halfWidths * Math.sqrt(Math.max(0, closeness));
}

interface DrawnNote {
  /** Index of the chart note this came from; a hold draws two of these. */
  owner: number;
  startSec: number;
  endSec: number;
  /** Where it sits on the playfield: 0 is the top edge, 1 the bottom. */
  yFrom: number;
  yTo: number;
  x: number;
  halfWidth: number;
}

function drawnNotes(chart: Chart): DrawnNote[] {
  return chart.note_list.flatMap((note, owner) => {
    if (note.nodes) {
      return note.nodes.map((node) => ({
        ...drawnBody(chart, node.tick, node.x),
        halfWidth: CHAIN_HALF_WIDTH,
        owner,
      }));
    }

    return holdOrBody(chart, note, owner);
  });
}

function holdOrBody(chart: Chart, note: ChartNote, owner: number): DrawnNote[] {
  const head = { ...drawnBody(chart, note.tick!, note.x!), owner };

  if (!note.duration) {
    return [head];
  }

  return [head, { ...drawnTail(chart, note), owner }];
}

function drawnBody(chart: Chart, tick: number, x: number): DrawnNote {
  const timeSec = tickToSeconds(tick, chart.bpm, chart.time_base);
  const y = getScanLineY(timeSec, chart.page_list, chart.bpm, chart.time_base);

  return {
    owner: -1,
    startSec: timeSec,
    endSec: timeSec,
    yFrom: y,
    yTo: y,
    x,
    halfWidth: NOTE_HALF_WIDTH,
  };
}

/** The slab between a hold's head and its tail end, folds included. */
function drawnTail(chart: Chart, note: ChartNote): DrawnNote {
  const startSec = tickToSeconds(note.tick!, chart.bpm, chart.time_base);
  const endSec = tickToSeconds(note.tick! + note.duration!, chart.bpm, chart.time_base);
  const samples = sampleScanY(chart, startSec, endSec);

  return {
    owner: -1,
    startSec,
    endSec,
    yFrom: Math.min(...samples),
    yTo: Math.max(...samples),
    x: note.x!,
    halfWidth: HOLD_TAIL_HALF_WIDTH,
  };
}

function sampleScanY(chart: Chart, startSec: number, endSec: number): number[] {
  const steps = 24;
  const samples: number[] = [];

  for (let step = 0; step <= steps; step++) {
    const timeSec = startSec + ((endSec - startSec) * step) / steps;
    samples.push(getScanLineY(timeSec, chart.page_list, chart.bpm, chart.time_base));
  }

  return samples;
}

function heightGapBetween(first: DrawnNote, second: DrawnNote): number {
  return Math.max(0, first.yFrom - second.yTo, second.yFrom - first.yTo);
}

function sharesTheScreen(first: DrawnNote, second: DrawnNote): boolean {
  const timeGap = Math.max(0, first.startSec - second.endSec, second.startSec - first.endSec);

  return timeGap < CO_VISIBLE_SEC;
}

function expectNoOverlap(chart: Chart): void {
  const drawn = drawnNotes(chart).sort((first, second) => first.startSec - second.startSec);

  for (let index = 1; index < drawn.length; index++) {
    expectClearOfEarlier(drawn, index);
  }
}

function expectClearOfEarlier(drawn: DrawnNote[], index: number): void {
  const note = drawn[index];

  for (let earlier = index - 1; earlier >= 0; earlier--) {
    const other = drawn[earlier];

    if (other.owner === note.owner) continue;
    if (!sharesTheScreen(note, other)) continue;

    const heightGap = heightGapBetween(note, other);
    const needed = requiredGapAt(heightGap, note.halfWidth + other.halfWidth);

    expect(Math.abs(note.x - other.x)).toBeGreaterThanOrEqual(needed - 1e-6);
  }
}

function expectSubsequence(candidate: number[], within: number[]): void {
  let cursor = 0;

  for (const value of candidate) {
    cursor = within.indexOf(value, cursor);

    expect(cursor).toBeGreaterThanOrEqual(0);
    cursor++;
  }
}

/**
 * While a hold is down, and for the moment it takes to let go, the holding
 * hand plays nothing: what comes meanwhile is one tap at a time on the other
 * half of the screen. A held pair ties up both hands, so nothing comes at all.
 */
function expectHoldsRelease(chart: Chart, minIntervalSec: number): void {
  const groups = tickGroups(chart);

  for (const group of groups) {
    const holds = group.notes.filter(isHold);

    if (holds.length > 1) {
      expect(groupsDuring(chart, groups, holds[0], minIntervalSec).length).toBe(0);
      continue;
    }

    holds.forEach((hold) => expectFreeHandOnly(chart, groups, group, hold, minIntervalSec));
  }
}

function expectFreeHandOnly(
  chart: Chart,
  groups: TickGroup[],
  group: TickGroup,
  hold: ChartNote,
  minIntervalSec: number,
): void {
  const alongside = group.notes.filter((note) => note !== hold);
  const later = groupsDuring(chart, groups, hold, minIntervalSec).map((during) => during.notes);

  for (const notes of [alongside, ...later].filter((played) => played.length > 0)) {
    expect(notes.length).toBe(1);
    expect(isPlainTap(notes[0])).toBe(true);
    expect(isOnRight(notes[0].x!)).not.toBe(isOnRight(hold.x!));
  }
}

/** Groups starting after the hold and before its hand is free again. */
function groupsDuring(chart: Chart, groups: TickGroup[], hold: ChartNote, minIntervalSec: number): TickGroup[] {
  const releaseTick = hold.tick! + hold.duration!;
  const freeSec = tickToSeconds(releaseTick, chart.bpm, chart.time_base) + minIntervalSec * 0.95;

  return groups.filter((group) => {
    return group.tick > hold.tick! && tickToSeconds(group.tick, chart.bpm, chart.time_base) < freeSec;
  });
}

interface TickGroup {
  tick: number;
  notes: ChartNote[];
}

/** Notes that start together, in play order. */
function tickGroups(chart: Chart): TickGroup[] {
  const byTick = new Map<number, ChartNote[]>();

  for (const note of chart.note_list) {
    const tick = startTickOf(note);
    const group = byTick.get(tick);

    if (group) {
      group.push(note);
      continue;
    }

    byTick.set(tick, [note]);
  }

  return [...byTick.entries()]
    .map(([tick, notes]) => ({ tick, notes }))
    .sort((first, second) => first.tick - second.tick);
}

/** Two notes struck as one chord. A hold with a tap beside it is one note per hand, not a chord. */
function isChordPair(group: TickGroup): boolean {
  if (group.notes.length !== 2 || group.notes.some((note) => note.nodes)) {
    return false;
  }

  return isHold(group.notes[0]) === isHold(group.notes[1]);
}

function isHold(note: ChartNote): boolean {
  return note.duration !== undefined && note.duration > 0;
}

/** Holds long enough for a build-up that start within a beat of the given beat. */
function buildUpHoldsFrom(chart: Chart, trackAnalysis: AudioAnalysis, beat: number): ChartNote[] {
  const entryTick = offsetTicksOf(trackAnalysis.grid!) + beat * chart.time_base;

  return chart.note_list.filter((note) => {
    if (!isHold(note) || note.duration! < BUILD_UP_MIN_BEATS * chart.time_base) return false;

    return Math.abs(note.tick! - entryTick) <= chart.time_base;
  });
}

function isPlainTap(note: ChartNote): boolean {
  return note.type === NoteType.Tap && !isHold(note);
}

function isOnRight(x: number): boolean {
  return x > 0.5;
}

/** Every hit's tick: each tap and hold head, and every node of a drag. */
function hitTicksOf(chart: Chart): number[] {
  return chart.note_list.flatMap((note) => {
    if (note.nodes) return note.nodes.map((node) => node.tick);

    return [note.tick!];
  });
}

/** Taps and holds struck inside a sweep or glide, longer than a short drag, that fall off its half-bar lines. */
function tapsOffHalfBarsDuringSweeps(chart: Chart, source: AudioAnalysis): number[] {
  const sweeps = chart.note_list.filter((note) => note.nodes && note.nodes.length > SHORT_DRAG_MAX_NODES);
  const downbeatTick = offsetTicksOf(source.grid!) + source.grid!.downbeatPhase * chart.time_base;
  const halfBarTicks = HALF_BAR_BEATS * chart.time_base;

  return chart.note_list.flatMap((note) => {
    if (note.nodes || !sweeps.some((sweep) => isWithin(note.tick!, sweep))) return [];
    if ((note.tick! - downbeatTick) % halfBarTicks === 0) return [];

    return [note.tick!];
  });
}

function isWithin(tick: number, drag: ChartNote): boolean {
  return tick > drag.nodes![0].tick && tick < lastNodeTick(drag);
}

type Side = "left" | "right";

/** One finger's touch: where it is along the way, and the hands that could play it. */
interface Touch {
  points: { sec: number; x: number }[];
  isDrag: boolean;
  sides: Side[];
}

/** The index of each hand's latest touch, or -1 before it has played. */
type Fingers = Record<Side, number>;

/**
 * When the first note comes that no choice of hand for the drags before it
 * lets a finger play, or null when two fingers can play the whole chart.
 */
function firstUnplayableSec(chart: Chart): number | null {
  const touches = touchesOf(chart);
  let states: Fingers[] = [{ left: -1, right: -1 }];

  for (let index = 0; index < touches.length; index++) {
    states = distinctFingers(states.flatMap((fingers) => fingersAfter(fingers, index, touches)));

    if (states.length === 0) return touches[index].points[0].sec;
  }

  return null;
}

/**
 * Taps, holds and chord members go to the hand of their half and drags to
 * either. The middle of a three-note chord needs a third finger, so it is no
 * hand's.
 */
function touchesOf(chart: Chart): Touch[] {
  const touches = chart.note_list.flatMap((note) => touchOf(note, chart));

  return touches.sort((first, second) => first.points[0].sec - second.points[0].sec);
}

function touchOf(note: ChartNote, chart: Chart): Touch[] {
  const secondsOf = (tick: number) => tickToSeconds(tick, chart.bpm, chart.time_base);

  if (note.nodes) {
    const points = note.nodes.map((node) => ({ sec: secondsOf(node.tick), x: node.x }));

    return [{ points, isDrag: true, sides: ["left", "right"] }];
  }

  if (note.x === 0.5) return [];

  const points = [{ sec: secondsOf(note.tick!), x: note.x! }];

  if (isHold(note)) points.push({ sec: secondsOf(note.tick! + note.duration!), x: note.x! });

  return [{ points, isDrag: false, sides: [sideOf(note.x!)] }];
}

function sideOf(x: number): Side {
  if (isOnRight(x)) return "right";

  return "left";
}

function otherSide(side: Side): Side {
  if (side === "left") return "right";

  return "left";
}

function fingersAfter(fingers: Fingers, index: number, touches: Touch[]): Fingers[] {
  return touches[index].sides
    .filter((side) => canPlay(fingers, side, index, touches))
    .map((side) => ({ ...fingers, [side]: index }));
}

function canPlay(fingers: Fingers, side: Side, index: number, touches: Touch[]): boolean {
  const touch = touches[index];
  const own = fingers[side];
  const other = fingers[otherSide(side)];

  if (own >= 0 && !getsTo(touches[own], touch)) return false;

  if (other < 0) return true;

  return keepsOff(touch, side, touches[other]);
}

/** From where the finger let go of one touch to the start of the next, in time. */
function getsTo(last: Touch, next: Touch): boolean {
  const from = last.points[last.points.length - 1];
  const to = next.points[0];
  const restSec = to.sec - from.sec;

  return restSec >= -FINGER_TOLERANCE && Math.abs(to.x - from.x) <= FINGER_REACH + FINGER_SPEED * restSec + FINGER_TOLERANCE;
}

/** On its own side of the other finger wherever that one is held down meanwhile, unless both are dragging. */
function keepsOff(touch: Touch, side: Side, held: Touch): boolean {
  const heldFrom = held.points[0].sec;
  const heldTo = held.points[held.points.length - 1].sec;

  if (held.points.length < 2 || (touch.isDrag && held.isDrag)) return true;

  return touch.points.every((point) => {
    if (point.sec < heldFrom || point.sec > heldTo) return true;

    return apartTowards(side, point.x, positionAt(held, point.sec)) >= FINGER_GAP - FINGER_TOLERANCE;
  });
}

/** How far the other finger sits past this one, towards the centre from this finger's side. */
function apartTowards(side: Side, x: number, otherX: number): number {
  if (side === "left") return otherX - x;

  return x - otherX;
}

/** Where a held finger is at a time from its first point to its last. */
function positionAt(touch: Touch, sec: number): number {
  const next = touch.points.findIndex((point) => point.sec >= sec);

  if (next === 0) return touch.points[0].x;

  if (next < 0) return touch.points[touch.points.length - 1].x;

  const before = touch.points[next - 1];
  const after = touch.points[next];

  return before.x + ((after.x - before.x) * (sec - before.sec)) / (after.sec - before.sec);
}

function distinctFingers(states: Fingers[]): Fingers[] {
  const byKey = new Map(states.map((fingers) => [`${fingers.left},${fingers.right}`, fingers]));

  return [...byKey.values()];
}

/** Plain taps struck alone, the notes a hand plays by itself. */
function singleTaps(chart: Chart): ChartNote[] {
  return tickGroups(chart)
    .filter((group) => group.notes.length === 1 && isPlainTap(group.notes[0]))
    .map((group) => group.notes[0]);
}

/** Notes struck while a hold is held, its own excluded. */
function notesDuring(chart: Chart, hold: ChartNote): ChartNote[] {
  const endTick = hold.tick! + hold.duration!;

  return chart.note_list.filter((note) => {
    const tick = startTickOf(note);

    return note !== hold && tick > hold.tick! && tick < endTick;
  });
}

/** How far the free hand moves from each tap to the next while a build-up is held. */
function freeHandSteps(chart: Chart, hold: ChartNote): number[] {
  const taps = notesDuring(chart, hold).filter((note) => note.x !== undefined);
  const gapTicks = BUILD_UP_GAP_BEATS * chart.time_base;

  return taps.slice(1).flatMap((note, index) => {
    if (note.tick! - taps[index].tick! > gapTicks) return [];

    return [note.x! - taps[index].x!];
  });
}

/** Lengths in beats of the pages wholly inside a section. */
function pageBeatsWithin(chart: Chart, source: AudioAnalysis, section: Section): number[] {
  const offsetTicks = offsetTicksOf(source.grid!);
  const startTick = offsetTicks + section.startBeat * chart.time_base;
  const endTick = offsetTicks + section.endBeat * chart.time_base;

  return chart.page_list
    .filter((page) => page.start_tick >= startTick && page.end_tick <= endTick)
    .map((page) => (page.end_tick - page.start_tick) / chart.time_base);
}

function meanLoudnessOf(source: AudioAnalysis, section: Section): number {
  const beats = source.loudness.slice(section.startBeat, section.endBeat);

  return beats.reduce((total, loudness) => total + loudness, 0) / beats.length;
}

/**
 * For every half bar with several single taps whose rhythm an earlier one
 * had, how it copies that one's shape, or null where it copies none.
 */
function halfBarCopies(chart: Chart, source: AudioAnalysis): (string | null)[] {
  const halfBars = singleTapsByHalfBar(chart, source).filter((halfBar) => halfBar.xs.length > 1);

  return halfBars.flatMap((halfBar, index) => {
    const earlier = halfBars.slice(0, index).filter((other) => other.rhythm === halfBar.rhythm);

    if (earlier.length === 0) return [];

    const copied = earlier.map((other) => transformBetween(other.xs, halfBar.xs)).find((transform) => transform !== null);

    if (copied === undefined) return [null];

    return [copied];
  });
}

interface HalfBarTaps {
  rhythm: string;
  xs: number[];
}

function singleTapsByHalfBar(chart: Chart, source: AudioAnalysis): HalfBarTaps[] {
  const offsetTicks = offsetTicksOf(source.grid!);
  const halfBarTicks = HALF_BAR_BEATS * chart.time_base;
  const firstTick = offsetTicks + source.grid!.downbeatPhase * chart.time_base;
  const byHalfBar = new Map<number, HalfBarTaps>();

  for (const note of singleTaps(chart)) {
    const index = Math.floor((note.tick! - firstTick) / halfBarTicks);

    if (!byHalfBar.has(index)) byHalfBar.set(index, { rhythm: "", xs: [] });

    const halfBar = byHalfBar.get(index)!;

    halfBar.rhythm += `${note.tick! - firstTick - index * halfBarTicks},`;
    halfBar.xs.push(note.x!);
  }

  return [...byHalfBar.entries()].sort((first, second) => first[0] - second[0]).map((entry) => entry[1]);
}

function transformBetween(earlier: number[], later: number[]): string | null {
  const mirrored = earlier.map((x) => 1 - x);

  if (sameXs(earlier, later)) return "same";

  if (sameXs(mirrored, later)) return "mirror";

  if (shiftedXs(earlier, later)) return "shift";

  if (shiftedXs(mirrored, later)) return "mirrorShift";

  return null;
}

function sameXs(first: number[], second: number[]): boolean {
  return first.every((x, index) => Math.abs(x - second[index]) < 1e-9);
}

/** Each hand's taps moved together by the motif shift, inwards or outwards. */
function shiftedXs(earlier: number[], later: number[]): boolean {
  const shifts = new Map<boolean, number>();

  return earlier.every((x, index) => {
    const shift = later[index] - x;
    const handShift = shifts.get(isOnRight(x));

    if (isOnRight(x) !== isOnRight(later[index]) || Math.abs(Math.abs(shift) - MOTIF_SHIFT) > 1e-9) return false;

    shifts.set(isOnRight(x), shift);

    return handShift === undefined || Math.abs(handShift - shift) < 1e-9;
  });
}

/** How far each hand moves between single taps no more than a beat apart. */
/** Drags of a cluster's few notes, each within a beat of the one before. */
function shortDragsOf(chart: Chart): ChartNote[] {
  return chart.note_list.filter((note) => {
    if (!note.nodes || note.nodes.length > SHORT_DRAG_MAX_NODES) return false;

    return note.nodes.slice(1).every((node, index) => node.tick - note.nodes![index].tick <= chart.time_base);
  });
}

/** Drags longer than a short drag in the section, with no node closer than a beat to the one before. */
function glidesWithin(chart: Chart, source: AudioAnalysis, section: Section): ChartNote[] {
  const heads = new Set(ticksInBeatRange(chart, source, section.startBeat, section.endBeat));

  return chart.note_list.filter((note) => {
    if (!note.nodes || note.nodes.length <= SHORT_DRAG_MAX_NODES || !heads.has(note.nodes[0].tick)) return false;

    return note.nodes.slice(1).every((node, index) => node.tick - note.nodes![index].tick >= chart.time_base);
  });
}

/** How much of the section its glides last through. */
function glideShareOf(chart: Chart, source: AudioAnalysis, section: Section): number {
  const glides = glidesWithin(chart, source, section);
  const glidingTicks = glides.reduce((total, glide) => total + lastNodeTick(glide) - glide.nodes![0].tick, 0);

  return glidingTicks / ((section.endBeat - section.startBeat) * chart.time_base);
}

function isOnBeat(chart: Chart, source: AudioAnalysis, tick: number): boolean {
  return (tick - offsetTicksOf(source.grid!)) % chart.time_base === 0;
}

function pageIndexOf(chart: Chart, tick: number): number {
  return chart.page_list.findIndex((page) => page.start_tick <= tick && tick < page.end_tick);
}

/** Every node on the line from the first to the last, evenly in time. */
function isStraight(drag: ChartNote): boolean {
  const nodes = drag.nodes!;
  const first = nodes[0];
  const last = nodes[nodes.length - 1];

  return nodes.every((node) => {
    const onLine = first.x + ((last.x - first.x) * (node.tick - first.tick)) / (last.tick - first.tick);

    return Math.abs(node.x - onLine) < 1e-9;
  });
}

function quickStepsPerHand(chart: Chart): number[] {
  const singles = singleTaps(chart);

  return [false, true].flatMap((onRight) => {
    const hand = singles.filter((note) => isOnRight(note.x!) === onRight);

    return hand.slice(1).flatMap((note, index) => {
      if (note.tick! - hand[index].tick! > chart.time_base) return [];

      return [Math.abs(note.x! - hand[index].x!)];
    });
  });
}

function expectChordWidth(chart: Chart, maxNotesPerTick: number): void {
  const counts = new Map<number, number>();

  for (const note of chart.note_list) {
    const tick = startTickOf(note);

    counts.set(tick, (counts.get(tick) || 0) + 1);
  }

  for (const count of counts.values()) {
    expect(count).toBeLessThanOrEqual(maxNotesPerTick);
  }
}
