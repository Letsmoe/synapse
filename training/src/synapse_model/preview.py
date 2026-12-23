"""Training previews: every few hundred steps the model charts the same 30-second clips, and a
small web player (player.html) plays them the way the game draws them. The first track is a
validation song shown next to its human chart; the others are songs outside the dataset, to
judge on unheard music.

Notes become charts through the native generator (synapse_build_chart_from_notes), the same
code the phone runs, so pages, snapping and overlap handling are what the game will show.

Preview directory layout:
    index.html                 the player
    tracks.json                [{"id", "title", "audio", "reference", "star_rating"}]
    <track>.ogg                each track's audio clip
    <track>.reference.json     {"chart"}: the human chart, validation track only
    steps.json                 [{"step", "metrics", "charts": {track id: file}}], newest last
    <track>.step_<n>.json      {"chart", "generated_notes"}: the model's chart of a track at step n
Charts are in the game's format (app/shared/src/commonMain/kotlin/com/letsmoe/synapse/chart/Chart.kt).
"""

import json
import shutil
import subprocess
import threading
from dataclasses import dataclass
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import numpy as np
import torch

from synapse_model.audio import compute_log_mel, decode_audio
from synapse_model.config import FRAMES_PER_SECOND, SAMPLE_RATE
from synapse_model.generate import generate_notes_for_songs
from synapse_model.model import ChartModel
from synapse_model.native_chart import NativeCharter
from synapse_model.tokens import Note, NoteType

CLIP_SECONDS = 30
CLIP_FRAMES = CLIP_SECONDS * FRAMES_PER_SECOND
PREVIEW_STARS = 4.0
PLAYER_FILE = Path(__file__).parent / "player.html"


@dataclass
class PreviewTrack:
    track_id: str
    title: str
    clip_mel: np.ndarray
    star_rating: float
    reference_file: str | None


class PreviewWriter:
    def __init__(self, data_dir: Path, preview_dir: Path, index: dict, new_songs: list[Path], temperature: float) -> None:
        self.preview_dir = preview_dir
        self.temperature = temperature
        self.preview_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(PLAYER_FILE, preview_dir / "index.html")
        self.charter = NativeCharter()

        self.tracks = [validation_track(data_dir, preview_dir, index, self.charter)]
        self.tracks += [new_song_track(song, position, preview_dir) for position, song in enumerate(new_songs)]
        self.steps: list[dict] = []
        write_json(preview_dir / "tracks.json", [track_json(track) for track in self.tracks])
        write_json(preview_dir / "steps.json", self.steps)

    @torch.no_grad()
    def write_step(self, model: ChartModel, step: int, metrics: dict) -> None:
        model.eval()
        charts = {}
        clip_mels = [track.clip_mel for track in self.tracks]
        star_ratings = [track.star_rating for track in self.tracks]
        with torch.autocast(device_type=next(model.parameters()).device.type, dtype=torch.bfloat16):
            notes_per_track = generate_notes_for_songs(model, clip_mels, star_ratings, self.temperature)

        for track, notes in zip(self.tracks, notes_per_track):
            file_name = f"{track.track_id}.step_{step:06d}.json"
            chart = self.charter.build_chart(notes, CLIP_SECONDS)
            write_json(self.preview_dir / file_name, {"chart": chart, "generated_notes": len(notes)})
            charts[track.track_id] = file_name

        self.steps.append({"step": step, "metrics": metrics, "charts": charts})
        write_json(self.preview_dir / "steps.json", self.steps)


def track_json(track: PreviewTrack) -> dict:
    return {
        "id": track.track_id,
        "title": track.title,
        "audio": f"{track.track_id}.ogg",
        "reference": track.reference_file,
        "star_rating": track.star_rating,
    }


