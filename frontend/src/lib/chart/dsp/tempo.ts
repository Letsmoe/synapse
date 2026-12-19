const MIN_BPM = 60;
const MAX_BPM = 200;

// Log-normal tempo preference, the standard remedy for autocorrelation locking
// onto half or double the tempo a listener would tap.
const PREFERRED_BPM = 130;
const TEMPO_PRIOR_OCTAVES = 0.9;

// A candidate lag is scored together with the metrical levels above it. Only
// powers of two are summed: including the third multiple lets a lag of one and
// a half beats score well off the real beat, which reads a drum and bass track
// at two thirds of its tempo.
const COMB_LEVELS = [
  { multiple: 1, weight: 1 },
  { multiple: 2, weight: 0.5 },
  { multiple: 4, weight: 0.25 },
];
const MAX_COMB_MULTIPLE = 4;

// Metrical levels the chosen lag is compared against, how much periodicity a
// level may give up before it stops being a candidate, and the fastest pulse
// still worth reading as the beat.
const METRICAL_FACTORS = [1 / 3, 1 / 2, 2 / 3, 3 / 2, 2, 3];
const METRICAL_TOLERANCE = 0.8;
const MAX_TACTUS_BPM = 185;

// The coarse period is a whole number of frames, up to half a frame off: over
// two per cent at the fastest tempos, enough for anything that trusts it to
// drift onto the offbeat within a minute. The grid is searched this far either
// side, coarse steps first.
const TEMPO_SEARCH_FRACTION = 0.02;
const COARSE_TEMPO_STEPS = 200;
const COARSE_PHASE_STEP_FRAMES = 1;
// The fine pass covers one coarse step either side of the coarse winner, in
// steps fine enough to keep the end of a long track within a few milliseconds.
const FINE_TEMPO_STEPS = 10;
const FINE_PHASE_STEP_FRAMES = 0.125;

// A grid needs this many beats before its period and phase mean anything.
const MIN_GRID_BEATS = 8;

export interface BeatGrid {
  bpm: number;
  beatPeriodSec: number;
  firstBeatSec: number;
  beatCount: number;
  /** Beat index modulo four that carries the downbeat. */
  downbeatPhase: number;
}

/** The downbeat is left at 0 for the caller to find, since it needs the spectrogram. */
export function trackBeats(novelty: Float32Array, frameRate: number, durationSec: number): BeatGrid | null {
  const periodFrames = estimateBeatPeriod(novelty, frameRate);

  if (periodFrames <= 0 || novelty.length < periodFrames * MIN_GRID_BEATS) {
    return null;
  }

  return gridFromLine(searchGrid(novelty, periodFrames), frameRate, durationSec);
}

// ── Tempo estimation ────────────────────────────────────────────────────────

/**
 * Comb-filtered autocorrelation of the novelty curve. Summing a lag with its
 * own multiples rewards the metrical level the whole track agrees on, rather
 * than whichever single lag happens to correlate best.
 */
function estimateBeatPeriod(novelty: Float32Array, frameRate: number): number {
  const range = lagRange(novelty, frameRate);

  if (!range) {
    return 0;
  }

  const correlation = autocorrelate(novelty, range.maxLag * MAX_COMB_MULTIPLE);
  const strongest = strongestLag(correlation, range, frameRate);

  if (strongest === 0) {
    return 0;
  }

  return fastestViableLevel(correlation, strongest, range, frameRate);
}

interface LagRange {
  minLag: number;
  maxLag: number;
}

function lagRange(novelty: Float32Array, frameRate: number): LagRange | null {
  const minLag = Math.max(2, Math.round((frameRate * 60) / MAX_BPM));
  const maxLag = Math.min(novelty.length - 1, Math.round((frameRate * 60) / MIN_BPM));

  if (maxLag <= minLag) {
    return null;
  }

  return { minLag, maxLag };
}

function strongestLag(correlation: Float32Array, range: LagRange, frameRate: number): number {
  let bestLag = 0;
  let bestScore = 0;

  for (let lag = range.minLag; lag <= range.maxLag; lag++) {
    const score = combScore(correlation, lag) * tempoPrior(bpmForLag(lag, frameRate));

    if (score <= bestScore) continue;

    bestScore = score;
    bestLag = lag;
  }

  return bestLag;
}

/**
 * The strongest periodicity is usually not the pulse a chart wants. Drum and
 * bass correlates hardest at its half-time backbeat, and the beat one and a
 * half times too slow correlates nearly as well as the real one. Among the
 * metrical levels that are almost as periodic, the fastest readable pulse is
 * the one notes should be written against.
 */
function fastestViableLevel(
  correlation: Float32Array,
  strongest: number,
  range: LagRange,
  frameRate: number,
): number {
  const floorScore = combScore(correlation, strongest) * METRICAL_TOLERANCE;
  let chosen = strongest;

  for (const factor of METRICAL_FACTORS) {
    const lag = refineLag(correlation, Math.round(strongest * factor), range);

    if (lag >= chosen) continue;
    if (bpmForLag(lag, frameRate) > MAX_TACTUS_BPM) continue;
    if (combScore(correlation, lag) < floorScore) continue;

    chosen = lag;
  }

  return chosen;
}

/** Scaling an integer lag lands between two frames, so the neighbours are checked too. */
function refineLag(correlation: Float32Array, lag: number, range: LagRange): number {
  let bestLag = lag;
  let bestScore = -1;

  for (let candidate = lag - 1; candidate <= lag + 1; candidate++) {
    if (candidate < range.minLag || candidate > range.maxLag) continue;
    if (combScore(correlation, candidate) <= bestScore) continue;

    bestScore = combScore(correlation, candidate);
    bestLag = candidate;
  }

  return bestLag;
}

