<script lang="ts">
  import type { ChartAnalysis } from "../lib/analysis/analyse";
  import { barSeconds } from "../lib/analysis/bars";
  import type { InspectedNote } from "../lib/analysis/timing";
  import type { Settings } from "../lib/api";
  import { COLORS, prepareCanvas } from "../lib/canvas";
  import { clockTime, percent } from "../lib/format";
  import type { Playback } from "../lib/playback.svelte";
  import { FRAMES_PER_IMAGE } from "../lib/spectrogram";

  interface Properties {
    analysis: ChartAnalysis;
    settings: Settings;
    spectrogram: ImageBitmap[];
    playback: Playback;
  }

  let { analysis, settings, spectrogram, playback }: Properties = $props();
  const SPANS_SECONDS = [10, 20, 40, 80];
  const SOUND = { top: 0, height: 90 };
  const NOTES = { top: 98, height: 150 };
  const CONFIDENCE = { top: 256, height: 70 };
  const HEIGHT = 344;
  const LABEL_TOP = 340;
  const NOTE_RADIUS = 5;
  const HOVER_REACH = 14;
  // The playhead stays this far into the view.
  const PLAYHEAD_SHARE = 0.3;

  let canvas: HTMLCanvasElement;
  let width = $state(0);
  let spanSeconds = $state(20);
  let hovered = $state<InspectedNote>();

  const startSeconds = $derived(playback.seconds - spanSeconds * PLAYHEAD_SHARE);
  const visibleNotes = $derived(analysis.notes.filter(({ note }) => note.startSeconds >= startSeconds && note.startSeconds <= startSeconds + spanSeconds));

  $effect(() => {
    const context = prepareCanvas(canvas, width, HEIGHT);
    drawSound(context);
    drawBarLines(context);
    drawConfidence(context);
    visibleNotes.forEach((inspected) => drawNote(context, inspected));
    context.fillStyle = COLORS.ink;
    context.fillRect(leftOf(playback.seconds) - 1, 0, 2, CONFIDENCE.top + CONFIDENCE.height);
  });

  function leftOf(seconds: number): number {
    return ((seconds - startSeconds) / spanSeconds) * width;
  }

  function topOf(x: number): number {
    return NOTES.top + NOTE_RADIUS + x * (NOTES.height - 2 * NOTE_RADIUS);
  }

  function drawSound(context: CanvasRenderingContext2D): void {
    const imageSeconds = FRAMES_PER_IMAGE / settings.frames_per_second;
    spectrogram.forEach((image, index) => {
      const imageWidth = (image.width / settings.frames_per_second / spanSeconds) * width;
      context.drawImage(image, leftOf(index * imageSeconds), SOUND.top, imageWidth, SOUND.height);
    });
  }

  function drawBarLines(context: CanvasRenderingContext2D): void {
    context.fillStyle = COLORS.panel;
    context.fillRect(0, NOTES.top, width, NOTES.height);
    context.fillRect(0, CONFIDENCE.top, width, CONFIDENCE.height);
    context.font = "11px system-ui";
    const labelEvery = Math.ceil(spanSeconds / 20) * 2;

    for (const bar of analysis.bars) {
      if (bar.startSeconds < startSeconds - barSeconds(analysis.chart) || bar.startSeconds > startSeconds + spanSeconds) continue;
      context.fillStyle = COLORS.line;
      context.fillRect(leftOf(bar.startSeconds), NOTES.top, 1, HEIGHT - NOTES.top);
      context.fillStyle = COLORS.quiet;
      if (bar.index % labelEvery === 0) context.fillText(clockTime(bar.startSeconds), leftOf(bar.startSeconds) + 4, LABEL_TOP);
    }
  }

  function drawConfidence(context: CanvasRenderingContext2D): void {
    const firstFrame = Math.max(0, Math.floor(startSeconds * settings.frames_per_second));
    const lastFrame = Math.min(analysis.confidence.length, Math.ceil((startSeconds + spanSeconds) * settings.frames_per_second));
    context.strokeStyle = COLORS.confidence;
    context.lineWidth = 1;
    context.beginPath();
    for (let frame = firstFrame; frame < lastFrame; frame++) {
      context.lineTo(leftOf(frame / settings.frames_per_second), confidenceTop(analysis.confidence[frame]));
    }
    context.stroke();
    drawThreshold(context);
  }

  function drawThreshold(context: CanvasRenderingContext2D): void {
    context.strokeStyle = COLORS.ink;
    context.setLineDash([4, 4]);
    context.beginPath();
    context.moveTo(0, confidenceTop(settings.confident_from));
    context.lineTo(width, confidenceTop(settings.confident_from));
    context.stroke();
    context.setLineDash([]);
  }

  function confidenceTop(confidence: number): number {
    return CONFIDENCE.top + CONFIDENCE.height * (1 - confidence);
  }

  function noteColor(inspected: InspectedNote): string {
    if (inspected.onBeat) {
      return COLORS.onBeat;
    }
    return COLORS.offBeat;
  }

  function drawNote(context: CanvasRenderingContext2D, inspected: InspectedNote): void {
    const { note } = inspected;
    context.fillStyle = noteColor(inspected);
    context.strokeStyle = noteColor(inspected);
    context.lineWidth = 2;
    context.beginPath();
    note.points.forEach((point) => context.lineTo(leftOf(point.seconds), topOf(point.x)));
    context.stroke();

    context.beginPath();
    context.arc(leftOf(note.startSeconds), topOf(note.x), NOTE_RADIUS, 0, Math.PI * 2);
    if (inspected.filler) context.fillStyle = COLORS.panel;
    context.fill();
    context.stroke();
  }

  function hover(event: PointerEvent): void {
    const bounds = canvas.getBoundingClientRect();
    const distanceTo = ({ note }: InspectedNote) =>
      Math.hypot(leftOf(note.startSeconds) - (event.clientX - bounds.left), topOf(note.x) - (event.clientY - bounds.top));
    const nearest = visibleNotes.filter((inspected) => distanceTo(inspected) < HOVER_REACH);
    nearest.sort((first, second) => distanceTo(first) - distanceTo(second));
    hovered = nearest[0];
  }

  function seekTo(event: MouseEvent): void {
    const bounds = canvas.getBoundingClientRect();
    playback.seek(startSeconds + ((event.clientX - bounds.left) / width) * spanSeconds);
  }

  function describeTiming(inspected: InspectedNote): string {
    if (inspected.onBeat) {
      return "on the beat";
    }
    return `${Math.round(inspected.offsetSeconds * 1000)} ms off the beat`;
  }
