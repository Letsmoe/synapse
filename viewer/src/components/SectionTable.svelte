<script lang="ts">
  import { BARS_PER_SECTION, type Section } from "../lib/analysis/sections";
  import { clockTime, percent } from "../lib/format";
  import type { Playback } from "../lib/playback.svelte";

  let { sections, playback }: { sections: Section[]; playback: Playback } = $props();

  function isCurrent(section: Section): boolean {
    return playback.seconds >= section.startSeconds && playback.seconds < section.endSeconds;
  }

  function repeatText(section: Section): string {
    if (section.repeat === null) {
      return "–";
    }
    return percent(section.repeat);
  }
</script>

<div class="flex min-h-0 flex-1 flex-col gap-2">
  <p class="text-quiet">
    Every {BARS_PER_SECTION} bars. Filler are notes the model was unsure of; repeats is how much of a bar's rhythm returns two bars later.
  </p>
  <div class="min-h-0 flex-1 overflow-auto rounded bg-panel max-xl:max-h-[70vh]">
    <table class="w-full text-right tabular-nums">
      <thead class="sticky top-0 bg-panel text-xs text-quiet">
        <tr class="*:px-2 *:py-2 *:font-medium">
          <th class="text-left">From</th>
          <th>Notes</th>
          <th>Off beat</th>
          <th>Filler</th>
          <th>Repeats</th>
          <th class="text-left">Problems</th>
        </tr>
      </thead>
      <tbody>
        {#each sections as section (section.startSeconds)}
          <tr class={["border-t border-line *:px-2 *:py-1.5", isCurrent(section) && "bg-raised"]}>
            <td class="text-left">
              <button class="text-ink underline decoration-quiet/50 underline-offset-2 hover:decoration-ink" onclick={() => playback.seek(section.startSeconds)}>
                {clockTime(section.startSeconds)}
              </button>
            </td>
            <td>{section.noteCount}</td>
            <td>{percent(section.offBeatShare)}</td>
            <td>{percent(section.fillerShare)}</td>
            <td>{repeatText(section)}</td>
            <td class="text-left">
              <span class="flex flex-wrap gap-1">
                {#each section.problems as problem (problem)}
                  <span class="rounded border border-off-beat/70 px-1.5 text-xs whitespace-nowrap">⚠&#xFE0E; {problem}</span>
                {/each}
              </span>
            </td>
          </tr>
        {/each}
      </tbody>
    </table>
  </div>
</div>
