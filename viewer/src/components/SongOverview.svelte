<script lang="ts">
  import type { ChartAnalysis } from "../lib/analysis/analyse";
  import { barSeconds, type Bar } from "../lib/analysis/bars";
  import { COLORS, prepareCanvas } from "../lib/canvas";
  import { clockTime } from "../lib/format";
  import type { Playback } from "../lib/playback.svelte";

  let { analysis, playback }: { analysis: ChartAnalysis; playback: Playback } = $props();
  const HEIGHT = 44;
  const KEYBOARD_STEP_SECONDS = 5;
  let canvas: HTMLCanvasElement;
  let width = $state(0);

  const lengthSeconds = $derived(analysis.chart.lengthSeconds);
  const mostNotes = $derived(Math.max(1, ...analysis.bars.map((bar) => bar.notes.length)));

  $effect(() => {
    const context = prepareCanvas(canvas, width, HEIGHT);
    analysis.bars.forEach((bar) => drawBar(context, bar));
  });

  function drawBar(context: CanvasRenderingContext2D, bar: Bar): void {
    const left = (bar.startSeconds / lengthSeconds) * width;
    const barWidth = Math.max(1, (barSeconds(analysis.chart) / lengthSeconds) * width - 1);
    const offBeatCount = bar.notes.filter((inspected) => !inspected.onBeat).length;
    const fullHeight = (bar.notes.length / mostNotes) * HEIGHT;
    const offBeatHeight = (offBeatCount / mostNotes) * HEIGHT;
    context.fillStyle = COLORS.onBeat;
    context.fillRect(left, HEIGHT - fullHeight, barWidth, fullHeight - offBeatHeight);
    context.fillStyle = COLORS.offBeat;
    context.fillRect(left, HEIGHT - offBeatHeight, barWidth, offBeatHeight);
  }

  function seekTo(event: PointerEvent): void {
    if (event.buttons !== 1) {
      return;
    }
    const bounds = canvas.getBoundingClientRect();
    playback.seek(((event.clientX - bounds.left) / bounds.width) * lengthSeconds);
  }

  function seekByKey(event: KeyboardEvent): void {
    if (event.key === "ArrowLeft") playback.seek(playback.seconds - KEYBOARD_STEP_SECONDS);
    if (event.key === "ArrowRight") playback.seek(playback.seconds + KEYBOARD_STEP_SECONDS);
  }
</script>

<div
  class="relative cursor-pointer touch-none rounded bg-panel"
  bind:clientWidth={width}
  role="slider"
  tabindex="0"
  aria-label="Position in the song"
  aria-valuemin={0}
  aria-valuemax={Math.round(lengthSeconds)}
  aria-valuenow={Math.round(playback.seconds)}
  aria-valuetext={clockTime(playback.seconds)}
  onpointerdown={seekTo}
  onpointermove={seekTo}
  onkeydown={seekByKey}
>
  <canvas bind:this={canvas} class="block w-full" style:height="{HEIGHT}px"></canvas>
  <span class="pointer-events-none absolute inset-y-0 w-0.5 bg-ink" style:left="{(playback.seconds / lengthSeconds) * 100}%"></span>
</div>
