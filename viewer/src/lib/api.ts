export interface Song {
  id: string;
  title: string;
  status: "queued" | "charting" | "ready" | "failed";
  /** What the server is doing, or why it failed. */
  stage: string;
  duration_seconds: number;
  charting_seconds: number;
}

export interface Settings {
  frames_per_second: number;
  mel_bands: number;
  /** The model places a note by itself from this confidence on. */
  confident_from: number;
  /** Quiet stretches are filled up with notes down to this confidence. */
  filler_from: number;
  difficulties: string[];
}

export interface ChartNoteFile {
  type: number;
  tick: number;
  duration: number;
  x: number;
  nodes?: { tick: number; x: number }[];
}

export interface ChartFile {
  bpm: number;
  time_base: number;
  length: number;
  note_list: ChartNoteFile[];
  page_list: { start_tick: number; end_tick: number; scan_line_direction: number }[];
}

export interface ModelNoteFile {
  seconds: number;
  type: number;
  x: number;
  duration_seconds: number;
  path_x: number[];
}

export interface AnalysisFile {
  chart: ChartFile;
  model_notes: ModelNoteFile[];
  /** One value per frame of the song. */
  confidence: number[];
}

async function request(path: string, options: RequestInit = {}): Promise<Response> {
  const response = await fetch(path, options);
  if (!response.ok) {
    const { problem } = await response.json();
    throw new Error(problem);
  }
  return response;
}

export async function fetchLibrary(): Promise<{ songs: Song[]; settings: Settings }> {
  return (await request("/api/songs")).json();
}

export async function importSong(file: File): Promise<Song> {
  return (await request(`/api/songs?name=${encodeURIComponent(file.name)}`, { method: "POST", body: file })).json();
}

export async function chartAgain(songId: string): Promise<Song> {
  return (await request(`/api/songs/${songId}/chart`, { method: "POST" })).json();
}

export async function removeSong(songId: string): Promise<void> {
  await request(`/api/songs/${songId}`, { method: "DELETE" });
}

export async function fetchAnalysis(songId: string, difficulty: string): Promise<AnalysisFile> {
  return (await request(`/api/songs/${songId}/charts/${difficulty}`)).json();
}

export async function fetchSpectrogram(songId: string): Promise<Uint8Array> {
  return new Uint8Array(await (await request(`/api/songs/${songId}/spectrogram`)).arrayBuffer());
}

export async function fetchAudio(songId: string): Promise<Blob> {
  return (await request(`/api/songs/${songId}/audio`)).blob();
}
