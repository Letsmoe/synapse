<script lang="ts">
  import type { Song } from "../lib/api";
  import { clockTime } from "../lib/format";

  interface Properties {
    songs: Song[];
    selectedId: string | null;
    problem: string;
    uploading: boolean;
    onselect: (song: Song) => void;
    onimport: (files: File[]) => void;
    onchartagain: (song: Song) => void;
    onremove: (song: Song) => void;
  }

  let { songs, selectedId, problem, uploading, onselect, onimport, onchartagain, onremove }: Properties = $props();
  let picker: HTMLInputElement;

  function importPicked(): void {
    onimport([...picker.files!]);
    picker.value = "";
  }

  function confirmRemoval(song: Song): void {
    if (confirm(`Remove "${song.title}" and its charts from the viewer?`)) onremove(song);
  }

  function describe(song: Song): string {
    if (song.status === "ready") {
      return `${clockTime(song.duration_seconds)} · charted in ${song.charting_seconds.toFixed(1)} s`;
    }
    return song.stage;
  }

  function isBusy(song: Song): boolean {
    return song.status === "queued" || song.status === "charting";
  }
</script>

<aside class="flex flex-col gap-3 border-line p-4 max-lg:border-b lg:w-64 lg:shrink-0 lg:overflow-y-auto lg:border-r">
  <h1 class="text-base font-semibold">Chart viewer</h1>

  <button
    class="rounded-lg border border-dashed border-quiet/50 px-3 py-4 text-left hover:border-accent hover:bg-raised disabled:opacity-60"
    disabled={uploading}
    onclick={() => picker.click()}
  >
    <span class="block font-medium">
      {#if uploading}Importing…{:else}Import a song{/if}
    </span>
    <span class="text-quiet">or drop audio files anywhere</span>
  </button>
  <input bind:this={picker} type="file" accept="audio/*,.opus,.flac,.m4a" multiple hidden onchange={importPicked} />

  {#if problem}
    <p role="alert" class="rounded-lg border border-off-beat/60 px-3 py-2">{problem}</p>
  {/if}

  <ul class="flex flex-col gap-1 max-lg:max-h-48 max-lg:overflow-y-auto">
    {#each songs as song (song.id)}
      <li class={["relative rounded-lg", song.id === selectedId && "bg-raised"]}>
        <button class="w-full rounded-lg px-3 py-2 pr-14 text-left hover:bg-raised" aria-current={song.id === selectedId} onclick={() => onselect(song)}>
          <span class="line-clamp-2 break-words">{song.title}</span>
          <span class={["text-xs", song.status !== "failed" && "text-quiet", song.status === "failed" && "text-off-beat"]}>{describe(song)}</span>
          {#if isBusy(song)}
            <span class="mt-1.5 block h-0.5 animate-pulse rounded bg-accent"></span>
          {/if}
        </button>
        {#if !isBusy(song)}
          <span class="absolute top-2 right-2 flex text-quiet *:rounded *:px-1.5 *:py-0.5 *:hover:text-ink">
            <button title="Chart again" aria-label="Chart {song.title} again" onclick={() => onchartagain(song)}>↻</button>
            <button title="Remove" aria-label="Remove {song.title}" onclick={() => confirmRemoval(song)}>✕</button>
          </span>
        {/if}
      </li>
    {/each}
  </ul>
</aside>
