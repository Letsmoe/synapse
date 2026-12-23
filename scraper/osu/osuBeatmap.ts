// Parser for the osu! .osu text format (v14 and older), reduced to what chart conversion needs.
// Format reference: https://osu.ppy.sh/wiki/en/Client/File_formats/osu_%28file_format%29

export enum OsuMode {
  Standard = 0,
  Taiko = 1,
  Catch = 2,
  Mania = 3,
}

export const OSU_MODE_BY_NAME: Record<string, OsuMode> = {
  osu: OsuMode.Standard,
  taiko: OsuMode.Taiko,
  catch: OsuMode.Catch,
  mania: OsuMode.Mania,
};

export enum OsuHitObjectKind {
  Circle = "circle",
  Slider = "slider",
  Spinner = "spinner",
  ManiaHold = "maniaHold",
}

export interface OsuTimingPoint {
  timeMs: number;
  beatLength: number;
  uninherited: boolean;
}

export interface OsuHitObject {
  kind: OsuHitObjectKind;
  x: number;
  y: number;
  timeMs: number;
  endTimeMs: number;
}

export interface OsuBeatmapHeader {
  mode: OsuMode;
  audioFilename: string;
  title: string;
  artist: string;
  creator: string;
  version: string;
  beatmapId: number;
  beatmapSetId: number;
}

export interface OsuBeatmap extends OsuBeatmapHeader {
  overallDifficulty: number;
  sliderMultiplier: number;
  timingPoints: OsuTimingPoint[];
  hitObjects: OsuHitObject[];
}

const TYPE_BIT_CIRCLE = 1;
const TYPE_BIT_SLIDER = 2;
const TYPE_BIT_SPINNER = 8;
const TYPE_BIT_MANIA_HOLD = 128;
const SLIDER_BASE_VELOCITY = 100;

type SectionLines = Map<string, string[]>;

export function parseOsuBeatmap(text: string): OsuBeatmap {
  const sections = splitSections(text);
  const difficulty = parseKeyValues(sections.get("Difficulty"), ":");
  const timingPoints = parseTimingPoints(sections.get("TimingPoints"));
  const sliderMultiplier = numberOr(difficulty.get("SliderMultiplier"), 1.4);

  return {
    ...headerFromSections(sections),
    overallDifficulty: numberOr(difficulty.get("OverallDifficulty"), 5),
    sliderMultiplier,
    timingPoints,
    hitObjects: parseHitObjects(sections.get("HitObjects"), timingPoints, sliderMultiplier),
  };
}

// Reads only the General and Metadata sections, so indexing a whole dump never parses hit objects.
export function parseOsuBeatmapHeader(text: string): OsuBeatmapHeader {
  return headerFromSections(splitSections(textBeforeEvents(text)));
}

function textBeforeEvents(text: string): string {
  const endings = ["[Events]", "[TimingPoints]", "[HitObjects]"].map((marker) => text.indexOf(marker));
  const found = endings.filter((index) => index >= 0);
  if (found.length === 0) return text;

  return text.slice(0, Math.min(...found));
}

function headerFromSections(sections: SectionLines): OsuBeatmapHeader {
  const general = parseKeyValues(sections.get("General"), ":");
  const metadata = parseKeyValues(sections.get("Metadata"), ":");

  return {
    mode: numberOr(general.get("Mode"), OsuMode.Standard),
    audioFilename: stringOr(general.get("AudioFilename")),
    title: stringOr(metadata.get("Title")),
    artist: stringOr(metadata.get("Artist")),
    creator: stringOr(metadata.get("Creator")),
    version: stringOr(metadata.get("Version")),
    beatmapId: numberOr(metadata.get("BeatmapID"), 0),
    beatmapSetId: numberOr(metadata.get("BeatmapSetID"), 0),
  };
}

function splitSections(text: string): SectionLines {
  const sections: SectionLines = new Map();
  let currentLines: string[] = [];

  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim();
    const header = line.match(/^\[(\w+)\]$/);

    if (header) {
      currentLines = [];
      sections.set(header[1], currentLines);
      continue;
    }

    if (line !== "" && !line.startsWith("//")) currentLines.push(line);
  }

  return sections;
}

function parseKeyValues(lines: string[] = [], separator: string): Map<string, string> {
  const values = new Map<string, string>();

  for (const line of lines) {
    const separatorIndex = line.indexOf(separator);
    if (separatorIndex < 0) continue;

    values.set(line.slice(0, separatorIndex).trim(), line.slice(separatorIndex + 1).trim());
  }

  return values;
}

