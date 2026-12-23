import { describe, expect, test } from "bun:test";
import { analyseChart } from "../viewer/src/lib/analysis/analyse";
import type { ChartNoteFile, Settings } from "../viewer/src/lib/api";
import { prepareChart, scanLineY } from "../viewer/src/lib/chart";

const TIME_BASE = 480;
const BAR_TICKS = TIME_BASE * 4;
const SECONDS_PER_BEAT = 0.5;
const SETTINGS: Settings = { frames_per_second: 100, mel_bands: 80, confident_from: 0.75, filler_from: 0.5, difficulties: ["hard"] };

interface Placement {
  beat: number;
  x: number;
  confidence?: number;
}

function tap({ beat, x }: Placement): ChartNoteFile {
  return { type: 0, tick: Math.round(beat * TIME_BASE), duration: 0, x };
}

/** A chart at 120 bpm whose bars start on the beat 0, with the model sure of every note unless told otherwise. */
function analyse(placements: Placement[], barCount: number, bpm = 120) {
  const pageList = Array.from({ length: barCount }, (_, index) => ({
    start_tick: index * BAR_TICKS,
    end_tick: (index + 1) * BAR_TICKS,
    scan_line_direction: [-1, 1][index % 2],
  }));
  const length = barCount * 4 * (60 / bpm);
  const confidence = new Array(length * 100 + 1).fill(0);
  for (const { beat, confidence: value = 0.9 } of placements) {
    confidence[Math.round(beat * (60 / bpm) * 100)] = value;
  }
  const chart = { bpm, time_base: TIME_BASE, length, note_list: placements.map(tap), page_list: pageList };
  return analyseChart({ chart, model_notes: [], confidence }, SETTINGS);
}

function run(startBeat: number, beatStep: number, positions: number[]): Placement[] {
  return positions.map((x, index) => ({ beat: startBeat + index * beatStep, x }));
}

function kindsOf(placements: Placement[]) {
  return analyse(placements, 4).shapes.map((shape) => shape.kind);
}

describe("chart timing", () => {
  test("the scan line turns around on every page", () => {
    const { pages } = analyse([], 2).chart;

    expect(scanLineY(0.5, pages[0])).toBeCloseTo(0.25);
    expect(scanLineY(2.5, pages[1])).toBeCloseTo(0.75);
  });

  test("a doubled tempo still counts the song's own beats", () => {
    expect(analyse([], 2, 240).chart.beatSeconds).toBeCloseTo(SECONDS_PER_BEAT);
  });

  test("a chain takes its place from its nodes", () => {
    const chain = { type: 3, tick: 0, duration: 0, x: 0, nodes: [{ tick: 480, x: 0.4 }, { tick: 960, x: 0.8 }] };
    const pages = [{ start_tick: 0, end_tick: BAR_TICKS, scan_line_direction: -1 }];
    const [note] = prepareChart({ bpm: 120, time_base: TIME_BASE, length: 2, note_list: [chain], page_list: pages }).notes;

    expect(note).toMatchObject({ kind: "chain", x: 0.4, startSeconds: 0.5, endSeconds: 1 });
  });
});

describe("note inspection", () => {
  test("tells notes off the sixteenths from notes on them", () => {
    const { notes } = analyse([{ beat: 1, x: 0.5 }, { beat: 2.25, x: 0.5 }, { beat: 3.12, x: 0.5 }], 1);

    expect(notes.map((inspected) => inspected.onBeat)).toEqual([true, true, false]);
  });

  test("marks notes the model was unsure of as filler", () => {
    const { notes } = analyse([{ beat: 1, x: 0.5 }, { beat: 2, x: 0.5, confidence: 0.6 }], 1);

    expect(notes.map((inspected) => inspected.filler)).toEqual([false, true]);
  });

  test("bars keep the moments that got no note", () => {
    const { bars } = analyse([{ beat: 4, x: 0.5 }], 2);

    expect(bars[1].notes.length).toBe(1);
    expect(bars[1].peaks.length).toBe(1);
  });
});

describe("sections", () => {
  const steadyBeats = [0, 1, 2, 3];

  test("a rhythm that repeats has no problems", () => {
    const placements = Array.from({ length: 8 }, (_, bar) => steadyBeats.map((beat) => ({ beat: bar * 4 + beat, x: 0.5 }))).flat();

    expect(analyse(placements, 8).sections[0]).toMatchObject({ repeat: 1, problems: [] });
  });

  test("a rhythm that never returns is patchy", () => {
    const placements = [0, 5, 10, 15, 16.5, 21.5, 26.5, 31.5].map((beat) => ({ beat, x: 0.5 }));

    expect(analyse(placements, 8).sections[0].problems).toEqual(["patchy"]);
  });

  test("guessed notes off the beat are reported as both", () => {
    const placements = Array.from({ length: 8 }, (_, bar) => ({ beat: bar * 4 + 1.12, x: 0.5, confidence: 0.6 }));

    expect(analyse(placements, 8).sections[0].problems).toEqual(["off beat", "guessed"]);
  });
});

describe("shapes", () => {
  test("even quarter notes are stairs, even eighths a sweep", () => {
    expect(kindsOf(run(0, 1, [0.2, 0.35, 0.5, 0.65]))).toEqual(["stairs"]);
    expect(kindsOf(run(0, 0.5, [0.1, 0.35, 0.6, 0.85, 0.6]))).toEqual(["sweep"]);
  });

  test("alternating sides are a zigzag, or a spiral when the swing widens", () => {
    expect(kindsOf(run(0, 0.5, [0.3, 0.7, 0.3, 0.7, 0.3]))).toEqual(["zigzag"]);
    expect(kindsOf(run(0, 0.5, [0.45, 0.58, 0.36, 0.7, 0.2]))).toEqual(["spiral"]);
  });

  test("a run that fits no shape is uneven", () => {
    expect(kindsOf(run(0, 1, [0.2, 0.3, 0.7, 0.75]))).toEqual(["uneven"]);
  });

  test("the second page of a pair mirrors the first", () => {
    const call = run(0, 1, [0.2, 0.35, 0.5, 0.65]);
    const answer = run(4, 1, [0.8, 0.65, 0.5, 0.35]);

    expect(kindsOf([...call, ...answer])).toEqual(["stairs", "mirror", "stairs"]);
    expect(kindsOf([...run(0, 8, [0.5]), ...run(4, 1, [0.2, 0.35, 0.5, 0.65])])).toEqual(["stairs"]);
  });
});
