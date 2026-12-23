import { RollingBudget } from "./downloadBudget";

// Downloads .osz archives from public osu! mirrors, no-video variants where a mirror offers
// them. Mirrors are tried in priority order (fastest first). A mirror that rate limits sits
// out for as long as it asks; one that errors or stalls sits out for exponentially longer
// after each consecutive failure. When every mirror is sitting out, a download waits for the
// first to come back rather than failing.

const CONNECT_AND_STALL_TIMEOUT_MS = 60_000;
const FAILURE_BENCH_BASE_MS = 30_000;
const FAILURE_BENCH_MAX_MS = 30 * 60_000;
const ACCESS_DENIED_BENCH_MS = 60 * 60_000;
const DEFAULT_RATE_LIMIT_BENCH_MS = 60_000;
const MAX_RATE_LIMIT_BENCH_MS = 2 * 60 * 60_000;
const MAX_WAITS_PER_SET = 10;
const MAX_TRANSIENT_FAILURES_PER_SET = 6;
const OSU_DIRECT_BUDGET_URL = "https://osu.direct/api/d/budget";
// 80% of osu.direct's documented 200 downloads per hour and 75% of its 8 GB per day.
const OSU_DIRECT_DOWNLOADS_PER_HOUR = 160;
const OSU_DIRECT_BYTES_PER_DAY = 6 * 1024 ** 3;
const ZIP_MAGIC = [0x50, 0x4b, 0x03, 0x04];

export interface ArchiveMirror {
  name: string;
  archiveUrl: (setId: number) => string;
  benchedUntil: number;
  consecutiveFailures: number;
  budget?: RollingBudget;
}

// osu.direct is fast but allows 200 downloads per hour and 8 GB per day per IP. Its budget keeps
// us below that; while it is spent the slower mirrors carry the load, and when they are down too
// a download waits for the budget instead of failing.
export const ARCHIVE_MIRRORS: ArchiveMirror[] = [
  {
    name: "osu.direct",
    archiveUrl: (setId) => `https://osu.direct/api/d/${setId}?noVideo=1`,
    benchedUntil: 0,
    consecutiveFailures: 0,
    budget: new RollingBudget(OSU_DIRECT_DOWNLOADS_PER_HOUR, OSU_DIRECT_BYTES_PER_DAY),
  },
  {
    name: "sayobot.cn",
    archiveUrl: (setId) => `https://dl.sayobot.cn/beatmaps/download/novideo/${setId}`,
    benchedUntil: 0,
    consecutiveFailures: 0,
  },
  {
    name: "beatconnect.io",
    archiveUrl: (setId) => `https://beatconnect.io/b/${setId}`,
    benchedUntil: 0,
    consecutiveFailures: 0,
  },
];

type Warn = (message: string) => void;

// "missing" means this mirror will not have the set; "unavailable" means it may later.
type Attempt =
  | { kind: "archive"; archive: Uint8Array }
  | { kind: "rate limited" }
  | { kind: "unavailable" }
  | { kind: "missing" };

export async function downloadArchive(
  setId: number,
  userAgent: string,
  warn: Warn,
  mirrors: ArchiveMirror[] = ARCHIVE_MIRRORS,
): Promise<Uint8Array> {
  const untried = [...mirrors];
  let waits = 0;
  let transientFailures = 0;

  while (untried.length > 0 && waits <= MAX_WAITS_PER_SET && transientFailures <= MAX_TRANSIENT_FAILURES_PER_SET) {
    const now = Date.now();
    const mirror = untried.find((candidate) => restingUntil(candidate, now) <= now);
    if (!mirror) {
      if (!isWaitingForBudget(untried, now)) waits += 1;
      await waitForFirstReturn(untried, warn);
      continue;
    }

    const attempt = await tryMirror(mirror, setId, userAgent, warn);
    if (attempt.kind === "archive") return attempt.archive;
    if (attempt.kind === "missing") untried.splice(untried.indexOf(mirror), 1);
    if (attempt.kind === "unavailable") transientFailures += 1;
  }

  throw new Error("no mirror had the set, or they kept failing or rate limiting");
}

function restingUntil(mirror: ArchiveMirror, now: number): number {
  if (!mirror.budget) return mirror.benchedUntil;

  return Math.max(mirror.benchedUntil, now + mirror.budget.waitMs(now));
}

// Waiting for a budget is not a failure of the set, so it does not use up the set's waits.
function isWaitingForBudget(mirrors: ArchiveMirror[], now: number): boolean {
  const soonest = mirrors.reduce((first, mirror) => {
    if (restingUntil(mirror, now) < restingUntil(first, now)) return mirror;

    return first;
  });

  return soonest.benchedUntil <= now;
}

let announcedWaitUntil = 0;

async function waitForFirstReturn(mirrors: ArchiveMirror[], warn: Warn): Promise<void> {
  const now = Date.now();
  const returnsAt = Math.min(...mirrors.map((mirror) => restingUntil(mirror, now)));

  if (returnsAt !== announcedWaitUntil) {
    announcedWaitUntil = returnsAt;
    warn(`all mirrors are resting, waiting ${Math.ceil((returnsAt - now) / 1000)}s`);
  }

  await Bun.sleep(Math.max(0, returnsAt - now));
}