function stringOr(value: string | undefined): string {
  if (value === undefined) return "";

  return value;
}

function numberOr(value: string | undefined, fallback: number): number {
  const parsed = Number(value);
  if (value === undefined || value === "" || !Number.isFinite(parsed)) return fallback;

  return parsed;
}

function parseTimingPoints(lines: string[] = []): OsuTimingPoint[] {
  const points: OsuTimingPoint[] = [];

  for (const line of lines) {
    const fields = line.split(",");
    if (fields.length < 2) continue;

    points.push({
      timeMs: Number(fields[0]),
      beatLength: Number(fields[1]),
      // Files older than v6 have no uninherited column; every point there is uninherited.
      uninherited: fields.length < 7 || fields[6] === "1",
    });
  }

  return points.sort((first, second) => first.timeMs - second.timeMs);
}

function parseHitObjects(
  lines: string[] = [],
  timingPoints: OsuTimingPoint[],
  sliderMultiplier: number,
): OsuHitObject[] {
  const hitObjects: OsuHitObject[] = [];

  for (const line of lines) {
    const hitObject = parseHitObject(line.split(","), timingPoints, sliderMultiplier);
    if (hitObject) hitObjects.push(hitObject);
  }

  return hitObjects.sort((first, second) => first.timeMs - second.timeMs);
}

function parseHitObject(
  fields: string[],
  timingPoints: OsuTimingPoint[],
  sliderMultiplier: number,
): OsuHitObject | null {
  if (fields.length < 4) return null;

  const position = { x: Number(fields[0]), y: Number(fields[1]), timeMs: Number(fields[2]) };
  const typeBits = Number(fields[3]);

  if (typeBits & TYPE_BIT_CIRCLE) {
    return { kind: OsuHitObjectKind.Circle, ...position, endTimeMs: position.timeMs };
  }

  if (typeBits & TYPE_BIT_SLIDER) {
    const slides = numberOr(fields[6], 1);
    const lengthPixels = numberOr(fields[7], 0);
    const durationMs = sliderDurationMs(position.timeMs, slides, lengthPixels, timingPoints, sliderMultiplier);
    return { kind: OsuHitObjectKind.Slider, ...position, endTimeMs: position.timeMs + durationMs };
  }

  if (typeBits & TYPE_BIT_SPINNER) {
    return { kind: OsuHitObjectKind.Spinner, ...position, endTimeMs: numberOr(fields[5], position.timeMs) };
  }

  if (typeBits & TYPE_BIT_MANIA_HOLD) {
    const endTimeMs = numberOr(stringOr(fields[5]).split(":")[0], position.timeMs);
    return { kind: OsuHitObjectKind.ManiaHold, ...position, endTimeMs };
  }

  return null;
}

export function sliderDurationMs(
  timeMs: number,
  slides: number,
  lengthPixels: number,
  timingPoints: OsuTimingPoint[],
  sliderMultiplier: number,
): number {
  const timing = activeTimingAt(timeMs, timingPoints);
  const pixelsPerBeat = sliderMultiplier * SLIDER_BASE_VELOCITY * timing.sliderVelocity;

  return (lengthPixels / pixelsPerBeat) * timing.beatLengthMs * slides;
}

interface ActiveTiming {
  beatLengthMs: number;
  sliderVelocity: number;
}

// Inherited points store slider velocity as a negative inverse percentage (-50 = 2x).
// An uninherited point resets the velocity to 1x.
export function activeTimingAt(timeMs: number, timingPoints: OsuTimingPoint[]): ActiveTiming {
  const firstUninherited = timingPoints.find((point) => point.uninherited);
  const active: ActiveTiming = { beatLengthMs: 500, sliderVelocity: 1 };
  if (firstUninherited) active.beatLengthMs = firstUninherited.beatLength;

  for (const point of timingPoints) {
    if (point.timeMs > timeMs) break;

    applyTimingPoint(active, point);
  }

  return active;
}

function applyTimingPoint(active: ActiveTiming, point: OsuTimingPoint): void {
  if (point.uninherited) {
    active.beatLengthMs = point.beatLength;
    active.sliderVelocity = 1;
    return;
  }

  if (point.beatLength < 0) active.sliderVelocity = -100 / point.beatLength;
}
