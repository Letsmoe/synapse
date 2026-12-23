import { describe, expect, test } from "bun:test";
import type { IndexedBeatmap } from "../scraper/osu/dumpIndex";
import { selectCandidateSets, type SelectionOptions } from "../scraper/osu/setSelection";

let nextBeatmapId = 1;

function beatmap(setId: number, starRating: number): IndexedBeatmap {
  return { beatmapId: nextBeatmapId++, setId, version: "v", starRating, artist: "A", title: "T", creator: "C" };
}

const options: SelectionOptions = { easyBelowStars: 2.5, easyOnly: false, excludedSetIds: new Set() };

describe("selectCandidateSets", () => {
  const beatmaps = [
    beatmap(1, 5), beatmap(1, 6), beatmap(1, 7),
    beatmap(2, 1.5), beatmap(2, 4),
    beatmap(3, 1), beatmap(3, 2), beatmap(3, 6),
    beatmap(4, 2),
    beatmap(5, 4), beatmap(5, 5),
  ];

  test("puts sets with the most easy charts first, then sets with the most charts", () => {
    const order = selectCandidateSets(beatmaps, options).map((candidate) => candidate.setId);

    expect(order).toEqual([3, 2, 4, 1, 5]);
  });

  test("keeps every difficulty of a chosen set", () => {
    const candidate = selectCandidateSets(beatmaps, options).find((entry) => entry.setId === 3);

    expect(candidate?.beatmaps.map((entry) => entry.starRating)).toEqual([1, 2, 6]);
    expect(candidate?.easyCount).toBe(2);
  });

  test("drops sets without an easy chart when asked for easy sets only", () => {
    const order = selectCandidateSets(beatmaps, { ...options, easyOnly: true }).map((candidate) => candidate.setId);

    expect(order).toEqual([3, 2, 4]);
  });

  test("skips sets that are already collected or given up", () => {
    const order = selectCandidateSets(beatmaps, { ...options, excludedSetIds: new Set([3, 1]) }).map((candidate) => candidate.setId);

    expect(order).toEqual([2, 4, 5]);
  });

  test("an easy chart must be strictly below the threshold", () => {
    const [candidate] = selectCandidateSets([beatmap(9, 2.5)], options);

    expect(candidate.easyCount).toBe(0);
  });
});
