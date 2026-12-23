// Builds a local index of every osu!standard beatmap in the official osu! data dump
// (YYYY_MM_DD_osu_files.tar.bz2: one <beatmapId>.osu per ranked or loved beatmap, all modes,
// no audio). The index is a JSON-lines file, one beatmap per line, with a locally computed
// star rating.

import { rename, rm } from "node:fs/promises";
import { basename } from "node:path";
import { OsuMode, parseOsuBeatmapHeader } from "./osuBeatmap";
import { calculateStarRating } from "./starRating";
import { readTarEntries } from "./tarStream";

const MODE_SCAN_BYTES = 4096;
const PROGRESS_INTERVAL_MS = 15_000;
const PROGRESS_CHECK_EVERY_ENTRIES = 500;
const MODE_LINE_PATTERN = /^Mode\s*:\s*(\d+)/m;

export interface IndexedBeatmap {
  beatmapId: number;
  setId: number;
  version: string;
  starRating: number;
  artist: string;
  title: string;
  creator: string;
}

export interface IndexBuildReport {
  scannedFiles: number;
  standardBeatmaps: number;
  otherModes: number;
  unusable: number;
  unusableReasons: Record<string, number>;
}

export type IndexOutcome =
  | { kind: "indexed"; beatmap: IndexedBeatmap }
  | { kind: "other mode" }
  | { kind: "unusable"; reason: string };

export function indexOsuFile(beatmapId: number, osuFileBytes: Uint8Array): IndexOutcome {
  const head = new TextDecoder().decode(osuFileBytes.subarray(0, MODE_SCAN_BYTES));
  if (modeOfHead(head) !== OsuMode.Standard) return { kind: "other mode" };

  try {
    return indexStandardFile(beatmapId, new TextDecoder().decode(osuFileBytes));
  } catch (error) {
    return { kind: "unusable", reason: (error as Error).message };
  }
}

function modeOfHead(head: string): number {
  const match = head.match(MODE_LINE_PATTERN);
  if (match === null) return OsuMode.Standard;

  return Number(match[1]);
}

function indexStandardFile(beatmapId: number, osuFileText: string): IndexOutcome {
  const header = parseOsuBeatmapHeader(osuFileText);
  if (header.beatmapSetId <= 0) return { kind: "unusable", reason: "no beatmap set id" };

  const beatmap: IndexedBeatmap = {
    beatmapId,
    setId: header.beatmapSetId,
    version: header.version,
    starRating: calculateStarRating(osuFileText),
    artist: header.artist,
    title: header.title,
    creator: header.creator,
  };
  return { kind: "indexed", beatmap };
}

export async function buildDumpIndex(
  dumpPath: string,
  indexPath: string,
  onProgress: (report: IndexBuildReport) => void,
): Promise<IndexBuildReport> {
  const partialPath = `${indexPath}.partial`;
  const decompressor = Bun.spawn(["bzip2", "-dc", dumpPath], { stdout: "pipe", stderr: "pipe" });
  const writer = Bun.file(partialPath).writer();

  try {
    const report = await indexTarStream(decompressor.stdout, writer, onProgress);
    await writer.end();
    await assertDecompressed(decompressor);
    await rename(partialPath, indexPath);
    return report;
  } catch (error) {
    decompressor.kill();
    await rm(partialPath, { force: true });
    throw error;
  }
}

async function indexTarStream(
  tarStream: ReadableStream<Uint8Array>,
  writer: Bun.FileSink,
  onProgress: (report: IndexBuildReport) => void,
): Promise<IndexBuildReport> {
  const report: IndexBuildReport = { scannedFiles: 0, standardBeatmaps: 0, otherModes: 0, unusable: 0, unusableReasons: {} };
  let lastProgressAt = Date.now();

  for await (const entry of readTarEntries(tarStream)) {
    if (!entry.name.endsWith(".osu")) continue;

    const outcome = indexOsuFile(Number.parseInt(basename(entry.name), 10), entry.content);
    countOutcome(report, outcome);
    if (outcome.kind === "indexed") writer.write(`${JSON.stringify(outcome.beatmap)}\n`);

    const isCheckpoint = report.scannedFiles % PROGRESS_CHECK_EVERY_ENTRIES === 0;
    if (isCheckpoint && Date.now() - lastProgressAt >= PROGRESS_INTERVAL_MS) {
      lastProgressAt = Date.now();
      onProgress({ ...report });
    }
  }

  return report;
}

function countOutcome(report: IndexBuildReport, outcome: IndexOutcome): void {
  report.scannedFiles += 1;
  if (outcome.kind === "indexed") report.standardBeatmaps += 1;
  if (outcome.kind === "other mode") report.otherModes += 1;
  if (outcome.kind === "unusable") countUnusable(report, outcome.reason);
}

function countUnusable(report: IndexBuildReport, reason: string): void {
  report.unusable += 1;
  if (report.unusableReasons[reason] === undefined) report.unusableReasons[reason] = 0;
  report.unusableReasons[reason] += 1;
}

async function assertDecompressed(decompressor: Bun.Subprocess<"ignore", "pipe", "pipe">): Promise<void> {
  const exitCode = await decompressor.exited;
  if (exitCode === 0) return;

  const message = await new Response(decompressor.stderr).text();
  throw new Error(`bzip2 failed (exit ${exitCode}); the dump is corrupt or incomplete: ${message.trim()}`);
}

export async function readDumpIndex(indexPath: string): Promise<IndexedBeatmap[]> {
  const text = await Bun.file(indexPath).text();

  return text
    .split("\n")
    .filter((line) => line !== "")
    .map((line) => JSON.parse(line) as IndexedBeatmap);
}