</script>

<section class="flex flex-col gap-2" aria-label="Timeline">
  <header class="flex flex-wrap items-center gap-x-5 gap-y-1 text-quiet">
    <h2 class="font-medium text-ink">Timeline</h2>
    <span class="flex items-center gap-1.5"><i class="size-2.5 rounded-full bg-accent"></i>on the beat</span>
    <span class="flex items-center gap-1.5"><i class="size-2.5 rounded-full bg-off-beat"></i>off the beat</span>
    <span class="flex items-center gap-1.5"><i class="size-2.5 rounded-full border-2 border-quiet"></i>hollow: filler</span>
    <label class="ml-auto flex items-center gap-2">
      Show
      <select class="rounded border border-line bg-raised px-2 py-1 text-ink" bind:value={spanSeconds}>
        {#each SPANS_SECONDS as seconds (seconds)}
          <option value={seconds}>{seconds} s</option>
        {/each}
      </select>
    </label>
  </header>

  <div class="flex gap-2">
    <div class="relative w-16 shrink-0 text-xs text-quiet" aria-hidden="true">
      <span class="absolute" style:top="{SOUND.top}px">Sound</span>
      <span class="absolute" style:top="{NOTES.top}px">Left</span>
      <span class="absolute" style:top="{NOTES.top + NOTES.height - 16}px">Right</span>
      <span class="absolute" style:top="{CONFIDENCE.top}px">Model confidence</span>
    </div>
    <div class="relative min-w-0 flex-1 overflow-hidden" bind:clientWidth={width}>
      <canvas
        bind:this={canvas}
        class="block w-full cursor-pointer"
        style:height="{HEIGHT}px"
        onpointermove={hover}
        onpointerleave={() => (hovered = undefined)}
        onclick={seekTo}
      ></canvas>
      {#if hovered}
        <div
          class="pointer-events-none absolute z-10 -translate-x-1/2 rounded-md border border-line bg-raised px-2.5 py-1.5 text-xs whitespace-nowrap shadow-lg"
          style:left="{Math.min(width - 90, Math.max(90, leftOf(hovered.note.startSeconds)))}px"
          style:top="{topOf(hovered.note.x) - 56}px"
        >
          <span class="block font-medium">{hovered.note.kind} at {hovered.note.startSeconds.toFixed(2)} s</span>
          <span class="text-quiet">{describeTiming(hovered)} · {percent(hovered.confidence)} sure</span>
        </div>
      {/if}
    </div>
  </div>
</section>
