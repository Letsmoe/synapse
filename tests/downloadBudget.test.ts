import { describe, expect, test } from "bun:test";
import { RollingBudget } from "../scraper/osu/downloadBudget";

const HOUR_MS = 3_600_000;
const GIGABYTE = 1024 ** 3;

describe("RollingBudget", () => {
  test("allows downloads up to the hourly count, then waits for the oldest to age out", () => {
    const budget = new RollingBudget(3, 100 * GIGABYTE);
    const start = 1_000_000;
    budget.reserveDownload(start);
    budget.reserveDownload(start + 10_000);
    expect(budget.waitMs(start + 20_000)).toBe(0);

    budget.reserveDownload(start + 20_000);

    expect(budget.waitMs(start + 30_000)).toBe(HOUR_MS - 30_000);
    expect(budget.waitMs(start + HOUR_MS + 1)).toBe(0);
  });

  test("waits for the daily byte cap until enough old usage has aged out", () => {
    const budget = new RollingBudget(1000, 6 * GIGABYTE);
    const start = 1_000_000;
    budget.recordBytes(4 * GIGABYTE, start);
    budget.recordBytes(3 * GIGABYTE, start + HOUR_MS);

    expect(budget.waitMs(start + 2 * HOUR_MS)).toBe(24 * HOUR_MS - 2 * HOUR_MS);
    expect(budget.waitMs(start + 24 * HOUR_MS + 1)).toBe(0);
  });

  test("stays open while usage is under the daily cap", () => {
    const budget = new RollingBudget(1000, 6 * GIGABYTE);
    budget.recordBytes(5 * GIGABYTE, 1_000);

    expect(budget.waitMs(2_000)).toBe(0);
  });

  test("seeded usage counts as having just happened", () => {
    const budget = new RollingBudget(5, 6 * GIGABYTE);
    budget.seed(5, 0, 1_000);

    expect(budget.waitMs(1_000)).toBe(HOUR_MS);
  });
});
