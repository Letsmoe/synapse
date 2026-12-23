#!/usr/bin/env bun
// Synapse training-data scraper. Run `bun scraper/cli.ts --help` for commands and options.

import { Command, InvalidArgumentError } from "commander";
import { styleText } from "node:util";
import { resolve } from "node:path";
import type { IndexedBeatmap } from "./osu/dumpIndex";
import { loadBeatmapCatalog, type CatalogEvents } from "./osu/dumpCatalog";
import { USER_AGENT } from "./osu/userAgent";
import { syncOsuDirectBudget } from "./osu/archiveMirrors";
import { scrapeOsu, type OsuScrapeOptions } from "./osu/osuScraper";
import { selectCandidateSets, DEFAULT_EASY_BELOW_STARS, type CandidateSet } from "./osu/setSelection";
import { FailedSets } from "./osu/failedSets";
import { listFinishedSetIds, readCollectionStats } from "./osu/collectionStats";
import { summarizeCatalog } from "./osu/catalogSummary";
import { BYTES_PER_GIGABYTE, freeBytesAt } from "./osu/diskSpace";
import { STAR_BUCKET_LABELS, formatHistogram } from "./osu/starBuckets";
import { ScrapeProgress, type ScrapeTotals } from "./scrapeProgress";

const INTERRUPTED_EXIT_CODE = 130;
const DOWNLOAD_REPORT_STEP_PERCENT = 10;

interface OsuCommandFlags {
  sets: number;
  easyBelow: number;
  easyOnly: boolean;
  out: string;
  dumpDir: string;
  concurrency: number;
  delayMs: number;
  minFreeGb: number;
  summarySeconds: number;
  verbose: boolean;
}

interface DirectoryFlags {
  out: string;
  dumpDir: string;
}

function parsePositiveInteger(value: string): number {
  const parsed = Number(value);
  if (!Number.isInteger(parsed) || parsed < 1) throw new InvalidArgumentError("Expected a whole number of at least 1.");

  return parsed;
}

function parseNonNegativeInteger(value: string): number {
  const parsed = Number(value);
  if (!Number.isInteger(parsed) || parsed < 0) throw new InvalidArgumentError("Expected a whole number of at least 0.");

  return parsed;
}

function parseNonNegativeNumber(value: string): number {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed < 0) throw new InvalidArgumentError("Expected a number of at least 0.");

  return parsed;
}

function parseSetCount(value: string): number {
  if (value === "all") return Number.POSITIVE_INFINITY;

  return parsePositiveInteger(value);
}

function catalogEvents(): CatalogEvents {
  let reportedPercent = -DOWNLOAD_REPORT_STEP_PERCENT;

  return {
    message: (text) => console.log(text),
    warning: (text) => console.log(styleText("yellow", `! ${text}`)),
    downloadProgress: (downloadedBytes, totalBytes) => {
      const percent = Math.floor((downloadedBytes / totalBytes) * 100);
      if (percent < reportedPercent + DOWNLOAD_REPORT_STEP_PERCENT) return;

      reportedPercent = percent;
      console.log(`  dump ${percent}% (${(downloadedBytes / BYTES_PER_GIGABYTE).toFixed(2)} GB)`);
    },
    indexProgress: (report) => console.log(`  indexed ${report.standardBeatmaps} osu!standard beatmaps of ${report.scannedFiles} files`),
  };
}

async function runOsuCommand(flags: OsuCommandFlags): Promise<void> {
  const outDir = resolve(flags.out);
  const catalog = await loadBeatmapCatalog(resolve(flags.dumpDir), catalogEvents());
  const failedSets = await FailedSets.load(outDir);
  const candidates = await chooseCandidates(catalog.beatmaps, outDir, failedSets, flags);
  const options: OsuScrapeOptions = {
    outDir,
    dumpDate: catalog.dumpDate,
    setCount: flags.sets,
    delayMs: flags.delayMs,
    concurrency: flags.concurrency,
    minFreeBytes: flags.minFreeGb * BYTES_PER_GIGABYTE,
  };

  await runScrape(options, candidates, failedSets, flags);
}

async function chooseCandidates(
  beatmaps: IndexedBeatmap[],
  outDir: string,
  failedSets: FailedSets,
  flags: OsuCommandFlags,
): Promise<CandidateSet[]> {
  const finishedSetIds = await listFinishedSetIds(outDir);
  const givenUpSetIds = failedSets.givenUpSetIds();
  const excludedSetIds = new Set([...finishedSetIds, ...givenUpSetIds]);
  const candidates = selectCandidateSets(beatmaps, { easyBelowStars: flags.easyBelow, easyOnly: flags.easyOnly, excludedSetIds });
  const withEasyCharts = candidates.filter((candidate) => candidate.easyCount > 0).length;

  console.log(
    `${candidates.length} sets to collect (${withEasyCharts} with a chart below ${flags.easyBelow} stars); ` +
      `${finishedSetIds.length} already on disk, ${givenUpSetIds.size} given up after repeated failures`,
  );
  return candidates;
}

