import { test, expect, describe } from "bun:test";
import { runWorkerPool } from "../scraper/workerPool";

async function* numbers(count: number): AsyncGenerator<number> {
  for (let value = 0; value < count; value++) yield value;
}

describe("runWorkerPool", () => {
  test("stops at the target even when every item finishes instantly", async () => {
    const processed: number[] = [];

    await runWorkerPool({
      items: numbers(100),
      concurrency: 8,
      target: 12,
      process: async (item) => {
        processed.push(item);
        return true;
      },
    });

    expect(processed.length).toBe(12);
  });

  test("replaces failed items so the target is still reached", async () => {
    const succeeded: number[] = [];

    await runWorkerPool({
      items: numbers(100),
      concurrency: 4,
      target: 10,
      process: async (item) => {
        await Bun.sleep(1);
        if (item % 3 === 0) return false;

        succeeded.push(item);
        return true;
      },
    });

    expect(succeeded.length).toBe(10);
  });

  test("hands every item to exactly one worker and ends when items run out", async () => {
    const processed: number[] = [];

    await runWorkerPool({
      items: numbers(5),
      concurrency: 8,
      target: 50,
      process: async (item) => {
        processed.push(item);
        return true;
      },
    });

    expect(processed.sort()).toEqual([0, 1, 2, 3, 4]);
  });
});
