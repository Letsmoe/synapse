// Star rating of an osu!standard beatmap, computed locally with rosu-pp (the osu! difficulty
// algorithm compiled to wasm) so ratings do not depend on any mirror.

import { Beatmap, Difficulty } from "rosu-pp-js";

export function calculateStarRating(osuFileText: string): number {
  const beatmap = new Beatmap(osuFileText);
  const difficulty = new Difficulty();

  try {
    if (beatmap.nObjects === 0) throw new Error("the beatmap has no hit objects");

    return difficulty.calculate(beatmap).stars;
  } finally {
    difficulty.free();
    beatmap.free();
  }
}
