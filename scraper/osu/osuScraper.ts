// Runs the scrape: a worker pool takes candidate sets in priority order, downloads and
// converts them, and reports every outcome through ScrapeEvents. A bad set is recorded and
// skipped; the run ends when the candidates, the target or the free disk space run out, or
// when a stop is requested (in-flight sets finish first).

import { mkdir, rm } from "node:fs/promises";
import { join } from "node:path";
import { USER_AGENT } from "./userAgent";
import { downloadArchive } from "./archiveMirrors";
import { runWorkerPool } from "../workerPool";
import { extractBeatmapSet, type ConvertedDifficulty } from "./beatmapSetArchive";
import { directoryBytes } from "./collectionStats";
import { BYTES_PER_GIGABYTE, freeBytesAt } from "./diskSpace";
import type { FailedSets } from "./failedSets";
import type { CandidateSet } from "./setSelection";

export interface OsuScrapeOptions {
  outDir: string;
  dumpDate: string;
  setCount: number;
  delayMs: number;
  concurrency: number;
  minFreeBytes: number;
}

export interface ScrapeEvents {
  setStarted(candidateSet: CandidateSet): void;
  setSaved(candidateSet: CandidateSet, difficulties: ConvertedDifficulty[], diskBytes: number): void;
  setFailed(candidateSet: CandidateSet, reason: string): void;
  warning(message: string): void;
}

export async function scrapeOsu(
  options: OsuScrapeOptions,
  candidates: CandidateSet[],
  failedSets: FailedSets,
  events: ScrapeEvents,
  stopSignal: AbortSignal,
): Promise<void> {
  await mkdir(options.outDir, { recursive: true });

  await runWorkerPool({
    items: guardedCandidates(candidates, options, events, stopSignal),
    concurrency: options.concurrency,
    target: options.setCount,
    process: (candidateSet) => scrapeBeatmapSet(candidateSet, options, failedSets, events, stopSignal),
  });
}

async function* guardedCandidates(
  candidates: CandidateSet[],
  options: OsuScrapeOptions,
  events: ScrapeEvents,
  stopSignal: AbortSignal,
): AsyncGenerator<CandidateSet> {
  for (const candidateSet of candidates) {
    if (stopSignal.aborted) return;
    if (await isDiskBelowGuard(options, events)) return;

    yield candidateSet;
  }
}

async function isDiskBelowGuard(options: OsuScrapeOptions, events: ScrapeEvents): Promise<boolean> {
  const freeBytes = await freeBytesAt(options.outDir);
  if (freeBytes >= options.minFreeBytes) return false;

  const freeGigabytes = (freeBytes / BYTES_PER_GIGABYTE).toFixed(1);
  const minimumGigabytes = (options.minFreeBytes / BYTES_PER_GIGABYTE).toFixed(0);
  events.warning(`stopping: ${freeGigabytes} GB free is below the ${minimumGigabytes} GB guard`);
  return true;
}

// Never throws: a failed set is logged, remembered and counted as unsuccessful.
async function scrapeBeatmapSet(
  candidateSet: CandidateSet,
  options: OsuScrapeOptions,
  failedSets: FailedSets,
  events: ScrapeEvents,
  stopSignal: AbortSignal,
): Promise<boolean> {
  const setDir = join(options.outDir, String(candidateSet.setId));
  const archivePath = join(setDir, "archive.osz");
  events.setStarted(candidateSet);

  try {
    await mkdir(setDir, { recursive: true });
    const archive = await downloadArchive(candidateSet.setId, USER_AGENT, (message) => events.warning(message));
    await Bun.write(archivePath, archive);
    const difficulties = await extractBeatmapSet(candidateSet, archivePath, setDir, options.dumpDate);
    await rm(archivePath, { force: true });
    events.setSaved(candidateSet, difficulties, await directoryBytes(setDir));
    await failedSets.clear(candidateSet.setId);
    return true;
  } catch (error) {
    await rm(setDir, { recursive: true, force: true });
    await reportFailure(candidateSet, (error as Error).message, failedSets, events);
    return false;
  } finally {
    if (!stopSignal.aborted) await Bun.sleep(options.delayMs);
  }
}

async function reportFailure(
  candidateSet: CandidateSet,
  reason: string,
  failedSets: FailedSets,
  events: ScrapeEvents,
): Promise<void> {
  events.setFailed(candidateSet, reason);

  try {
    await failedSets.recordFailure(candidateSet.setId, reason);
  } catch (error) {
    events.warning(`could not record the failure of set ${candidateSet.setId}: ${(error as Error).message}`);
  }
}
