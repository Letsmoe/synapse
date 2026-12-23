import { describe, expect, test } from "bun:test";
import { listedDifficulties, type ParsedDifficultyFile } from "../scraper/osu/beatmapSetArchive";
import { parseOsuBeatmap } from "../scraper/osu/osuBeatmap";
import type { IndexedBeatmap } from "../scraper/osu/dumpIndex";
import type { CandidateSet } from "../scraper/osu/setSelection";

function difficultyFile(version: string, beatmapId: number): ParsedDifficultyFile {
  const text = `osu file format v14\n\n[General]\nMode: 0\n\n[Metadata]\nVersion:${version}\nBeatmapID:${beatmapId}\n`;
  return { beatmap: parseOsuBeatmap(text), text };
}

function indexedBeatmap(beatmapId: number, version: string): IndexedBeatmap {
  return { beatmapId, setId: 1, version, starRating: 3, artist: "Artist", title: "Song", creator: "Mapper" };
}

const candidateSet: CandidateSet = {
  setId: 1,
  title: "Song",
  artist: "Artist",
  creator: "Mapper",
  beatmaps: [indexedBeatmap(10, "Hard"), indexedBeatmap(11, "Insane")],
  easyCount: 0,
};

describe("listedDifficulties", () => {
  test("skips difficulties the dump does not list, such as hitsound helpers", () => {
    const files = [difficultyFile("Hard", 10), difficultyFile("hitsound", 0), difficultyFile("Insane", 11)];

    const listed = listedDifficulties(candidateSet, files);

    expect(listed.map((entry) => entry.indexedBeatmap.beatmapId)).toEqual([10, 11]);
  });

  test("matches old files without a BeatmapID by difficulty name", () => {
    const listed = listedDifficulties(candidateSet, [difficultyFile("Insane", 0)]);

    expect(listed.map((entry) => entry.indexedBeatmap.beatmapId)).toEqual([11]);
  });
});
