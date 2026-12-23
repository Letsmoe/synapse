import { afterEach, describe, expect, test } from "bun:test";
import { downloadArchive, failureBenchMs, retryAfterMs, type ArchiveMirror } from "../scraper/osu/archiveMirrors";
import { RollingBudget } from "../scraper/osu/downloadBudget";

const ZIP_BYTES = new Uint8Array([0x50, 0x4b, 0x03, 0x04, 1, 2, 3]);
const realFetch = globalThis.fetch;

function fakeMirrors(): ArchiveMirror[] {
  return ["a", "b", "c"].map((name) => ({
    name,
    archiveUrl: (setId: number) => `https://${name}.test/${setId}`,
    benchedUntil: 0,
    consecutiveFailures: 0,
  }));
}

// Each URL answers with its responses in order, repeating the last one.
function fakeFetch(responsesByHost: Record<string, Array<() => Response>>, calls: string[]) {
  globalThis.fetch = (async (input: string | URL | Request) => {
    const url = String(input);
    const host = new URL(url).hostname.split(".")[0];
    calls.push(host);
    const responses = responsesByHost[host];
    if (responses.length > 1) return responses.shift()!();

    return responses[0]();
  }) as typeof fetch;
}

afterEach(() => {
  globalThis.fetch = realFetch;
});

describe("downloadArchive", () => {
  test("waits out a rate limit and retries the same mirror", async () => {
    const calls: string[] = [];
    const rateLimited = () => new Response("slow down", { status: 429, headers: { "Retry-After": "0" } });
    const missing = () => new Response("", { status: 404 });
    fakeFetch({ a: [rateLimited, () => new Response(ZIP_BYTES)], b: [missing], c: [missing] }, calls);

    const archive = await downloadArchive(0, "test", () => {}, fakeMirrors());

    expect(archive).toEqual(ZIP_BYTES);
    expect(calls.filter((host) => host === "a").length).toBe(2);
  });

  test("gives up once every mirror failed outright, trying each once", async () => {
    const calls: string[] = [];
    const missing = () => new Response("", { status: 404 });
    fakeFetch({ a: [missing], b: [missing], c: [missing] }, calls);

    await expect(downloadArchive(0, "test", () => {}, fakeMirrors())).rejects.toThrow();
    expect(calls.sort()).toEqual(["a", "b", "c"]);
  });

  test("moves on to the next mirror when one errors, and benches the failing one", async () => {
    const calls: string[] = [];
    const mirrors = fakeMirrors();
    fakeFetch({ a: [() => new Response("", { status: 500 })], b: [() => new Response(ZIP_BYTES)], c: [() => new Response(ZIP_BYTES)] }, calls);

    const archive = await downloadArchive(0, "test", () => {}, mirrors);

    expect(archive).toEqual(ZIP_BYTES);
    expect(calls).toEqual(["a", "b"]);
    expect(mirrors[0].benchedUntil).toBeGreaterThan(Date.now());
    expect(mirrors[0].consecutiveFailures).toBe(1);
  });

  test("benches a mirror that denies access for a long time and uses the others", async () => {
    const calls: string[] = [];
    const mirrors = fakeMirrors();
    fakeFetch({ a: [() => new Response("banned", { status: 403 })], b: [() => new Response(ZIP_BYTES)], c: [() => new Response(ZIP_BYTES)] }, calls);

    await downloadArchive(0, "test", () => {}, mirrors);

    expect(mirrors[0].benchedUntil - Date.now()).toBeGreaterThan(30 * 60_000);
  });

  test("a successful download resets the mirror's failure count", async () => {
    const mirrors = fakeMirrors();
    mirrors[0].consecutiveFailures = 3;
    fakeFetch({ a: [() => new Response(ZIP_BYTES)], b: [() => new Response(ZIP_BYTES)], c: [() => new Response(ZIP_BYTES)] }, []);

    await downloadArchive(0, "test", () => {}, mirrors);

    expect(mirrors[0].consecutiveFailures).toBe(0);
  });

  test("tries mirrors in priority order and skips one whose budget is spent", async () => {
    const calls: string[] = [];
    const mirrors = fakeMirrors();
    mirrors[0].budget = new RollingBudget(1, Number.MAX_SAFE_INTEGER);
    mirrors[0].budget.reserveDownload(Date.now());
    fakeFetch({ a: [() => new Response(ZIP_BYTES)], b: [() => new Response(ZIP_BYTES)], c: [() => new Response(ZIP_BYTES)] }, calls);

    await downloadArchive(0, "test", () => {}, mirrors);

    expect(calls).toEqual(["b"]);
  });

  test("counts each download against the mirror's budget", async () => {
    const mirrors = fakeMirrors();
    mirrors[0].budget = new RollingBudget(2, Number.MAX_SAFE_INTEGER);
    fakeFetch({ a: [() => new Response(ZIP_BYTES)], b: [() => new Response(ZIP_BYTES)], c: [() => new Response(ZIP_BYTES)] }, []);

    await downloadArchive(0, "test", () => {}, mirrors);
    await downloadArchive(1, "test", () => {}, mirrors);

    expect(mirrors[0].budget!.waitMs(Date.now())).toBeGreaterThan(0);
  });

  test("treats a response that is not a zip as a failure and moves on", async () => {
    const calls: string[] = [];
    fakeFetch({ a: [() => new Response("<html>")], b: [() => new Response(ZIP_BYTES)], c: [() => new Response(ZIP_BYTES)] }, calls);

    const archive = await downloadArchive(0, "test", () => {}, fakeMirrors());

    expect(archive).toEqual(ZIP_BYTES);
    expect(calls).toEqual(["a", "b"]);
  });
});

test("failure bench doubles per consecutive failure up to half an hour", () => {
  expect([1, 2, 3].map(failureBenchMs)).toEqual([30_000, 60_000, 120_000]);
  expect(failureBenchMs(30)).toBe(30 * 60_000);
});

describe("retryAfterMs", () => {
  test("reads seconds, HTTP dates, and falls back to a minute", () => {
    expect(retryAfterMs("30")).toBe(30_000);
    expect(retryAfterMs(new Date(Date.now() + 10_000).toUTCString())).toBeGreaterThan(8_000);
    expect(retryAfterMs(null)).toBe(60_000);
    expect(retryAfterMs("soon")).toBe(60_000);
  });
});
