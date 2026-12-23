// What a dataset directory holds: sets, charts, a star histogram and bytes on disk.
// Read from each set's set.json, the file whose presence marks a finished set.

import { readdir, stat } from "node:fs/promises";
import { join } from "node:path";
import { SET_MANIFEST_FILE } from "./beatmapSetArchive";
import { addToHistogram, emptyHistogram } from "./starBuckets";

export interface CollectionStats {
  sets: number;
  charts: number;
  bytes: number;
  histogram: number[];
}

export function emptyCollectionStats(): CollectionStats {
  return { sets: 0, charts: 0, bytes: 0, histogram: emptyHistogram() };
}

export function addSetToStats(stats: CollectionStats, starRatings: number[], bytes: number): void {
  stats.sets += 1;
  stats.charts += starRatings.length;
  stats.bytes += bytes;
  for (const starRating of starRatings) addToHistogram(stats.histogram, starRating);
}

export async function readCollectionStats(outDir: string): Promise<CollectionStats> {
  const stats = emptyCollectionStats();

  for (const setId of await listFinishedSetIds(outDir)) {
    const setDir = join(outDir, String(setId));
    const manifest = await Bun.file(join(setDir, SET_MANIFEST_FILE)).json();
    const starRatings = manifest.difficulties.map((difficulty: { starRating: number }) => difficulty.starRating);
    addSetToStats(stats, starRatings, await directoryBytes(setDir));
  }

  return stats;
}

export async function listFinishedSetIds(outDir: string): Promise<number[]> {
  const entries = await readdir(outDir, { withFileTypes: true }).catch(() => []);
  const setIds: number[] = [];

  for (const entry of entries) {
    const isSetDir = entry.isDirectory() && /^\d+$/.test(entry.name);
    if (isSetDir && (await Bun.file(join(outDir, entry.name, SET_MANIFEST_FILE)).exists())) setIds.push(Number(entry.name));
  }

  return setIds;
}

export async function directoryBytes(directory: string): Promise<number> {
  let total = 0;

  for (const name of await readdir(directory)) {
    total += (await stat(join(directory, name))).size;
  }

  return total;
}
