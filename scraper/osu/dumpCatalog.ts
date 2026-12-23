// Resolves the beatmap index for the newest osu! data dump: downloads the dump and builds the
// index the first time, and reuses the cached index afterwards. Without network access the
// newest cached index is used.

import { readdir } from "node:fs/promises";
import { join } from "node:path";
import { buildDumpIndex, readDumpIndex, type IndexBuildReport, type IndexedBeatmap } from "./dumpIndex";
import { downloadDump, dumpFileOf, findNewestDump, type DumpFile } from "./dumpDownload";

const INDEX_FILE_SUFFIX = "_osu_index.jsonl";
const INDEX_FILE_PATTERN = /^(\d{4}_\d{2}_\d{2})_osu_index\.jsonl$/;

export interface CatalogEvents {
  message(text: string): void;
  warning(text: string): void;
  downloadProgress(downloadedBytes: number, totalBytes: number): void;
  indexProgress(report: IndexBuildReport): void;
}

export interface BeatmapCatalog {
  dumpDate: string;
  beatmaps: IndexedBeatmap[];
}

export async function loadBeatmapCatalog(dumpDir: string, events: CatalogEvents): Promise<BeatmapCatalog> {
  const dump = await chooseDump(dumpDir, events);
  const indexPath = join(dumpDir, `${dump.date}${INDEX_FILE_SUFFIX}`);

  if (!(await Bun.file(indexPath).exists())) await createIndex(dump, dumpDir, indexPath, events);

  return { dumpDate: dump.date, beatmaps: await readDumpIndex(indexPath) };
}

async function chooseDump(dumpDir: string, events: CatalogEvents): Promise<DumpFile> {
  try {
    return await findNewestDump();
  } catch (error) {
    const cachedDate = await newestCachedIndexDate(dumpDir);
    if (cachedDate === undefined) throw error;

    events.warning(`cannot list data.ppy.sh (${(error as Error).message}); using the cached ${cachedDate} index`);
    return dumpFileOf(cachedDate);
  }
}

async function newestCachedIndexDate(dumpDir: string): Promise<string | undefined> {
  const names = await readdir(dumpDir).catch(() => [] as string[]);
  const dates: string[] = [];

  for (const name of names) {
    const match = name.match(INDEX_FILE_PATTERN);
    if (match !== null) dates.push(match[1]);
  }

  return dates.sort().at(-1);
}

async function createIndex(dump: DumpFile, dumpDir: string, indexPath: string, events: CatalogEvents): Promise<void> {
  events.message(`downloading ${dump.fileName} (resumable, kept in ${dumpDir})`);
  const dumpPath = await downloadDump(dump, dumpDir, events.downloadProgress, events.warning);

  events.message(`indexing ${dump.fileName}: decompressing and rating every osu!standard beatmap (a few minutes, once)`);
  const report = await buildDumpIndex(dumpPath, indexPath, events.indexProgress);
  events.message(`indexed ${report.standardBeatmaps} osu!standard beatmaps (${report.otherModes} other-mode files, ${report.unusable} unusable: ${JSON.stringify(report.unusableReasons)})`);
}
