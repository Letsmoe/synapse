// Finds and downloads the newest osu! data dump from data.ppy.sh. The download resumes
// from a partial file and is checked against the server's reported size.

import { mkdir, open, rename, stat } from "node:fs/promises";
import { join } from "node:path";
import { USER_AGENT } from "./userAgent";

const DUMP_INDEX_URL = "https://data.ppy.sh/";
const DUMP_FILE_PATTERN = /\b(\d{4}_\d{2}_\d{2})_osu_files\.tar\.bz2\b/g;
const INDEX_TIMEOUT_MS = 30_000;
const DOWNLOAD_ATTEMPTS = 5;
const RETRY_DELAY_MS = 30_000;

export interface DumpFile {
  date: string;
  fileName: string;
  url: string;
}

export function newestDumpIn(indexHtml: string): DumpFile | undefined {
  const dates = [...indexHtml.matchAll(DUMP_FILE_PATTERN)].map((match) => match[1]).sort();
  const newestDate = dates.at(-1);
  if (newestDate === undefined) return undefined;

  return dumpFileOf(newestDate);
}

export function dumpFileOf(date: string): DumpFile {
  const fileName = `${date}_osu_files.tar.bz2`;

  return { date, fileName, url: `${DUMP_INDEX_URL}${fileName}` };
}

export async function findNewestDump(): Promise<DumpFile> {
  const response = await fetch(DUMP_INDEX_URL, {
    headers: { "User-Agent": USER_AGENT },
    signal: AbortSignal.timeout(INDEX_TIMEOUT_MS),
  });
  if (!response.ok) throw new Error(`HTTP ${response.status} listing ${DUMP_INDEX_URL}`);

  const dump = newestDumpIn(await response.text());
  if (dump === undefined) throw new Error(`no osu_files dump listed at ${DUMP_INDEX_URL}`);

  return dump;
}

export async function downloadDump(
  dump: DumpFile,
  dumpDir: string,
  onProgress: (downloadedBytes: number, totalBytes: number) => void,
  warn: (message: string) => void,
): Promise<string> {
  await mkdir(dumpDir, { recursive: true });
  const finalPath = join(dumpDir, dump.fileName);
  const partialPath = `${finalPath}.partial`;
  const totalBytes = await remoteSize(dump);

  if ((await sizeOf(finalPath)) === totalBytes) return finalPath;

  await fetchWithRetries(dump, partialPath, totalBytes, onProgress, warn);
  await rename(partialPath, finalPath);
  return finalPath;
}

async function fetchWithRetries(
  dump: DumpFile,
  partialPath: string,
  totalBytes: number,
  onProgress: (downloadedBytes: number, totalBytes: number) => void,
  warn: (message: string) => void,
): Promise<void> {
  for (let attempt = 1; ; attempt++) {
    const failure = await attemptFetch(dump, partialPath, totalBytes, onProgress);
    if (failure === undefined) return;
    if (attempt >= DOWNLOAD_ATTEMPTS) throw failure;

    warn(`dump download interrupted (${failure.message}); resuming in ${RETRY_DELAY_MS / 1000}s`);
    await Bun.sleep(RETRY_DELAY_MS);
  }
}

async function attemptFetch(
  dump: DumpFile,
  partialPath: string,
  totalBytes: number,
  onProgress: (downloadedBytes: number, totalBytes: number) => void,
): Promise<Error | undefined> {
  try {
    await fetchRemainder(dump, partialPath, totalBytes, onProgress);
    return undefined;
  } catch (error) {
    return error as Error;
  }
}

async function remoteSize(dump: DumpFile): Promise<number> {
  const response = await fetch(dump.url, { method: "HEAD", headers: { "User-Agent": USER_AGENT } });
  const totalBytes = Number(response.headers.get("Content-Length"));
  if (!response.ok || !Number.isFinite(totalBytes) || totalBytes <= 0) {
    throw new Error(`cannot read the size of ${dump.url} (HTTP ${response.status})`);
  }

  return totalBytes;
}

async function sizeOf(path: string): Promise<number> {
  try {
    return (await stat(path)).size;
  } catch {
    return -1;
  }
}

async function fetchRemainder(
  dump: DumpFile,
  partialPath: string,
  totalBytes: number,
  onProgress: (downloadedBytes: number, totalBytes: number) => void,
): Promise<void> {
  let downloadedBytes = Math.max(0, await sizeOf(partialPath));
  if (downloadedBytes > totalBytes) downloadedBytes = 0;
  if (downloadedBytes === totalBytes) return;

  const response = await fetch(dump.url, {
    headers: { "User-Agent": USER_AGENT, Range: `bytes=${downloadedBytes}-` },
  });
  if (!response.ok || response.body === null) throw new Error(`HTTP ${response.status} downloading ${dump.url}`);
  if (response.status !== 206) downloadedBytes = 0;

  const output = await open(partialPath, resumeFlags(downloadedBytes));
  try {
    for await (const chunk of response.body) {
      await output.write(chunk);
      downloadedBytes += chunk.length;
      onProgress(downloadedBytes, totalBytes);
    }
  } finally {
    await output.close();
  }

  if (downloadedBytes !== totalBytes) throw new Error(`received ${downloadedBytes} of ${totalBytes} bytes`);
}

// Append when continuing a partial file, truncate when the server restarts the transfer.
function resumeFlags(downloadedBytes: number): string {
  if (downloadedBytes > 0) return "a";

  return "w";
}
