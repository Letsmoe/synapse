// Chooses which beatmap sets to download, from the dump index. Sets with the most easy
// difficulties come first (easy charts are what the chart model lacks); after those, sets
// with more difficulties first, because each difficulty is a training chart. Every
// difficulty of a chosen set is kept, so harder charts still add data.

import type { IndexedBeatmap } from "./dumpIndex";

export const DEFAULT_EASY_BELOW_STARS = 2.5;

export interface CandidateSet {
  setId: number;
  artist: string;
  title: string;
  creator: string;
  beatmaps: IndexedBeatmap[];
  easyCount: number;
}

export interface SelectionOptions {
  easyBelowStars: number;
  easyOnly: boolean;
  excludedSetIds: Set<number>;
}

export function selectCandidateSets(beatmaps: IndexedBeatmap[], options: SelectionOptions): CandidateSet[] {
  const candidates = groupBySet(beatmaps, options.easyBelowStars)
    .filter((candidate) => !options.excludedSetIds.has(candidate.setId))
    .filter((candidate) => candidate.easyCount > 0 || !options.easyOnly);

  return candidates.sort(compareByPriority);
}

function groupBySet(beatmaps: IndexedBeatmap[], easyBelowStars: number): CandidateSet[] {
  const bySetId = new Map<number, CandidateSet>();

  for (const beatmap of beatmaps) {
    let candidate = bySetId.get(beatmap.setId);
    if (candidate === undefined) {
      candidate = newCandidate(beatmap);
      bySetId.set(beatmap.setId, candidate);
    }

    candidate.beatmaps.push(beatmap);
    if (beatmap.starRating < easyBelowStars) candidate.easyCount += 1;
  }

  return [...bySetId.values()];
}

function newCandidate(firstBeatmap: IndexedBeatmap): CandidateSet {
  return {
    setId: firstBeatmap.setId,
    artist: firstBeatmap.artist,
    title: firstBeatmap.title,
    creator: firstBeatmap.creator,
    beatmaps: [],
    easyCount: 0,
  };
}

function compareByPriority(first: CandidateSet, second: CandidateSet): number {
  if (first.easyCount !== second.easyCount) return second.easyCount - first.easyCount;
  if (first.beatmaps.length !== second.beatmaps.length) return second.beatmaps.length - first.beatmaps.length;

  return second.setId - first.setId;
}
