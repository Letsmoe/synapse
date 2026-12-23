<script lang="ts">
  import { prepareCanvas } from "../lib/canvas";
  import type { Chart } from "../lib/chart";
  import type { Playback } from "../lib/playback.svelte";
  import { drawPlayfield } from "../lib/playfieldDrawing";

  let { title, chart, playback }: { title: string; chart: Chart; playback: Playback } = $props();
  let canvas: HTMLCanvasElement;
  let width = $state(0);
  let height = $state(0);

  $effect(() => {
    const context = prepareCanvas(canvas, width, height);
    drawPlayfield(context, width, height, chart, playback.seconds);
  });
</script>

<figure class="flex min-w-0 flex-1 flex-col gap-1.5">
  <figcaption class="flex justify-between gap-3 text-quiet">
    <span class="truncate text-ink">{title}</span>
    <span class="shrink-0 tabular-nums">{chart.notes.length} notes</span>
  </figcaption>
  <div class="relative aspect-video max-h-[52vh] w-full overflow-hidden rounded-lg bg-panel" bind:clientWidth={width} bind:clientHeight={height}>
    <canvas bind:this={canvas} class="absolute inset-0 size-full"></canvas>
  </div>
</figure>
