"""The songs imported into the web viewer, and the worker that charts them.

Library folder layout, one folder per song named by a digest of its audio:
    song.json                  the Song record
    audio.<ext>                the imported file
    spectrogram.bin            log-mel frames as bytes, MEL_BANDS per frame, quiet 0 to loud 255
    <difficulty>.json          {"chart", "model_notes", "confidence"}, see analyse_difficulty
"""

import hashlib
import json
import queue
import shutil
import subprocess
import threading
import time
import traceback
from dataclasses import asdict, dataclass, fields, replace
from pathlib import Path
from typing import BinaryIO

import numpy as np
import torch

from synapse_model.audio import compute_log_mel, decode_audio
from synapse_model.config import FRAMES_PER_SECOND, MARGIN_FRAMES, SAMPLE_RATE, WINDOW_FRAMES
from synapse_model.dataset import mel_window
from synapse_model.generate import DEFAULT_TEMPERATURE, DIFFICULTY_STARS, generate_notes_for_songs
from synapse_model.model import ChartModel, load_checkpoint
from synapse_model.native_chart import NativeCharter
from synapse_model.tokens import Note

AUDIO_SUFFIXES = {".mp3", ".ogg", ".opus", ".flac", ".wav", ".m4a", ".aac"}
SONG_FILE = "song.json"
SPECTROGRAM_FILE = "spectrogram.bin"
UPLOAD_CHUNK_BYTES = 1 << 20
SONG_ID_LENGTH = 16
# The spectrogram's darkest and brightest levels, as percentiles of the song's log-mel values.
SPECTROGRAM_PERCENTILES = (5, 99.7)

QUEUED = "queued"
CHARTING = "charting"
READY = "ready"
FAILED = "failed"


class UnsupportedAudio(ValueError):
    """The file is not a kind of audio the viewer imports."""


@dataclass(frozen=True)
class Song:
    id: str
    title: str
    audio_file: str
    imported_at: float
    status: str = QUEUED
    stage: str = "Waiting"
    duration_seconds: float = 0
    charting_seconds: float = 0


class SongLibrary:
    """The Song records on disk. Safe to use from the server's threads and the worker at once."""

    def __init__(self, root: Path) -> None:
        self.root = root
        self.lock = threading.Lock()
        root.mkdir(parents=True, exist_ok=True)
        records = [read_song(path) for path in root.glob(f"*/{SONG_FILE}")]
        self.by_id = {song.id: song for song in records}

    def songs(self) -> list[Song]:
        """Newest import first."""
        with self.lock:
            return sorted(self.by_id.values(), key=lambda song: -song.imported_at)

    def find(self, song_id: str) -> Song | None:
        with self.lock:
            return self.by_id.get(song_id)

    def folder(self, song: Song) -> Path:
        return self.root / song.id

    def update(self, song_id: str, **changes) -> Song:
        with self.lock:
            song = replace(self.by_id[song_id], **changes)
            self.save(song)
            return song

    def add(self, file_name: str, body: BinaryIO, byte_count: int) -> Song:
        """Stores an uploaded file. The same audio imported again keeps its folder and is charted anew."""
        source_name = Path(file_name)
        suffix = source_name.suffix.lower()
        if suffix not in AUDIO_SUFFIXES:
            raise UnsupportedAudio(f"{source_name.name} is not supported. Use one of: {', '.join(sorted(AUDIO_SUFFIXES))}")

        upload = self.root / f"upload-{threading.get_ident()}.part"
        try:
            song_id = receive_file(body, byte_count, upload)
            song = Song(id=song_id, title=source_name.stem, audio_file=f"audio{suffix}", imported_at=time.time())
            self.folder(song).mkdir(exist_ok=True)
            shutil.move(upload, self.folder(song) / song.audio_file)
        finally:
            upload.unlink(missing_ok=True)

        with self.lock:
            self.save(song)
        return song

    def remove(self, song: Song) -> None:
        with self.lock:
            del self.by_id[song.id]
        shutil.rmtree(self.folder(song))

    def save(self, song: Song) -> None:
        write_whole(self.folder(song) / SONG_FILE, json.dumps(asdict(song)).encode())
        self.by_id[song.id] = song


def read_song(path: Path) -> Song:
    record = json.loads(path.read_text())
    names = {field.name for field in fields(Song)}
    return Song(**{name: value for name, value in record.items() if name in names})


def receive_file(body: BinaryIO, byte_count: int, target: Path) -> str:
    """Writes `byte_count` bytes of `body` to `target`; returns the song id they hash to."""
    digest = hashlib.sha256()
    remaining = byte_count

    with target.open("wb") as file:
        while remaining > 0:
            chunk = body.read(min(UPLOAD_CHUNK_BYTES, remaining))
            if not chunk:
                raise ConnectionError("the upload ended early")
            file.write(chunk)
            digest.update(chunk)
            remaining -= len(chunk)

    return digest.hexdigest()[:SONG_ID_LENGTH]


