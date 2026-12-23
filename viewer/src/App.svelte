<script lang="ts">
  import { onMount } from "svelte";
  import BarGrid from "./components/BarGrid.svelte";
  import Playfield from "./components/Playfield.svelte";
  import SectionTable from "./components/SectionTable.svelte";
  import ShapeList from "./components/ShapeList.svelte";
  import SongLibrary from "./components/SongLibrary.svelte";
  import SongOverview from "./components/SongOverview.svelte";
  import Timeline from "./components/Timeline.svelte";
  import { analyseChart, type ChartAnalysis } from "./lib/analysis/analyse";
  import { chartAgain, fetchAnalysis, fetchAudio, fetchLibrary, fetchSpectrogram, importSong, removeSong, type Settings, type Song } from "./lib/api";
  import { clockTime } from "./lib/format";
  import { Playback } from "./lib/playback.svelte";
  import { spectrogramImages } from "./lib/spectrogram";

  const POLL_MILLISECONDS = 1000;
  const NO_COMPARISON = "";
  const MODEL_PLACEMENT = "model";
  const VIEWS = ["Bars", "Sections", "Shapes"];

  const playback = new Playback();
  let songs = $state<Song[]>([]);
  let settings = $state<Settings | null>(null);
  let selectedId = $state<string | null>(null);
  let loadedId = $state<string | null>(null);
  let difficulty = $state("hard");
  let comparison = $state(MODEL_PLACEMENT);
  let view = $state(VIEWS[0]);
  let analyses = $state.raw<Record<string, ChartAnalysis>>({});
  let spectrogram = $state.raw<ImageBitmap[]>([]);
  let problem = $state("");
  let uploading = $state(false);

  const selected = $derived(songs.find((song) => song.id === selectedId));
  const analysis = $derived(analyses[difficulty]);
  const compared = $derived(comparedChart());

  onMount(() => {
    void refresh();
    const timer = setInterval(refresh, POLL_MILLISECONDS);
    return () => clearInterval(timer);
  });

  function comparedChart() {
    if (comparison === MODEL_PLACEMENT) {
      return { title: "As the model placed them", chart: analysis?.modelChart };
    }
    return { title: comparison, chart: analyses[comparison]?.chart };
  }

  async function refresh(): Promise<void> {
    try {
      const library = await fetchLibrary();
      settings = library.settings;
      songs = library.songs;
    } catch {
      problem = "The viewer's server does not answer. Is `go-task viewer` still running?";
      return;
    }
    if (selectedId === null && songs.length > 0) selectedId = songs[0].id;
    await showSelected();
  }

  /** Loads the selected song once it is charted; a song being charted again is unloaded first. */
  async function showSelected(): Promise<void> {
    if (selected?.status !== "ready") {
      unload();
      return;
    }
    if (loadedId === selectedId) {
      return;
    }

    unload();
    loadedId = selectedId;
    try {
      await load(selected.id, settings!);
    } catch (failure) {
      problem = `Could not load the song: ${(failure as Error).message}`;
    }
  }

  function unload(): void {
    if (loadedId === null) {
      return;
    }
    loadedId = null;
    analyses = {};
    spectrogram = [];
    playback.clear();
  }

  async function load(songId: string, songSettings: Settings): Promise<void> {
    const [audio, levels, ...files] = await Promise.all([
      fetchAudio(songId),
      fetchSpectrogram(songId),
      ...songSettings.difficulties.map((name) => fetchAnalysis(songId, name)),
    ]);
    const images = await spectrogramImages(levels, songSettings.mel_bands);
    if (loadedId !== songId) {
      return;
    }

    playback.load(audio);
    spectrogram = images;
    analyses = Object.fromEntries(files.map((file, index) => [songSettings.difficulties[index], analyseChart(file, songSettings)]));
  }

  async function importFiles(files: File[]): Promise<void> {
    problem = "";
    uploading = true;
    try {
      for (const file of files) selectedId = (await importSong(file)).id;
    } catch (failure) {
      problem = (failure as Error).message;
    }
    uploading = false;
    await refresh();
  }

  async function chartSongAgain(song: Song): Promise<void> {
    problem = "";
    try {
      await chartAgain(song.id);
    } catch (failure) {
      problem = (failure as Error).message;
    }
    await refresh();
  }

  async function removeFromLibrary(song: Song): Promise<void> {
    problem = "";
    try {
      await removeSong(song.id);
    } catch (failure) {
      problem = (failure as Error).message;
    }
    if (selectedId === song.id) selectedId = null;
    await refresh();
  }

  async function selectSong(song: Song): Promise<void> {
    selectedId = song.id;
    await showSelected();
  }

  function dropFiles(event: DragEvent): void {
    event.preventDefault();
    const files = [...event.dataTransfer!.files];
    if (files.length > 0) void importFiles(files);
  }

  function toggleByKey(event: KeyboardEvent): void {
    const isTyping = event.target instanceof HTMLSelectElement;
    if (event.code !== "Space" || isTyping || !analysis) {
      return;
    }
    event.preventDefault();
    playback.toggle();
  }

  function choiceClass(isChosen: boolean): string {
    if (isChosen) {
      return "rounded-md bg-raised px-3 py-1.5 capitalize";
    }
    return "rounded-md px-3 py-1.5 capitalize text-quiet hover:text-ink";
  }
