<script lang="ts">
  import { type Shape, SHAPE_KINDS, type ShapeKind } from "../lib/analysis/shapes";
  import { clockTime } from "../lib/format";
  import type { Playback } from "../lib/playback.svelte";

  let { shapes, playback }: { shapes: Shape[]; playback: Playback } = $props();
  const LEAD_IN_SECONDS = 1;
  let shownKind = $state<ShapeKind | "all">("all");

  const shown = $derived(shapes.filter((shape) => shownKind === "all" || shape.kind === shownKind));

  function countOf(kind: ShapeKind): number {
    return shapes.filter((shape) => shape.kind === kind).length;
  }

  function filterClass(kind: ShapeKind | "all"): string {
    if (kind === shownKind) {
      return "rounded-full border border-accent bg-raised px-2.5 py-1";
    }
    return "rounded-full border border-line px-2.5 py-1 text-quiet hover:text-ink";
  }

  function isCurrent(shape: Shape): boolean {
    return playback.seconds >= shape.startSeconds && playback.seconds <= shape.endSeconds;
  }

  function showShape(shape: Shape): void {
    playback.seek(shape.startSeconds - LEAD_IN_SECONDS);
  }
</script>

<div class="flex min-h-0 flex-1 flex-col gap-2">
  <p class="text-quiet">Evenly timed runs by the shape they draw, and page pairs that mirror each other. Uneven runs draw no clean shape.</p>
  <div class="flex flex-wrap gap-1.5" role="group" aria-label="Shape to show">
    <button class={filterClass("all")} aria-pressed={shownKind === "all"} onclick={() => (shownKind = "all")}>all {shapes.length}</button>
    {#each SHAPE_KINDS as kind (kind)}
      <button class={filterClass(kind)} aria-pressed={shownKind === kind} onclick={() => (shownKind = kind)}>{kind} {countOf(kind)}</button>
    {/each}
  </div>
  <ul class="min-h-0 flex-1 overflow-y-auto rounded bg-panel max-xl:max-h-[70vh]">
    {#each shown as shape, index (index)}
      <li>
        <button class={["flex w-full gap-3 px-3 py-1.5 text-left hover:bg-raised", isCurrent(shape) && "bg-raised"]} onclick={() => showShape(shape)}>
          <span class="w-10 text-quiet tabular-nums">{clockTime(shape.startSeconds)}</span>
          <span class="flex-1">{shape.kind}</span>
          <span class="text-quiet tabular-nums">{shape.noteCount} notes</span>
        </button>
      </li>
    {:else}
      <li class="px-3 py-4 text-quiet">None in this chart.</li>
    {/each}
  </ul>
</div>