def validation_track(data_dir: Path, preview_dir: Path, index: dict, charter: NativeCharter) -> PreviewTrack:
    """The validation chart closest to PREVIEW_STARS, clipped where its human chart is densest."""
    validation_charts = [entry for entry in index["charts"] if entry["validation"] and entry["notes"]]
    entry = min(validation_charts, key=lambda candidate: (abs(candidate["star_rating"] - PREVIEW_STARS), candidate["beatmap_id"]))
    song_mel = np.load(data_dir / "mels" / f"{entry['set_id']}.npy", mmap_mode="r")
    clip_start = densest_clip_start([note[0] for note in entry["notes"]], len(song_mel))

    cut_audio_clip(Path(entry["audio_path"]), clip_start / FRAMES_PER_SECOND, preview_dir / "validation.ogg")
    reference_notes = [clip_note(note, clip_start) for note in entry["notes"]]
    reference = [note for note in reference_notes if 0 <= note.frame < CLIP_FRAMES]
    write_json(preview_dir / "validation.reference.json", {"chart": charter.build_chart(reference, CLIP_SECONDS)})

    clip_mel = np.asarray(song_mel[clip_start : clip_start + CLIP_FRAMES], dtype=np.float32)
    return PreviewTrack("validation", entry["title"], clip_mel, entry["star_rating"], "validation.reference.json")


def new_song_track(song_path: Path, position: int, preview_dir: Path) -> PreviewTrack:
    """A song outside the dataset, clipped at its loudest stretch."""
    track_id = f"new{position + 1}"
    song_mel = compute_log_mel(decode_audio(song_path, SAMPLE_RATE), torch.device("cpu"))
    clip_start = loudest_clip_start(song_mel)

    cut_audio_clip(song_path, clip_start / FRAMES_PER_SECOND, preview_dir / f"{track_id}.ogg")
    clip_mel = song_mel[clip_start : clip_start + CLIP_FRAMES].astype(np.float32)
    return PreviewTrack(track_id, song_path.stem, clip_mel, PREVIEW_STARS, None)


def densest_clip_start(note_frames: list[int], frame_count: int) -> int:
    frames = np.asarray(note_frames)
    candidate_starts = np.arange(0, max(1, frame_count - CLIP_FRAMES), FRAMES_PER_SECOND)
    note_counts = [np.count_nonzero((frames >= start) & (frames < start + CLIP_FRAMES)) for start in candidate_starts]
    return int(candidate_starts[int(np.argmax(note_counts))])


def loudest_clip_start(song_mel: np.ndarray) -> int:
    frame_energy = np.exp(song_mel).sum(axis=1)
    cumulative = np.concatenate([[0.0], np.cumsum(frame_energy)])
    candidate_starts = np.arange(0, max(1, len(song_mel) - CLIP_FRAMES), FRAMES_PER_SECOND)
    clip_energy = cumulative[np.minimum(candidate_starts + CLIP_FRAMES, len(song_mel))] - cumulative[candidate_starts]
    return int(candidate_starts[int(np.argmax(clip_energy))])


def cut_audio_clip(audio_path: Path, start_seconds: float, out_path: Path) -> None:
    command = [
        "ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-ss", f"{start_seconds:.3f}", "-t", str(CLIP_SECONDS),
        "-i", str(audio_path), "-ac", "2", "-c:a", "libvorbis", "-q:a", "4", str(out_path),
    ]
    subprocess.run(command, check=True)


def clip_note(note: list, clip_start_frame: int) -> Note:
    frame, note_type, x, duration_frames, path_x = note
    return Note(frame - clip_start_frame, NoteType(note_type), x, duration_frames, tuple(path_x))


def write_json(path: Path, value) -> None:
    """Write-then-rename, so the player never reads a half-written file."""
    temporary_path = path.with_suffix(".tmp")
    temporary_path.write_text(json.dumps(value))
    temporary_path.replace(path)


class QuietHandler(SimpleHTTPRequestHandler):
    def log_message(self, format: str, *args) -> None:
        pass

    def end_headers(self) -> None:
        self.send_header("Cache-Control", "no-store")
        super().end_headers()


def start_preview_server(preview_dir: Path, port: int) -> str:
    """Serves the preview directory from a background thread; returns the player URL.

    Falls back to a free port when `port` is taken.
    """
    handler = partial(QuietHandler, directory=str(preview_dir))
    try:
        server = ThreadingHTTPServer(("127.0.0.1", port), handler)
    except OSError:
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)

    threading.Thread(target=server.serve_forever, daemon=True).start()
    return f"http://127.0.0.1:{server.server_address[1]}/"