def write_whole(path: Path, content: bytes) -> None:
    """Write-then-rename, so a request never reads a half-written file."""
    temporary = path.with_suffix(".tmp")
    temporary.write_bytes(content)
    temporary.replace(path)


# ── Charting ─────────────────────────────────────────────────────────────────


class ChartingWorker:
    """Charts queued songs one after another on a background thread."""

    def __init__(self, library: SongLibrary, checkpoint: Path) -> None:
        self.library = library
        self.checkpoint = checkpoint
        self.song_ids: queue.Queue[str] = queue.Queue()
        self.model: ChartModel | None = None

    def start(self) -> None:
        for song in self.library.songs():
            if song.status in (QUEUED, CHARTING):
                self.submit(song)
        threading.Thread(target=self.run, daemon=True).start()

    def submit(self, song: Song) -> Song:
        queued = self.library.update(song.id, status=QUEUED, stage="Waiting")
        self.song_ids.put(song.id)
        return queued

    def run(self) -> None:
        while True:
            self.chart_or_fail(self.song_ids.get())

    def chart_or_fail(self, song_id: str) -> None:
        try:
            self.chart(song_id)
        except subprocess.CalledProcessError as failure:
            message = failure.stderr.decode(errors="replace").strip()
            print(f"{song_id}: ffmpeg failed: {message}")
            self.library.update(song_id, status=FAILED, stage="ffmpeg could not read this file")
        except Exception as failure:
            traceback.print_exc()
            self.library.update(song_id, status=FAILED, stage=str(failure))

    def chart(self, song_id: str) -> None:
        started = time.monotonic()
        song = self.library.update(song_id, status=CHARTING, stage="Reading audio")
        folder = self.library.folder(song)
        samples = decode_audio(folder / song.audio_file, SAMPLE_RATE)
        if len(samples) == 0:
            raise UnsupportedAudio("The file holds no audio")
        duration_seconds = len(samples) / SAMPLE_RATE

        self.library.update(song_id, stage="Loading the model", duration_seconds=duration_seconds)
        model = self.loaded_model()
        mel = compute_log_mel(samples, next(model.parameters()).device)
        write_whole(folder / SPECTROGRAM_FILE, spectrogram_bytes(mel))

        self.library.update(song_id, stage="Placing notes")
        write_charts(model, mel, duration_seconds, folder)
        self.library.update(song_id, status=READY, stage="", charting_seconds=time.monotonic() - started)

    def loaded_model(self) -> ChartModel:
        if self.model is None:
            device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
            self.model = load_checkpoint(self.checkpoint, device)
            self.model.eval()
        return self.model


def write_charts(model: ChartModel, mel: np.ndarray, duration_seconds: float, folder: Path) -> None:
    """Charts every difficulty in one batch, with the seed the bundled songs use."""
    torch.manual_seed(0)
    star_ratings = list(DIFFICULTY_STARS.values())
    notes_per_difficulty = generate_notes_for_songs(model, [mel] * len(star_ratings), star_ratings, DEFAULT_TEMPERATURE)
    charter = NativeCharter()

    for (difficulty, star_rating), notes in zip(DIFFICULTY_STARS.items(), notes_per_difficulty):
        analysis = {
            "chart": charter.build_chart(notes, duration_seconds),
            "model_notes": [model_note_json(note) for note in notes],
            "confidence": [round(float(value), 3) for value in onset_confidence(model, mel, star_rating)],
        }
        write_whole(folder / f"{difficulty}.json", json.dumps(analysis).encode())


def model_note_json(note: Note) -> dict:
    """A note as the model placed it, before patterns, snapping and overlap handling."""
    return {
        "seconds": note.frame / FRAMES_PER_SECOND,
        "type": int(note.note_type),
        "x": note.x,
        "duration_seconds": note.duration_frames / FRAMES_PER_SECOND,
        "path_x": list(note.path_x),
    }


@torch.no_grad()
def onset_confidence(model: ChartModel, mel: np.ndarray, star_rating: float) -> np.ndarray:
    """Per mel frame of the song, how sure the model is that a note starts there."""
    device = next(model.parameters()).device
    stars = torch.tensor([star_rating], device=device)
    windows = []

    for start_frame in range(0, len(mel), WINDOW_FRAMES):
        window = torch.from_numpy(mel_window(mel, start_frame)[None]).to(device)
        probabilities = torch.sigmoid(model.onset_logits(model.encode(window, stars)).float())[0]
        windows.append(probabilities[MARGIN_FRAMES : MARGIN_FRAMES + WINDOW_FRAMES].cpu().numpy())

    return np.concatenate(windows)[: len(mel)]


def spectrogram_bytes(mel: np.ndarray) -> bytes:
    quietest, loudest = np.percentile(mel, SPECTROGRAM_PERCENTILES)
    scaled = (mel - quietest) / max(loudest - quietest, 1e-6)
    return (np.clip(scaled, 0, 1) * 255).astype(np.uint8).tobytes()
