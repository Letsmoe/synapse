// Live progress for a scrape. A bar (TTY only) shows this run; a one-line summary of the whole
// collection, including its star histogram, is logged at a fixed interval so unattended runs
// leave a readable trail. Log lines are printed above the bar.

import { MultiBar, Presets, type SingleBar } from "cli-progress";
import { styleText } from "node:util";
import type { ScrapeEvents } from "./osu/osuScraper";
import type { CandidateSet } from "./osu/setSelection";
import type { ConvertedDifficulty } from "./osu/beatmapSetArchive";
import { addSetToStats, type CollectionStats } from "./osu/collectionStats";
import { BYTES_PER_GIGABYTE } from "./osu/diskSpace";
import { formatHistogram } from "./osu/starBuckets";

const BAR_FORMAT =
  "{bar} {value}/{total} sets | {active} active | {failed} failed | {duration_formatted} | ETA {eta_formatted}";
const SECONDS_PER_HOUR = 3600;

export interface ScrapeTotals {
  savedSets: number;
  failedSets: number;
  activeSets: number;
  charts: number;
}

export class ScrapeProgress implements ScrapeEvents {
  private readonly multiBar: MultiBar;
  private readonly bar: SingleBar;
  private readonly totals: ScrapeTotals = { savedSets: 0, failedSets: 0, activeSets: 0, charts: 0 };
  private readonly startedAt = Date.now();
  private summaryTimer: ReturnType<typeof setInterval> | undefined;

  constructor(
    targetSets: number,
    private readonly verbose: boolean,
    private readonly collection: CollectionStats,
    private readonly readFreeBytes: () => Promise<number>,
  ) {
    this.multiBar = new MultiBar(
      { format: BAR_FORMAT, hideCursor: true, clearOnComplete: false, noTTYOutput: false, gracefulExit: false, etaBuffer: 50 },
      Presets.shades_classic,
    );
    this.bar = this.multiBar.create(targetSets, 0, this.barPayload());
  }

  startSummaries(intervalSeconds: number): void {
    void this.logSummary();
    this.summaryTimer = setInterval(() => void this.logSummary(), intervalSeconds * 1000);
  }

  setStarted(_candidateSet: CandidateSet): void {
    this.totals.activeSets += 1;
    this.bar.update(this.barPayload());
  }

  setSaved(candidateSet: CandidateSet, difficulties: ConvertedDifficulty[], diskBytes: number): void {
    this.totals.activeSets -= 1;
    this.totals.savedSets += 1;
    this.totals.charts += difficulties.length;
    addSetToStats(this.collection, difficulties.map((difficulty) => difficulty.starRating), diskBytes);
    this.bar.increment(this.barPayload());
    if (this.verbose) this.log(styleText("green", `+ ${describeSet(candidateSet)} (${difficulties.length} charts)`));
  }

  setFailed(candidateSet: CandidateSet, reason: string): void {
    this.totals.activeSets -= 1;
    this.totals.failedSets += 1;
    this.bar.update(this.barPayload());
    this.log(styleText("red", `x ${describeSet(candidateSet)}: ${reason}`));
  }

  warning(message: string): void {
    this.log(styleText("yellow", `! ${message}`));
  }

  message(text: string): void {
    this.log(text);
  }

  async stop(): Promise<ScrapeTotals> {
    if (this.summaryTimer !== undefined) clearInterval(this.summaryTimer);
    await this.logSummary();
    if (process.stdout.isTTY) this.multiBar.stop();

    return { ...this.totals };
  }

  elapsedSeconds(): number {
    return (Date.now() - this.startedAt) / 1000;
  }

  private async logSummary(): Promise<void> {
    try {
      this.log(summaryLine(this.totals, this.collection, this.elapsedSeconds(), await this.readFreeBytes()));
    } catch (error) {
      this.warning(`could not write the summary: ${(error as Error).message}`);
    }
  }

  // Without a terminal the bar is inactive and would swallow log lines, so they go to stdout directly.
  private log(line: string): void {
    if (process.stdout.isTTY) {
      this.multiBar.log(`${line}\n`);
      return;
    }

    console.log(line);
  }

  private barPayload() {
    return { active: this.totals.activeSets, failed: this.totals.failedSets };
  }
}

export function summaryLine(
  totals: ScrapeTotals,
  collection: CollectionStats,
  elapsedSeconds: number,
  freeBytes: number,
): string {
  const setsPerHour = Math.round((totals.savedSets / Math.max(1, elapsedSeconds)) * SECONDS_PER_HOUR);
  const collectionGigabytes = (collection.bytes / BYTES_PER_GIGABYTE).toFixed(1);
  const freeGigabytes = (freeBytes / BYTES_PER_GIGABYTE).toFixed(1);

  return [
    `[${formatDuration(elapsedSeconds)}]`,
    `run +${totals.savedSets} sets (${setsPerHour}/h), ${totals.failedSets} failed`,
    `collection ${collection.sets} sets, ${collection.charts} charts, ${collectionGigabytes} GB`,
    `stars ${formatHistogram(collection.histogram)}`,
    `${freeGigabytes} GB free`,
  ].join(" | ");
}

function formatDuration(totalSeconds: number): string {
  const hours = Math.floor(totalSeconds / SECONDS_PER_HOUR);
  const minutes = Math.floor((totalSeconds % SECONDS_PER_HOUR) / 60);

  return `${hours}h${String(minutes).padStart(2, "0")}m`;
}

function describeSet(candidateSet: CandidateSet): string {
  return `${candidateSet.setId} ${candidateSet.artist} - ${candidateSet.title}`;
}