function bpmForLag(lag: number, frameRate: number): number {
  return (frameRate * 60) / lag;
}

function autocorrelate(values: Float32Array, maxLag: number): Float32Array {
  const correlation = new Float32Array(maxLag + 1);

  for (let lag = 1; lag <= maxLag; lag++) {
    correlation[lag] = correlationAtLag(values, lag);
  }

  return correlation;
}

function correlationAtLag(values: Float32Array, lag: number): number {
  let sum = 0;

  for (let index = 0; index + lag < values.length; index++) {
    sum += values[index] * values[index + lag];
  }

  return sum / values.length;
}

function combScore(correlation: Float32Array, lag: number): number {
  let score = 0;

  for (const level of COMB_LEVELS) {
    const index = lag * level.multiple;

    if (index >= correlation.length) break;

    score += correlation[index] * level.weight;
  }

  return score;
}

function tempoPrior(bpm: number): number {
  const octaves = Math.log2(bpm / PREFERRED_BPM) / TEMPO_PRIOR_OCTAVES;

  return Math.exp(-0.5 * octaves * octaves);
}

// ── Grid search ─────────────────────────────────────────────────────────────

/** A constant grid in frames: one beat every slope frames, one of them at intercept. */
interface GridLine {
  slope: number;
  intercept: number;
}

interface ScoredLine {
  line: GridLine;
  score: number;
}

interface GridCandidates {
  pivot: number;
  slopes: number[];
  phases: number[];
}

/**
 * The chart carries one tempo, so the grid is the constant one that lands the
 * most novelty on its beats over the whole track, found coarse then fine.
 * Tracking beats one by one and fitting a line through them instead lets the
 * tracker's whole-frame period walk it onto the offbeat, and the fit then
 * splits the difference. Phase is measured at the middle of the track, where a
 * change of period moves the grid least.
 */
function searchGrid(novelty: Float32Array, periodFrames: number): GridLine {
  const pivot = novelty.length / 2;
  const coarseStep = (periodFrames * TEMPO_SEARCH_FRACTION) / COARSE_TEMPO_STEPS;
  const coarse = bestGridIn(novelty, {
    pivot,
    slopes: stepsAround(periodFrames, coarseStep, COARSE_TEMPO_STEPS),
    phases: stepsAround(0, COARSE_PHASE_STEP_FRAMES, Math.ceil(periodFrames / 2)),
  });

  return bestGridIn(novelty, {
    pivot,
    slopes: stepsAround(coarse.slope, coarseStep / FINE_TEMPO_STEPS, FINE_TEMPO_STEPS),
    phases: stepsAround(
      coarse.intercept - pivot,
      FINE_PHASE_STEP_FRAMES,
      COARSE_PHASE_STEP_FRAMES / FINE_PHASE_STEP_FRAMES,
    ),
  });
}

function bestGridIn(novelty: Float32Array, candidates: GridCandidates): GridLine {
  let best: GridLine = { slope: candidates.slopes[0], intercept: candidates.pivot };
  let bestScore = -Infinity;

  for (const slope of candidates.slopes) {
    const scored = bestPhaseFor(novelty, slope, candidates);

    if (scored.score <= bestScore) continue;

    bestScore = scored.score;
    best = scored.line;
  }

  return best;
}

function bestPhaseFor(novelty: Float32Array, slope: number, candidates: GridCandidates): ScoredLine {
  let best: ScoredLine = { line: { slope, intercept: candidates.pivot }, score: -Infinity };

  for (const phase of candidates.phases) {
    const line = { slope, intercept: candidates.pivot + phase };
    const score = gridScore(line, novelty);

    if (score <= best.score) continue;

    best = { line, score };
  }

  return best;
}

function stepsAround(center: number, step: number, stepsEachSide: number): number[] {
  const values: number[] = [];

  for (let index = -stepsEachSide; index <= stepsEachSide; index++) {
    values.push(center + index * step);
  }

  return values;
}

/** Mean rather than total, so a faster grid gains nothing from having more beats. */
function gridScore(line: GridLine, novelty: Float32Array): number {
  const first = Math.ceil(-line.intercept / line.slope);
  const last = Math.floor((novelty.length - 1 - line.intercept) / line.slope);
  let total = 0;

  for (let index = first; index <= last; index++) {
    total += noveltyAt(novelty, line.intercept + index * line.slope);
  }

  return total / Math.max(1, last - first + 1);
}

/** Clamped, since rounding can put the first beat a hair before frame zero. */
function noveltyAt(novelty: Float32Array, frame: number): number {
  const lower = Math.min(novelty.length - 1, Math.max(0, Math.floor(frame)));
  const upper = Math.min(novelty.length - 1, lower + 1);
  const fraction = frame - lower;

  return novelty[lower] * (1 - fraction) + novelty[upper] * fraction;
}

function gridFromLine(line: GridLine, frameRate: number, durationSec: number): BeatGrid | null {
  const beatPeriodSec = line.slope / frameRate;

  if (!Number.isFinite(beatPeriodSec) || beatPeriodSec <= 0) {
    return null;
  }

  const firstBeatSec = wrapIntoFirstPeriod(line.intercept / frameRate, beatPeriodSec);

  return {
    bpm: 60 / beatPeriodSec,
    beatPeriodSec,
    firstBeatSec,
    beatCount: Math.max(0, Math.floor((durationSec - firstBeatSec) / beatPeriodSec)),
    downbeatPhase: 0,
  };
}

/** The grid is found around the middle of the track, so it is walked back to its first beat. */
function wrapIntoFirstPeriod(offsetSec: number, beatPeriodSec: number): number {
  let firstBeatSec = offsetSec % beatPeriodSec;

  if (firstBeatSec < 0) {
    firstBeatSec += beatPeriodSec;
  }

  return firstBeatSec;
}
