// Remembers sets that could not be downloaded, so an unattended run does not retry a set that
// no mirror has forever. A set is retried on later runs until it has failed MAX_ATTEMPTS times.

import { rename } from "node:fs/promises";
import { join } from "node:path";

export const FAILED_SETS_FILE = "failed-sets.json";
export const MAX_ATTEMPTS = 3;

interface FailureRecord {
  attempts: number;
  lastError: string;
  lastAttemptAt: string;
}

export class FailedSets {
  private readonly path: string;
  private pendingWrite: Promise<void> = Promise.resolve();

  private constructor(
    outDir: string,
    private readonly records: Record<string, FailureRecord>,
  ) {
    this.path = join(outDir, FAILED_SETS_FILE);
  }

  static async load(outDir: string): Promise<FailedSets> {
    const file = Bun.file(join(outDir, FAILED_SETS_FILE));
    if (!(await file.exists())) return new FailedSets(outDir, {});

    return new FailedSets(outDir, await file.json());
  }

  givenUpSetIds(): Set<number> {
    const setIds = Object.entries(this.records)
      .filter(([, record]) => record.attempts >= MAX_ATTEMPTS)
      .map(([setId]) => Number(setId));

    return new Set(setIds);
  }

  async recordFailure(setId: number, reason: string): Promise<void> {
    this.records[setId] = {
      attempts: this.attemptsOf(setId) + 1,
      lastError: reason,
      lastAttemptAt: new Date().toISOString(),
    };

    await this.save();
  }

  private attemptsOf(setId: number): number {
    const record = this.records[setId];
    if (record === undefined) return 0;

    return record.attempts;
  }

  async clear(setId: number): Promise<void> {
    if (this.records[setId] === undefined) return;

    delete this.records[setId];
    await this.save();
  }

  // Writes are queued so concurrent workers never interleave file contents.
  private save(): Promise<void> {
    this.pendingWrite = this.pendingWrite.then(async () => {
      const temporaryPath = `${this.path}.tmp`;
      await Bun.write(temporaryPath, JSON.stringify(this.records, null, 2));
      await rename(temporaryPath, this.path);
    });

    return this.pendingWrite;
  }
}
