// Whole-star buckets used to report what a collection holds: 0-1, 1-2, ... 7-8, 8+.

export const STAR_BUCKET_COUNT = 9;
export const STAR_BUCKET_LABELS = ["0-1", "1-2", "2-3", "3-4", "4-5", "5-6", "6-7", "7-8", "8+"];

export function starBucketOf(starRating: number): number {
  return Math.min(STAR_BUCKET_COUNT - 1, Math.max(0, Math.floor(starRating)));
}

export function emptyHistogram(): number[] {
  return new Array<number>(STAR_BUCKET_COUNT).fill(0);
}

export function addToHistogram(histogram: number[], starRating: number): void {
  histogram[starBucketOf(starRating)] += 1;
}

export function formatHistogram(histogram: number[]): string {
  return histogram.map((count, bucket) => `${STAR_BUCKET_LABELS[bucket]}:${count}`).join(" ");
}
