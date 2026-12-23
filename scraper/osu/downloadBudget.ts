// Client-side cap on how much a mirror is asked for, kept below the mirror's documented
// per-IP limits so the mirror never has to refuse us. Usage is counted in rolling windows.

const HOUR_MS = 60 * 60_000;
const DAY_MS = 24 * HOUR_MS;

interface ByteUsage {
  time: number;
  bytes: number;
}

export class RollingBudget {
  private downloadTimes: number[] = [];
  private byteUsages: ByteUsage[] = [];

  constructor(
    private readonly maxDownloadsPerHour: number,
    private readonly maxBytesPerDay: number,
  ) {}

  // Milliseconds until another download fits in both windows; 0 when one fits now.
  waitMs(now: number): number {
    this.prune(now);

    return Math.max(this.waitForDownloadCount(now), this.waitForBytes(now));
  }

  reserveDownload(now: number): void {
    this.downloadTimes.push(now);
  }

  recordBytes(bytes: number, now: number): void {
    this.byteUsages.push({ time: now, bytes });
  }

  // Usage the mirror reports for this IP, counted as having happened now.
  seed(downloads: number, bytes: number, now: number): void {
    for (let download = 0; download < downloads; download++) this.reserveDownload(now);
    this.recordBytes(bytes, now);
  }

  private prune(now: number): void {
    this.downloadTimes = this.downloadTimes.filter((time) => time > now - HOUR_MS);
    this.byteUsages = this.byteUsages.filter((usage) => usage.time > now - DAY_MS);
  }

  private waitForDownloadCount(now: number): number {
    const excess = this.downloadTimes.length - this.maxDownloadsPerHour + 1;
    if (excess <= 0) return 0;

    return this.downloadTimes[excess - 1] + HOUR_MS - now;
  }

  private waitForBytes(now: number): number {
    let usedBytes = this.byteUsages.reduce((total, usage) => total + usage.bytes, 0);

    for (const usage of this.byteUsages) {
      if (usedBytes < this.maxBytesPerDay) return 0;

      usedBytes -= usage.bytes;
      if (usedBytes < this.maxBytesPerDay) return usage.time + DAY_MS - now;
    }

    return 0;
  }
}
