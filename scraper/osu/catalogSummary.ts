// Counts of what the dump index holds per star bucket.

import type { IndexedBeatmap } from "./dumpIndex";
import { STAR_BUCKET_COUNT, addToHistogram, emptyHistogram, starBucketOf } from "./starBuckets";

export interface CatalogSummary {
  setCount: number;
  chartCount: number;
  chartsPerBucket: number[];
  setsPerBucket: number[];
}

// A set counts once in every bucket it has at least one chart in.
export function summarizeCatalog(beatmaps: IndexedBeatmap[]): CatalogSummary {
  const chartsPerBucket = emptyHistogram();
  const bucketsBySetId = new Map<number, Set<number>>();

  for (const beatmap of beatmaps) {
    addToHistogram(chartsPerBucket, beatmap.starRating);
    addBucketOfSet(bucketsBySetId, beatmap);
  }

  return {
    setCount: bucketsBySetId.size,
    chartCount: beatmaps.length,
    chartsPerBucket,
    setsPerBucket: countSetsPerBucket(bucketsBySetId),
  };
}

function addBucketOfSet(bucketsBySetId: Map<number, Set<number>>, beatmap: IndexedBeatmap): void {
  let buckets = bucketsBySetId.get(beatmap.setId);
  if (buckets === undefined) {
    buckets = new Set();
    bucketsBySetId.set(beatmap.setId, buckets);
  }

  buckets.add(starBucketOf(beatmap.starRating));
}

function countSetsPerBucket(bucketsBySetId: Map<number, Set<number>>): number[] {
  const setsPerBucket = new Array<number>(STAR_BUCKET_COUNT).fill(0);

  for (const buckets of bucketsBySetId.values()) {
    for (const bucket of buckets) setsPerBucket[bucket] += 1;
  }

  return setsPerBucket;
}
