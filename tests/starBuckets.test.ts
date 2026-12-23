import { describe, expect, test } from "bun:test";
import { summarizeCatalog } from "../scraper/osu/catalogSummary";
import { addSetToStats, emptyCollectionStats } from "../scraper/osu/collectionStats";
import { addToHistogram, emptyHistogram, formatHistogram, starBucketOf } from "../scraper/osu/starBuckets";
import { summaryLine } from "../scraper/scrapeProgress";

describe("starBucketOf", () => {
  test("uses whole stars and a last open bucket", () => {
    expect([0, 0.99, 1, 2.49, 7.99, 8, 12].map(starBucketOf)).toEqual([0, 0, 1, 2, 7, 8, 8]);
  });
});

test("formatHistogram labels every bucket", () => {
  const histogram = emptyHistogram();
  addToHistogram(histogram, 1.5);
  addToHistogram(histogram, 9);

  expect(formatHistogram(histogram)).toBe("0-1:0 1-2:1 2-3:0 3-4:0 4-5:0 5-6:0 6-7:0 7-8:0 8+:1");
});

test("summarizeCatalog counts a set once per bucket it has a chart in", () => {
  const beatmap = (setId: number, starRating: number) => ({ beatmapId: 1, setId, version: "v", starRating, artist: "", title: "", creator: "" });
  const summary = summarizeCatalog([beatmap(1, 1.1), beatmap(1, 1.9), beatmap(1, 5), beatmap(2, 1.2)]);

  expect(summary).toMatchObject({ setCount: 2, chartCount: 4 });
  expect(summary.chartsPerBucket.slice(0, 6)).toEqual([0, 3, 0, 0, 0, 1]);
  expect(summary.setsPerBucket.slice(0, 6)).toEqual([0, 2, 0, 0, 0, 1]);
});

test("the summary line reports the whole collection, rate and free space", () => {
  const collection = emptyCollectionStats();
  addSetToStats(collection, [1.5, 3], 2 * 1024 ** 3);
  const line = summaryLine({ savedSets: 30, failedSets: 2, activeSets: 0, charts: 90 }, collection, 3600, 50 * 1024 ** 3);

  expect(line).toContain("[1h00m]");
  expect(line).toContain("+30 sets (30/h), 2 failed");
  expect(line).toContain("collection 1 sets, 2 charts, 2.0 GB");
  expect(line).toContain("1-2:1");
  expect(line).toContain("50.0 GB free");
});
