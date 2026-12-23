// Turns a downloaded .osz archive into the dataset layout:
//   <setDir>/audio.<ext>             the song
//   <setDir>/<beatmapId>.osu         each difficulty's original chart
//   <setDir>/set.json                metadata; written last, so its presence marks a finished set
//
// Archives are untrusted: entries are only ever streamed to memory with `unzip -p`,
// never extracted by their own path.

import { join, extname } from "node:path";
import { OsuMode, parseOsuBeatmap, type OsuBeatmap } from "./osuBeatmap";
import type { IndexedBeatmap } from "./dumpIndex";
import type { CandidateSet } from "./setSelection";
import { calculateStarRating } from "./starRating";

export const SET_MANIFEST_FILE = "set.json";
const STAR_RATING_SOURCE = "rosu-pp-js";

export interface ConvertedDifficulty {
  beatmapId: number;
  version: string;
  starRating: number;
  noteCount: number;
}

export interface ParsedDifficultyFile {
  beatmap: OsuBeatmap;
  text: string;
}

// The dump carries no popularity data, so those manifest fields are null; training must use
// --min-favourites 0 for sets collected this way.
export async function extractBeatmapSet(
  candidateSet: CandidateSet,
  archivePath: string,
  setDir: string,
  dumpDate: string,
): Promise<ConvertedDifficulty[]> {
  const entries = await listArchiveEntries(archivePath);
  const parsedFiles = await readStandardBeatmaps(archivePath, entries);
  if (parsedFiles.length === 0) throw new Error("no osu!standard difficulties in the archive");

  const listedFiles = listedDifficulties(candidateSet, parsedFiles);
  if (listedFiles.length === 0) throw new Error("none of its difficulties is listed in the dump");

  const audioFile = await extractAudio(archivePath, entries, listedFiles[0].parsedFile.beatmap.audioFilename, setDir);
  const difficulties: ConvertedDifficulty[] = [];

  for (const { parsedFile, indexedBeatmap } of listedFiles) {
    difficulties.push(await writeDifficulty(parsedFile, indexedBeatmap, setDir));
  }

  await Bun.write(join(setDir, SET_MANIFEST_FILE), JSON.stringify(setManifest(candidateSet, audioFile, difficulties, dumpDate), null, 2));
  return difficulties;
}

function setManifest(candidateSet: CandidateSet, audioFile: string, difficulties: ConvertedDifficulty[], dumpDate: string) {
  return {
    setId: candidateSet.setId,
    title: candidateSet.title,
    artist: candidateSet.artist,
    creator: candidateSet.creator,
    status: null,
    favouriteCount: null,
    playCount: null,
    userRating: null,
    genre: null,
    language: null,
    audioFile,
    difficulties,
    starRatingSource: STAR_RATING_SOURCE,
    dumpDate,
  };
}

async function readStandardBeatmaps(archivePath: string, entries: string[]): Promise<ParsedDifficultyFile[]> {
  const parsedFiles: ParsedDifficultyFile[] = [];

  for (const entry of entries.filter((name) => name.toLowerCase().endsWith(".osu"))) {
    const text = new TextDecoder().decode(await readArchiveEntry(archivePath, entry));
    const beatmap = parseOsuBeatmap(text);
    if (beatmap.mode === OsuMode.Standard) parsedFiles.push({ beatmap, text });
  }

  return parsedFiles;
}

interface ListedDifficulty {
  parsedFile: ParsedDifficultyFile;
  indexedBeatmap: IndexedBeatmap;
}

// Archives can hold difficulties the dump does not list, such as a "hitsound"
// helper a mapper keeps for copying hitsounds; they are skipped.
export function listedDifficulties(candidateSet: CandidateSet, parsedFiles: ParsedDifficultyFile[]): ListedDifficulty[] {
  const listed: ListedDifficulty[] = [];

  for (const parsedFile of parsedFiles) {
    const indexedBeatmap = findIndexedBeatmap(candidateSet, parsedFile.beatmap);
    if (indexedBeatmap) listed.push({ parsedFile, indexedBeatmap });
  }

  return listed;
}

async function writeDifficulty(
  parsedFile: ParsedDifficultyFile,
  indexedBeatmap: IndexedBeatmap,
  setDir: string,
): Promise<ConvertedDifficulty> {
  const fileStem = String(indexedBeatmap.beatmapId);
  const difficulty: ConvertedDifficulty = {
    beatmapId: indexedBeatmap.beatmapId,
    version: parsedFile.beatmap.version,
    starRating: starRatingOf(parsedFile, indexedBeatmap),
    noteCount: parsedFile.beatmap.hitObjects.length,
  };

  await Bun.write(join(setDir, `${fileStem}.osu`), parsedFile.text);
  return difficulty;
}

// The archive's file is the one saved, so it is rated itself; the dump's rating covers a file
// rosu-pp cannot read.
function starRatingOf(parsedFile: ParsedDifficultyFile, indexedBeatmap: IndexedBeatmap): number {
  try {
    return calculateStarRating(parsedFile.text);
  } catch {
    return indexedBeatmap.starRating;
  }
}

// Old .osu files have no BeatmapID, so fall back to the difficulty name.
function findIndexedBeatmap(candidateSet: CandidateSet, beatmap: OsuBeatmap): IndexedBeatmap | undefined {
  const byId = candidateSet.beatmaps.find((candidate) => candidate.beatmapId === beatmap.beatmapId);
  if (byId) return byId;

  return candidateSet.beatmaps.find((candidate) => candidate.version === beatmap.version);
}

async function extractAudio(archivePath: string, entries: string[], audioFilename: string, setDir: string): Promise<string> {
  const wantedName = audioFilename.toLowerCase();
  const audioEntry = entries.find((entry) => entry.toLowerCase() === wantedName);
  if (!audioEntry) throw new Error(`audio file "${audioFilename}" missing from archive`);

  const extension = extname(audioEntry).toLowerCase().replace(/[^.a-z0-9]/g, "");
  const audioFile = `audio${extension}`;
  await Bun.write(join(setDir, audioFile), await readArchiveEntry(archivePath, audioEntry));
  return audioFile;
}

async function listArchiveEntries(archivePath: string): Promise<string[]> {
  const listing = await runUnzip(["-Z1", archivePath]);

  return new TextDecoder().decode(listing).split("\n").filter((line) => line !== "" && !line.endsWith("/"));
}

async function readArchiveEntry(archivePath: string, entry: string): Promise<Uint8Array> {
  return runUnzip(["-p", archivePath, escapeUnzipPattern(entry)]);
}

// unzip treats *, ? and [ as wildcards in member names.
function escapeUnzipPattern(name: string): string {
  return name.replace(/[*?[]/g, (character) => `[${character}]`);
}

async function runUnzip(args: string[]): Promise<Uint8Array> {
  const unzipProcess = Bun.spawn(["unzip", ...args], { stdout: "pipe", stderr: "pipe" });
  const output = new Uint8Array(await new Response(unzipProcess.stdout).arrayBuffer());
  const exitCode = await unzipProcess.exited;
  if (exitCode !== 0) throw new Error(`unzip ${args[0]} failed with exit code ${exitCode}`);

  return output;
}
