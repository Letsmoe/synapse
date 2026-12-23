import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import { mkdtemp, readdir, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { FailedSets } from "../scraper/osu/failedSets";
import { scrapeOsu, type OsuScrapeOptions, type ScrapeEvents } from "../scraper/osu/osuScraper";
import type { CandidateSet } from "../scraper/osu/setSelection";

const realFetch = globalThis.fetch;
let workDirectory = "";

const OSU_FILE = `osu file format v14

[General]
AudioFilename: song.mp3
Mode: 0

[Metadata]
Title:Sample
Artist:Tester
Creator:Mapper
Version:Easy
BeatmapID:501
BeatmapSetID:5

[Difficulty]
OverallDifficulty:5
CircleSize:4
ApproachRate:5
SliderMultiplier:1.4

[TimingPoints]
1000,400,4,2,0,60,1,0

[HitObjects]
${Array.from({ length: 30 }, (_, index) => `${100 + (index % 5) * 80},192,${1000 + index * 400},1,0,0:0:0:0:`).join("\n")}
`;

async function buildArchive(): Promise<Uint8Array> {
  const contentDirectory = join(workDirectory, "content");
  await Bun.write(join(contentDirectory, "song.mp3"), "not really audio");
  await Bun.write(join(contentDirectory, "Easy.osu"), OSU_FILE);
  const archivePath = join(workDirectory, "set.osz");
  const zip = Bun.spawn(["zip", "-q", "-j", archivePath, join(contentDirectory, "song.mp3"), join(contentDirectory, "Easy.osu")]);
  await zip.exited;
  return new Uint8Array(await Bun.file(archivePath).arrayBuffer());
}

function candidate(setId: number): CandidateSet {
  const beatmap = { beatmapId: 501, setId, version: "Easy", starRating: 1.5, artist: "Tester", title: "Sample", creator: "Mapper" };
  return { setId, artist: "Tester", title: "Sample", creator: "Mapper", beatmaps: [beatmap], easyCount: 1 };
}

class RecordingEvents implements ScrapeEvents {
  saved: number[] = [];
  failed: number[] = [];
  warnings: string[] = [];
  setStarted(): void {}
  setSaved(candidateSet: CandidateSet): void {
    this.saved.push(candidateSet.setId);
  }
  setFailed(candidateSet: CandidateSet): void {
    this.failed.push(candidateSet.setId);
  }
  warning(message: string): void {
    this.warnings.push(message);
  }
}

function options(overrides: Partial<OsuScrapeOptions>): OsuScrapeOptions {
  return {
    outDir: join(workDirectory, "out"),
    dumpDate: "2026_12_01",
    setCount: 100,
    delayMs: 0,
    concurrency: 2,
    minFreeBytes: 0,
    ...overrides,
  };
}

beforeEach(async () => {
  workDirectory = await mkdtemp(join(tmpdir(), "scraper-test-"));
});

afterEach(async () => {
  globalThis.fetch = realFetch;
  await rm(workDirectory, { recursive: true, force: true });
});

describe("scrapeOsu", () => {
  test("writes the dataset layout, rates difficulties locally and survives a set no mirror has", async () => {
    const archive = await buildArchive();
    globalThis.fetch = (async (input: string | URL | Request) => {
      if (String(input).includes("/2")) return new Response("", { status: 404 });
      return new Response(archive);
    }) as typeof fetch;
    const events = new RecordingEvents();
    const failedSets = await FailedSets.load(workDirectory);

    await scrapeOsu(options({}), [candidate(1), candidate(2), candidate(3)], failedSets, events, new AbortController().signal);

    expect(events.saved.sort()).toEqual([1, 3]);
    expect(events.failed).toEqual([2]);
    const manifest = await Bun.file(join(workDirectory, "out", "1", "set.json")).json();
    expect(manifest).toMatchObject({ setId: 1, audioFile: "audio.mp3", favouriteCount: null, starRatingSource: "rosu-pp-js" });
    expect(manifest.difficulties[0]).toMatchObject({ beatmapId: 501, version: "Easy", noteCount: 30 });
    expect(manifest.difficulties[0].starRating).toBeGreaterThan(0);
    expect((await readdir(join(workDirectory, "out", "1"))).sort()).toEqual(["501.osu", "audio.mp3", "set.json"]);
    expect((await readdir(join(workDirectory, "out"))).includes("2")).toBe(false);
  });

  test("records failures so a later run can give the set up", async () => {
    globalThis.fetch = (async () => new Response("", { status: 404 })) as typeof fetch;
    const failedSets = await FailedSets.load(workDirectory);

    await scrapeOsu(options({ setCount: 1 }), [candidate(2)], failedSets, new RecordingEvents(), new AbortController().signal);

    const stored = await Bun.file(join(workDirectory, "failed-sets.json")).json();
    expect(stored["2"].attempts).toBe(1);
  });

  test("stops cleanly before starting a set when free disk space is below the guard", async () => {
    const events = new RecordingEvents();
    globalThis.fetch = (async () => {
      throw new Error("must not download");
    }) as typeof fetch;

    await scrapeOsu(
      options({ minFreeBytes: Number.MAX_SAFE_INTEGER }),
      [candidate(1)],
      await FailedSets.load(workDirectory),
      events,
      new AbortController().signal,
    );

    expect(events.saved).toEqual([]);
    expect(events.warnings.some((message) => message.includes("below the"))).toBe(true);
  });

  test("starts no new set once a stop is requested", async () => {
    const events = new RecordingEvents();
    const stopController = new AbortController();
    stopController.abort();

    await scrapeOsu(options({}), [candidate(1)], await FailedSets.load(workDirectory), events, stopController.signal);

    expect(events.saved).toEqual([]);
    expect(events.failed).toEqual([]);
  });
});
