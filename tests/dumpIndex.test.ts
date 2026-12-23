import { describe, expect, test } from "bun:test";
import { indexOsuFile } from "../scraper/osu/dumpIndex";
import { parseOsuBeatmapHeader } from "../scraper/osu/osuBeatmap";

function osuFile(options: { mode: number; setId: number }): Uint8Array {
  const circles = Array.from({ length: 40 }, (_, index) => `${100 + (index % 5) * 80},192,${1000 + index * 400},1,0,0:0:0:0:`);
  const text = `osu file format v14

[General]
AudioFilename: audio.mp3
Mode: ${options.mode}

[Metadata]
Title:Sample
Artist:Tester
Creator:Mapper
Version:Easy
BeatmapID:42
BeatmapSetID:${options.setId}

[Difficulty]
HPDrainRate:5
CircleSize:4
OverallDifficulty:5
ApproachRate:5
SliderMultiplier:1.4
SliderTickRate:1

[Events]
0,0,"bg.jpg",0,0

[TimingPoints]
1000,400,4,2,0,60,1,0

[HitObjects]
${circles.join("\n")}
`;
  return new TextEncoder().encode(text);
}

describe("indexOsuFile", () => {
  test("indexes an osu!standard file with a locally computed star rating", () => {
    const outcome = indexOsuFile(42, osuFile({ mode: 0, setId: 7 }));

    expect(outcome.kind).toBe("indexed");
    if (outcome.kind !== "indexed") return;
    expect(outcome.beatmap).toMatchObject({ beatmapId: 42, setId: 7, version: "Easy", artist: "Tester", creator: "Mapper" });
    expect(outcome.beatmap.starRating).toBeGreaterThan(0);
    expect(outcome.beatmap.starRating).toBeLessThan(3);
  });

  test("skips other game modes without rating them", () => {
    expect(indexOsuFile(42, osuFile({ mode: 3, setId: 7 })).kind).toBe("other mode");
  });

  test("reports a file without a set id as unusable", () => {
    expect(indexOsuFile(42, osuFile({ mode: 0, setId: -1 })).kind).toBe("unusable");
  });

  test("reports a file that is not a beatmap as unusable", () => {
    const outcome = indexOsuFile(42, new TextEncoder().encode("[General]\nMode: 0\n[Metadata]\nBeatmapSetID:7\n"));

    expect(outcome.kind).toBe("unusable");
  });
});

describe("parseOsuBeatmapHeader", () => {
  test("reads the metadata without needing the hit objects", () => {
    const header = parseOsuBeatmapHeader(new TextDecoder().decode(osuFile({ mode: 0, setId: 7 })));

    expect(header).toMatchObject({ beatmapSetId: 7, beatmapId: 42, version: "Easy", mode: 0 });
  });
});
