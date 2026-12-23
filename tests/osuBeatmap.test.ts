import { test, expect, describe } from "bun:test";
import { OsuHitObjectKind, OsuMode, parseOsuBeatmap } from "../scraper/osu/osuBeatmap";

// 120 BPM (500 ms per beat), first beat at 1000 ms, slider velocity doubled from 3000 ms.
const SAMPLE_OSU = `osu file format v14

[General]
AudioFilename: audio.mp3
Mode: 0

[Metadata]
Title:Sample
Artist:Tester
Creator:Mapper
Version:Hard
BeatmapID:42
BeatmapSetID:7

[Difficulty]
OverallDifficulty:7
SliderMultiplier:1

[TimingPoints]
1000,500,4,2,0,60,1,0
3000,-50,4,2,0,60,0,0

[HitObjects]
256,192,1000,1,0,0:0:0:0:
0,192,1500,2,0,L|100:192,1,100
512,192,3000,2,0,L|412:192,2,100
256,192,4000,12,0,5000,0:0:0:0:
`;

describe("parseOsuBeatmap", () => {
  const beatmap = parseOsuBeatmap(SAMPLE_OSU);

  test("reads metadata", () => {
    expect(beatmap.mode).toBe(OsuMode.Standard);
    expect(beatmap.audioFilename).toBe("audio.mp3");
    expect(beatmap.version).toBe("Hard");
    expect(beatmap.beatmapId).toBe(42);
  });

  test("resolves slider end times from length and slider velocity", () => {
    const kinds = beatmap.hitObjects.map((hitObject) => hitObject.kind);
    expect(kinds).toEqual([
      OsuHitObjectKind.Circle,
      OsuHitObjectKind.Slider,
      OsuHitObjectKind.Slider,
      OsuHitObjectKind.Spinner,
    ]);

    // 100 px at 100 px per beat = one beat.
    expect(beatmap.hitObjects[1].endTimeMs).toBe(2000);
    // Doubled velocity halves each slide to 250 ms; two slides.
    expect(beatmap.hitObjects[2].endTimeMs).toBe(3500);
    expect(beatmap.hitObjects[3].endTimeMs).toBe(5000);
  });
});