</script>

<svelte:window onkeydown={toggleByKey} ondragover={(event) => event.preventDefault()} ondrop={dropFiles} />

<div class="flex min-h-screen flex-col lg:h-screen lg:flex-row">
  <SongLibrary {songs} {selectedId} {problem} {uploading} onselect={selectSong} onimport={importFiles} onchartagain={chartSongAgain} onremove={removeFromLibrary} />

  {#if analysis && settings && selected}
    <main class="flex min-w-0 flex-1 flex-col gap-4 p-4 lg:overflow-y-auto xl:flex-row xl:overflow-hidden">
      <div class="flex min-w-0 flex-1 flex-col gap-4 xl:overflow-y-auto">
        <header class="flex flex-wrap items-center gap-x-4 gap-y-2">
          <button class="w-24 rounded-lg bg-accent px-4 py-2 font-medium text-white" onclick={() => playback.toggle()}>
            {#if playback.playing}Pause{:else}Play{/if}
          </button>
          <span class="text-quiet tabular-nums">{clockTime(playback.seconds)} / {clockTime(analysis.chart.lengthSeconds)}</span>
          <div class="flex rounded-lg border border-line p-0.5" role="group" aria-label="Difficulty">
            {#each settings.difficulties as name (name)}
              <button class={choiceClass(name === difficulty)} aria-pressed={name === difficulty} onclick={() => (difficulty = name)}>{name}</button>
            {/each}
          </div>
          <span class="text-quiet tabular-nums">{analysis.chart.bpm.toFixed(1)} BPM</span>
          <label class="ml-auto flex items-center gap-2 text-quiet">
            Compare with
            <select class="rounded border border-line bg-raised px-2 py-1 text-ink" bind:value={comparison}>
              <option value={NO_COMPARISON}>nothing</option>
              <option value={MODEL_PLACEMENT}>the model's own placement</option>
              {#each settings.difficulties.filter((name) => name !== difficulty) as name (name)}
                <option value={name}>{name}</option>
              {/each}
            </select>
          </label>
        </header>

        <SongOverview {analysis} {playback} />

        <div class="flex gap-4 max-md:flex-col">
          <Playfield title="Finished chart" chart={analysis.chart} {playback} />
          {#if compared.chart}
            <Playfield title={compared.title} chart={compared.chart} {playback} />
          {/if}
        </div>

        <Timeline {analysis} {settings} {spectrogram} {playback} />
      </div>

      <section class="flex min-h-0 flex-col gap-3 xl:w-[26rem] xl:shrink-0" aria-label="Analysis">
        <div class="flex rounded-lg border border-line p-0.5" role="group" aria-label="Analysis view">
          {#each VIEWS as name (name)}
            <button class="flex-1 {choiceClass(name === view)}" aria-pressed={name === view} onclick={() => (view = name)}>{name}</button>
          {/each}
        </div>
        {#if view === "Bars"}
          <BarGrid {analysis} {settings} {playback} />
        {:else if view === "Sections"}
          <SectionTable sections={analysis.sections} {playback} />
        {:else}
          <ShapeList shapes={analysis.shapes} {playback} />
        {/if}
      </section>
    </main>
  {:else}
    <main class="grid flex-1 place-content-center p-8 text-center text-quiet">
      {#if selected && selected.status !== "ready"}
        <p class="text-ink">{selected.title}</p>
        <p>{selected.stage}</p>
      {:else if selected}
        <p>Loading {selected.title}…</p>
      {:else}
        <p>Import a song to chart it and see the result.</p>
      {/if}
    </main>
  {/if}
</div>
