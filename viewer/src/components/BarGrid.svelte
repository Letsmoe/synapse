<script lang="ts">
  import type { ChartAnalysis } from "../lib/analysis/analyse";
  import { type Bar, barIndexAt, positionInBar } from "../lib/analysis/bars";
  import type { InspectedNote } from "../lib/analysis/timing";
  import type { Settings } from "../lib/api";
  import { BEATS_PER_BAR } from "../lib/chart";
  import { clockTime, percent } from "../lib/format";
  import type { Playback } from "../lib/playback.svelte";

  let { analysis, settings, playback }: { analysis: ChartAnalysis; settings: Settings; playback: Playback } = $props();
  const ROW_HEIGHT = 24;
  const MAX_RING_RADIUS = 9;
  const SIDE_MARGIN = 12;
  const LABEL_WIDTH = 48;
  const beats = Array.from({ length: BEATS_PER_BAR }, (_, index) => index);

  let list: HTMLOListElement;
  let listWidth = $state(0);
  const width = $derived(Math.max(0, listWidth - LABEL_WIDTH));
  const currentBar = $derived(barIndexAt(analysis.chart, playback.seconds));

  $effect(() => {
    const row = list.querySelector<HTMLElement>(`[data-bar="${currentBar}"]`);
    if (row) list.scrollTo({ top: row.offsetTop - list.clientHeight / 2 });
  });

  function leftOf(position: number): number {
    return SIDE_MARGIN + position * (width - 2 * SIDE_MARGIN);
  }

  function ringRadius(confidence: number): number {
    const share = (confidence - settings.filler_from) / (1 - settings.filler_from);
    return 3 + share * (MAX_RING_RADIUS - 3);
  }

  function noteLabel(inspected: InspectedNote): string {
    return `${inspected.note.kind} at ${inspected.note.startSeconds.toFixed(2)} s, ${percent(inspected.confidence)} sure`;
  }

  function seekToBar(bar: Bar): void {
    playback.seek(bar.startSeconds);
  }
</script>

<div class="flex min-h-0 flex-1 flex-col gap-2">
  <p class="text-quiet">
    One row per bar. Dots are notes; rings are moments the model considered, larger when surer. A steady rhythm lines up in columns.
  </p>
  <div class="flex text-xs text-quiet" style:margin-left="{LABEL_WIDTH + SIDE_MARGIN}px" style:width="{width - 2 * SIDE_MARGIN}px">
    {#each beats as beat (beat)}
      <span class="flex-1">{beat + 1}</span>
    {/each}
  </div>
  <ol bind:this={list} bind:clientWidth={listWidth} class="relative min-h-0 flex-1 overflow-y-auto rounded bg-panel max-xl:max-h-[70vh]">
    {#each analysis.bars as bar (bar.index)}
      <li data-bar={bar.index}>
        <button class={["flex w-full items-center hover:bg-raised", bar.index === currentBar && "bg-raised"]} onclick={() => seekToBar(bar)}>
          <span class="w-12 shrink-0 text-xs text-quiet tabular-nums">{clockTime(bar.startSeconds)}</span>
          <span class="min-w-0 flex-1">
            <svg {width} height={ROW_HEIGHT} class="block" role="img" aria-label="{bar.notes.length} notes">
              {#each beats as beat (beat)}
                <line x1={leftOf(beat / BEATS_PER_BAR)} x2={leftOf(beat / BEATS_PER_BAR)} y1="0" y2={ROW_HEIGHT} class="stroke-line" />
              {/each}
              {#each bar.peaks as peak (peak.seconds)}
                <circle
                  cx={leftOf(positionInBar(analysis.chart, bar, peak.seconds))}
                  cy={ROW_HEIGHT / 2}
                  r={ringRadius(peak.confidence)}
                  class="fill-none stroke-quiet/60"
                />
              {/each}
              {#each bar.notes as inspected, index (index)}
                <circle
                  cx={leftOf(positionInBar(analysis.chart, bar, inspected.note.startSeconds))}
                  cy={ROW_HEIGHT / 2}
                  r="4.5"
                  class={["stroke-2", inspected.onBeat && "fill-accent stroke-accent", !inspected.onBeat && "fill-off-beat stroke-off-beat", inspected.filler && "fill-panel!"]}
                >
                  <title>{noteLabel(inspected)}</title>
                </circle>
              {/each}
            </svg>
          </span>
        </button>
      </li>
    {/each}
  </ol>
</div>