async function runScrape(
  options: OsuScrapeOptions,
  candidates: CandidateSet[],
  failedSets: FailedSets,
  flags: OsuCommandFlags,
): Promise<void> {
  const target = Math.min(options.setCount, candidates.length);
  const collection = await readCollectionStats(options.outDir);
  const readFreeBytes = () => freeBytesAt(options.outDir);
  const progress = new ScrapeProgress(target, flags.verbose, collection, readFreeBytes);
  const stopController = new AbortController();

  stopOnInterrupt(stopController, progress);
  await syncOsuDirectBudget(USER_AGENT, (message) => progress.warning(message));
  progress.startSummaries(flags.summarySeconds);
  await scrapeOsu({ ...options, setCount: target }, candidates, failedSets, progress, stopController.signal);
  printSummary(await progress.stop(), progress.elapsedSeconds(), options.outDir);
}

// The first interrupt lets in-flight sets finish, so no set is left half written; the second quits at once.
function stopOnInterrupt(stopController: AbortController, progress: ScrapeProgress): void {
  const requestStop = () => {
    if (stopController.signal.aborted) process.exit(INTERRUPTED_EXIT_CODE);

    stopController.abort();
    progress.message(styleText("yellow", "Stopping after the sets in flight. Press Ctrl-C again to quit now; run the same command to resume."));
  };

  process.on("SIGINT", requestStop);
  process.on("SIGTERM", requestStop);
}

function printSummary(totals: ScrapeTotals, elapsedSeconds: number, outDir: string): void {
  console.log("");
  console.log(styleText("bold", "Scrape summary"));
  console.log(`  downloaded  ${totals.savedSets} sets, ${totals.charts} charts`);
  console.log(`  failed      ${totals.failedSets} sets (retried on later runs, up to 3 attempts each)`);
  console.log(`  took        ${elapsedSeconds.toFixed(0)} s`);
  console.log(`  output      ${outDir}`);
}

async function runStatusCommand(flags: DirectoryFlags): Promise<void> {
  const outDir = resolve(flags.out);
  const stats = await readCollectionStats(outDir);
  const failedSets = await FailedSets.load(outDir);

  console.log(`${outDir}`);
  console.log(`  sets      ${stats.sets}`);
  console.log(`  charts    ${stats.charts}`);
  console.log(`  on disk   ${(stats.bytes / BYTES_PER_GIGABYTE).toFixed(2)} GB`);
  console.log(`  free      ${((await freeBytesAt(outDir)) / BYTES_PER_GIGABYTE).toFixed(1)} GB`);
  console.log(`  given up  ${failedSets.givenUpSetIds().size} sets`);
  console.log(`  stars     ${formatHistogram(stats.histogram)}`);
}

async function runIndexCommand(flags: DirectoryFlags): Promise<void> {
  const catalog = await loadBeatmapCatalog(resolve(flags.dumpDir), catalogEvents());
  const summary = summarizeCatalog(catalog.beatmaps);

  console.log(`dump ${catalog.dumpDate}: ${summary.setCount} osu!standard sets, ${summary.chartCount} charts`);
  console.log("  stars   sets   charts");
  STAR_BUCKET_LABELS.forEach((label, bucket) => {
    console.log(`  ${label.padEnd(5)} ${String(summary.setsPerBucket[bucket]).padStart(6)} ${String(summary.chartsPerBucket[bucket]).padStart(8)}`);
  });
}

const program = new Command()
  .name("synapse-scrape")
  .description("Collect reference charts and audio for training the Synapse chart generator.")
  .version("0.2.0");

program
  .command("osu")
  .description("Download osu!standard beatmap sets chosen from the official osu! data dump, easy charts first.")
  .option("-n, --sets <count|all>", "number of beatmap sets to collect", parseSetCount, 50)
  .option("--easy-below <stars>", "star rating below which a chart counts as easy and its set is prioritised", parseNonNegativeNumber, DEFAULT_EASY_BELOW_STARS)
  .option("--easy-only", "collect only sets that have an easy chart", false)
  .option("-o, --out <dir>", "output directory", "data/osu")
  .option("--dump-dir <dir>", "where the osu! data dump and its index are kept", "data/osu-dump")
  .option("-c, --concurrency <count>", "sets downloaded in parallel", parsePositiveInteger, 4)
  .option("--delay-ms <ms>", "pause per worker between downloads", parseNonNegativeInteger, 2000)
  .option("--min-free-gb <gigabytes>", "stop cleanly when the disk has less free space", parseNonNegativeNumber, 20)
  .option("--summary-seconds <seconds>", "interval of the one-line collection summary", parsePositiveInteger, 300)
  .option("-v, --verbose", "log every saved set, not only failures", false)
  .action(runOsuCommand);

program
  .command("status")
  .description("Show what has been collected: sets, charts, star histogram and disk use.")
  .option("-o, --out <dir>", "output directory", "data/osu")
  .action(runStatusCommand);

program
  .command("index")
  .description("Download the osu! data dump if needed and show how many osu!standard sets and charts it holds per star bucket.")
  .option("--dump-dir <dir>", "where the osu! data dump and its index are kept", "data/osu-dump")
  .action(runIndexCommand);

await program.parseAsync();