async function tryMirror(mirror: ArchiveMirror, setId: number, userAgent: string, warn: Warn): Promise<Attempt> {
  const controller = new AbortController();
  const watchdog = stallWatchdog(controller);
  if (mirror.budget) mirror.budget.reserveDownload(Date.now());

  try {
    const response = await fetch(mirror.archiveUrl(setId), { headers: { "User-Agent": userAgent }, signal: controller.signal });
    watchdog.reset();
    return await attemptFromResponse(mirror, response, warn, watchdog);
  } catch (error) {
    return markUnavailable(mirror, describeFailure(error as Error), warn);
  } finally {
    watchdog.stop();
  }
}

// Aborts a transfer that made no progress for a while, however slow the mirror is otherwise.
function stallWatchdog(controller: AbortController) {
  let timer = setTimeout(() => controller.abort(), CONNECT_AND_STALL_TIMEOUT_MS);

  return {
    reset() {
      clearTimeout(timer);
      timer = setTimeout(() => controller.abort(), CONNECT_AND_STALL_TIMEOUT_MS);
    },
    stop() {
      clearTimeout(timer);
    },
  };
}

type Watchdog = ReturnType<typeof stallWatchdog>;

function describeFailure(error: Error): string {
  if (error.name === "AbortError") return "no data received for a minute";

  return error.message;
}

async function attemptFromResponse(mirror: ArchiveMirror, response: Response, warn: Warn, watchdog: Watchdog): Promise<Attempt> {
  if (response.status === 429 || response.status === 503) {
    benchMirror(mirror, rateLimitBenchMs(response), `HTTP ${response.status}`, warn);
    return { kind: "rate limited" };
  }
  if (response.status === 401 || response.status === 403) {
    benchMirror(mirror, ACCESS_DENIED_BENCH_MS, `HTTP ${response.status}, access denied`, warn);
    return { kind: "unavailable" };
  }
  if (response.status === 404 || response.status === 410) return { kind: "missing" };
  if (!response.ok) return markUnavailable(mirror, `HTTP ${response.status}`, warn);

  const archive = await readBody(response, watchdog);
  if (!isZipArchive(archive)) return { kind: "missing" };

  mirror.consecutiveFailures = 0;
  if (mirror.budget) mirror.budget.recordBytes(archive.length, Date.now());
  return { kind: "archive", archive };
}

async function readBody(response: Response, watchdog: Watchdog): Promise<Uint8Array> {
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;

  for await (const chunk of response.body!) {
    chunks.push(chunk);
    totalBytes += chunk.length;
    watchdog.reset();
  }

  const body = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    body.set(chunk, offset);
    offset += chunk.length;
  }
  return body;
}

function markUnavailable(mirror: ArchiveMirror, reason: string, warn: Warn): Attempt {
  mirror.consecutiveFailures += 1;
  benchMirror(mirror, failureBenchMs(mirror.consecutiveFailures), reason, warn);
  return { kind: "unavailable" };
}

export function failureBenchMs(consecutiveFailures: number): number {
  return Math.min(FAILURE_BENCH_MAX_MS, FAILURE_BENCH_BASE_MS * 2 ** (consecutiveFailures - 1));
}

function rateLimitBenchMs(response: Response): number {
  return Math.min(MAX_RATE_LIMIT_BENCH_MS, retryAfterMs(response.headers.get("Retry-After")));
}

// Retry-After is either seconds or an HTTP date.
export function retryAfterMs(header: string | null): number {
  if (header === null) return DEFAULT_RATE_LIMIT_BENCH_MS;

  const seconds = Number(header);
  if (Number.isFinite(seconds)) return Math.max(0, seconds * 1000);

  const date = Date.parse(header);
  if (Number.isNaN(date)) return DEFAULT_RATE_LIMIT_BENCH_MS;

  return Math.max(0, date - Date.now());
}

// Parallel workers often hit the same limit at once; only the first extends the bench and says so.
function benchMirror(mirror: ArchiveMirror, durationMs: number, reason: string, warn: Warn): void {
  const until = Date.now() + durationMs;
  if (until <= mirror.benchedUntil) return;

  const alreadyResting = mirror.benchedUntil > Date.now();
  mirror.benchedUntil = until;
  if (!alreadyResting) warn(`${mirror.name} resting for ${Math.ceil(durationMs / 1000)}s: ${reason}`);
}

function isZipArchive(archive: Uint8Array): boolean {
  return ZIP_MAGIC.every((byte, index) => archive[index] === byte);
}

// Starts the osu.direct budget from the usage the mirror reports for this IP, so a restart does
// not forget downloads made shortly before it. Without an answer the local count starts at zero.
export async function syncOsuDirectBudget(userAgent: string, warn: Warn, mirrors: ArchiveMirror[] = ARCHIVE_MIRRORS): Promise<void> {
  const mirror = mirrors.find((candidate) => candidate.name === "osu.direct");
  if (mirror === undefined || mirror.budget === undefined) return;

  try {
    const response = await fetch(OSU_DIRECT_BUDGET_URL, { headers: { "User-Agent": userAgent }, signal: AbortSignal.timeout(CONNECT_AND_STALL_TIMEOUT_MS) });
    const report = await response.json();
    mirror.budget.seed(report.hourly.used, report.daily.usedBytes, Date.now());
  } catch (error) {
    warn(`could not read the osu.direct download budget (${(error as Error).message}); counting from zero`);
  }
}
