import { afterEach, describe, expect, test } from "bun:test";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { downloadDump, newestDumpIn } from "../scraper/osu/dumpDownload";

const temporaryDirectories: string[] = [];

afterEach(async () => {
  for (const directory of temporaryDirectories.splice(0)) await rm(directory, { recursive: true, force: true });
});

async function temporaryDirectory(): Promise<string> {
  const directory = await mkdtemp(join(tmpdir(), "dump-test-"));
  temporaryDirectories.push(directory);
  return directory;
}

describe("newestDumpIn", () => {
  test("picks the latest osu_files dump from the index page", () => {
    const html = `
      <a href='2026_09_01_osu_files.tar.bz2'>x</a>
      <a href='2026_12_01_osu_files.tar.bz2'>x</a>
      <a href='2026_12_01_performance_osu_top_1000.tar.bz2'>x</a>
      <a href='2026_11_05_osu_files.tar.bz2'>x</a>`;

    expect(newestDumpIn(html)).toMatchObject({ date: "2026_12_01", fileName: "2026_12_01_osu_files.tar.bz2" });
  });

  test("returns nothing when no dump is listed", () => {
    expect(newestDumpIn("<a href='2026_12_01_performance_osu_top_1000.tar.bz2'>x</a>")).toBeUndefined();
  });
});

describe("downloadDump", () => {
  const content = new Uint8Array(10_000).map((_, index) => index % 251);

  function serveContent() {
    return Bun.serve({
      port: 0,
      fetch(request) {
        const rangeHeader = request.headers.get("Range");
        let start = 0;
        if (rangeHeader !== null) start = Number(rangeHeader.match(/bytes=(\d+)-/)![1]);
        const status = start > 0 ? 206 : 200;
        return new Response(content.slice(start), { status, headers: { "Content-Length": String(content.length - start) } });
      },
    });
  }

  test("resumes a partial file and keeps the result byte-identical", async () => {
    const server = serveContent();
    const directory = await temporaryDirectory();
    const dump = { date: "2026_12_01", fileName: "dump.tar.bz2", url: `http://localhost:${server.port}/dump.tar.bz2` };
    await writeFile(join(directory, "dump.tar.bz2.partial"), content.slice(0, 4000));

    const path = await downloadDump(dump, directory, () => {}, () => {});
    server.stop(true);

    expect(new Uint8Array(await Bun.file(path).arrayBuffer())).toEqual(content);
  });

  test("does nothing when the finished file already has the server's size", async () => {
    const server = serveContent();
    const directory = await temporaryDirectory();
    const dump = { date: "2026_12_01", fileName: "dump.tar.bz2", url: `http://localhost:${server.port}/dump.tar.bz2` };
    await writeFile(join(directory, "dump.tar.bz2"), content);
    let reportedProgress = false;

    await downloadDump(dump, directory, () => (reportedProgress = true), () => {});
    server.stop(true);

    expect(reportedProgress).toBe(false);
  });
});
