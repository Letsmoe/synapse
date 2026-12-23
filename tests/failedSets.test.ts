import { afterEach, expect, test } from "bun:test";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { FailedSets, MAX_ATTEMPTS } from "../scraper/osu/failedSets";

let directory = "";

afterEach(async () => {
  await rm(directory, { recursive: true, force: true });
});

test("gives a set up after repeated failures, across restarts", async () => {
  directory = await mkdtemp(join(tmpdir(), "failed-test-"));
  const failedSets = await FailedSets.load(directory);

  for (let attempt = 0; attempt < MAX_ATTEMPTS - 1; attempt++) await failedSets.recordFailure(5, "no mirror");
  await failedSets.recordFailure(6, "no mirror");
  expect((await FailedSets.load(directory)).givenUpSetIds().size).toBe(0);

  await failedSets.recordFailure(5, "no mirror");
  expect([...(await FailedSets.load(directory)).givenUpSetIds()]).toEqual([5]);
});

test("forgets a set once it succeeds", async () => {
  directory = await mkdtemp(join(tmpdir(), "failed-test-"));
  const failedSets = await FailedSets.load(directory);

  for (let attempt = 0; attempt < MAX_ATTEMPTS; attempt++) await failedSets.recordFailure(5, "no mirror");
  await failedSets.clear(5);

  expect((await FailedSets.load(directory)).givenUpSetIds().size).toBe(0);
});
