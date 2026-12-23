"""Training and validation windows from prepared data (see prepare.py).

Training windows start at random frames, so every epoch sees new crops; validation
windows tile each validation chart from the start, as generation does.

Training windows are augmented: a random loudness shift always, and with `augment` also a
tempo stretch (notes move with the audio), a pitch shift of whole mel bands and
SpecAugment-style frequency and time masks.
"""

import json
import math
import random
from dataclasses import dataclass, replace
from pathlib import Path

import numpy as np
import torch
from torch.utils.data import Dataset

from synapse_model.audio import LOG_FLOOR
from synapse_model.config import ENCODER_INPUT_FRAMES, MARGIN_FRAMES, MEL_BANDS, WINDOW_FRAMES
from synapse_model.tokens import PAD, Note, NoteType, encode_window, notes_between

SILENCE = float(np.log(LOG_FLOOR))
# Loudness augmentation: ±6 dB is a shift of ±1.38 in natural-log power.
LOUDNESS_SHIFT = 1.38
TEMPO_STRETCH_MIN = 0.9
TEMPO_STRETCH_MAX = 1.1
MAX_PITCH_SHIFT_BANDS = 2
FREQUENCY_MASK_COUNT = 2
MAX_FREQUENCY_MASK_BANDS = 8
TIME_MASK_COUNT = 2
MAX_TIME_MASK_FRAMES = 20
SAMPLE_ATTEMPTS = 20


@dataclass
class PreparedChart:
    set_id: int
    star_rating: float
    frame_count: int
    notes: list[Note]


def load_index(data_dir: Path) -> dict:
    return json.loads((data_dir / "index.json").read_text())


def load_charts(index: dict, validation: bool) -> list[PreparedChart]:
    return [prepared_chart(entry) for entry in index["charts"] if entry["validation"] == validation and entry["notes"]]


def prepared_chart(entry: dict) -> PreparedChart:
    notes = [Note(frame, NoteType(note_type), x, duration, tuple(path)) for frame, note_type, x, duration, path in entry["notes"]]
    return PreparedChart(entry["set_id"], entry["star_rating"], entry["frame_count"], notes)


class MelStore:
    """Memory-mapped song features, opened on first use."""

    def __init__(self, mel_dir: Path) -> None:
        self.mel_dir = mel_dir
        self.open_files: dict[int, np.ndarray] = {}

    def song(self, set_id: int) -> np.ndarray:
        if set_id not in self.open_files:
            self.open_files[set_id] = np.load(self.mel_dir / f"{set_id}.npy", mmap_mode="r")
        return self.open_files[set_id]

    def window(self, set_id: int, window_start_frame: int) -> np.ndarray:
        return mel_window(self.song(set_id), window_start_frame)


def mel_window(song: np.ndarray, window_start_frame: int) -> np.ndarray:
    """ENCODER_INPUT_FRAMES frames starting MARGIN_FRAMES before the window."""
    return mel_span(song, window_start_frame - MARGIN_FRAMES, ENCODER_INPUT_FRAMES)


def mel_span(song: np.ndarray, first_frame: int, frame_count: int) -> np.ndarray:
    """`frame_count` frames from `first_frame`; frames outside the song are silence."""
    span = np.full((frame_count, MEL_BANDS), SILENCE, dtype=np.float32)
    source_start = max(0, first_frame)
    source_end = min(len(song), first_frame + frame_count)

    if source_end > source_start:
        span[source_start - first_frame : source_end - first_frame] = song[source_start:source_end]
    return span


@dataclass(frozen=True)
class TempoStretch:
    """Plays a window `factor` times as fast: the encoder input covers round(ENCODER_INPUT_FRAMES * factor)
    song frames, resampled to ENCODER_INPUT_FRAMES, and notes move with the audio.

    Encoder frame i hears song frame first_frame + i * scale; stretched note frames count encoder
    frames, offset so that the window still starts at window_start_frame.
    """

    window_start_frame: int
    factor: float

    @property
    def source_frame_count(self) -> int:
        return round(ENCODER_INPUT_FRAMES * self.factor)

    @property
    def first_frame(self) -> int:
        return self.window_start_frame - round(MARGIN_FRAMES * self.factor)

    @property
    def scale(self) -> float:
        return (self.source_frame_count - 1) / (ENCODER_INPUT_FRAMES - 1)

    def mel(self, song: np.ndarray) -> np.ndarray:
        return resample_frames(mel_span(song, self.first_frame, self.source_frame_count), self.scale)

    def stretched_frame(self, song_frame: int) -> int:
        encoder_frame = (song_frame - self.first_frame) / self.scale
        return self.window_start_frame - MARGIN_FRAMES + round(encoder_frame)

    def song_frame(self, stretched_frame: int) -> float:
        return self.first_frame + (stretched_frame - self.window_start_frame + MARGIN_FRAMES) * self.scale

    def notes(self, notes: list[Note]) -> list[Note]:
        """The notes that may land in the past context, the window or its trailing margin once
        stretched, in stretched frames.

        encode_window picks the window and past notes afterwards, by their stretched frames; the
        onset target uses every note under the encoder input, margins included.
        """
        first_frame = math.floor(self.song_frame(self.window_start_frame - WINDOW_FRAMES)) - 1
        end_frame = math.ceil(self.song_frame(self.window_start_frame + WINDOW_FRAMES + MARGIN_FRAMES)) + 1
        return [self.stretched_note(note) for note in notes_between(notes, first_frame, end_frame)]

    def stretched_note(self, note: Note) -> Note:
        return replace(note, frame=self.stretched_frame(note.frame), duration_frames=round(note.duration_frames / self.scale))


def resample_frames(source: np.ndarray, scale: float) -> np.ndarray:
    """ENCODER_INPUT_FRAMES frames linearly interpolated at source positions 0, scale, 2 * scale, ..."""
    positions = np.arange(ENCODER_INPUT_FRAMES) * scale
    lower = np.minimum(np.floor(positions).astype(int), len(source) - 1)
    upper = np.minimum(lower + 1, len(source) - 1)
    weight = (positions - lower)[:, None]
    return ((1 - weight) * source[lower] + weight * source[upper]).astype(np.float32)


def shift_bands(mel: np.ndarray, shift: int) -> np.ndarray:
    """Moves every mel band `shift` bands up (down when negative); vacated bands repeat the edge band."""
    source_bands = np.clip(np.arange(MEL_BANDS) - shift, 0, MEL_BANDS - 1)
    return mel[:, source_bands]


def shift_loudness(mel: np.ndarray) -> np.ndarray:
    return np.maximum(mel + random.uniform(-LOUDNESS_SHIFT, LOUDNESS_SHIFT), SILENCE).astype(np.float32)


def mask_stripes(mel: np.ndarray, axis: int, mask_count: int, max_width: int) -> np.ndarray:
    """Sets `mask_count` stripes of random width up to `max_width` along `axis` (0: frames, 1: bands) to silence."""
    masked = mel.copy()
    stripes = np.moveaxis(masked, axis, 0)

    for _mask in range(mask_count):
        width = random.randint(0, max_width)
        start = random.randint(0, len(stripes) - width)
        stripes[start : start + width] = SILENCE
    return masked


def augment_spectrum(mel: np.ndarray) -> np.ndarray:
    shifted = shift_loudness(shift_bands(mel, random.randint(-MAX_PITCH_SHIFT_BANDS, MAX_PITCH_SHIFT_BANDS)))
    band_masked = mask_stripes(shifted, 1, FREQUENCY_MASK_COUNT, MAX_FREQUENCY_MASK_BANDS)
    return mask_stripes(band_masked, 0, TIME_MASK_COUNT, MAX_TIME_MASK_FRAMES)


@dataclass
class WindowExample:
    mel: np.ndarray
    star_rating: float
    tokens: list[int]
    separator_index: int
    onset_target: np.ndarray


ONSET_NEIGHBOUR_TARGET = 0.5


def onset_target(notes: list[Note], window_start_frame: int) -> np.ndarray:
    """Per encoder input frame: 1 where a note starts, 0.5 beside it, 0 elsewhere."""
    first_frame = window_start_frame - MARGIN_FRAMES
    target = np.zeros(ENCODER_INPUT_FRAMES, dtype=np.float32)

    for note in notes_between(notes, first_frame - 1, first_frame + ENCODER_INPUT_FRAMES + 1):
        mark_onset(target, note.frame - first_frame)
    return target


def mark_onset(target: np.ndarray, frame: int) -> None:
    for neighbour in (frame - 1, frame + 1):
        if 0 <= neighbour < len(target):
            target[neighbour] = max(target[neighbour], ONSET_NEIGHBOUR_TARGET)
    if 0 <= frame < len(target):
        target[frame] = 1.0


class TrainingWindows(Dataset):
    """`windows_per_epoch` random crops; longer charts are drawn more often."""

    def __init__(self, charts: list[PreparedChart], mel_store: MelStore, windows_per_epoch: int, augment: bool) -> None:
        self.charts = charts
        self.mel_store = mel_store
        self.windows_per_epoch = windows_per_epoch
        self.augment = augment
        self.chart_weights = [chart.frame_count for chart in charts]

    def __len__(self) -> int:
        return self.windows_per_epoch

    def __getitem__(self, _index: int) -> WindowExample:
        for _attempt in range(SAMPLE_ATTEMPTS):
            example = self.random_example()
            if example is not None:
                return example
        raise RuntimeError("no window fits the token budget; check MAX_SEQUENCE_TOKENS")

    def random_example(self) -> WindowExample | None:
        chart = random.choices(self.charts, weights=self.chart_weights)[0]
        window_start_frame = random.randrange(-MARGIN_FRAMES, max(1, chart.frame_count - WINDOW_FRAMES // 2))
        song = self.mel_store.song(chart.set_id)
        if self.augment:
            return augmented_example(chart, song, window_start_frame)
        return loudness_shifted_example(chart, song, window_start_frame)


def loudness_shifted_example(chart: PreparedChart, song: np.ndarray, window_start_frame: int) -> WindowExample | None:
    encoded = encode_window(chart.notes, window_start_frame, chart.star_rating)
    if encoded is None:
        return None
    mel = shift_loudness(mel_window(song, window_start_frame))
    return WindowExample(mel, chart.star_rating, encoded[0], encoded[1], onset_target(chart.notes, window_start_frame))


def augmented_example(chart: PreparedChart, song: np.ndarray, window_start_frame: int) -> WindowExample | None:
    stretch = TempoStretch(window_start_frame, random.uniform(TEMPO_STRETCH_MIN, TEMPO_STRETCH_MAX))
    stretched_notes = stretch.notes(chart.notes)
    encoded = encode_window(stretched_notes, window_start_frame, chart.star_rating)
    if encoded is None:
        return None
    mel = augment_spectrum(stretch.mel(song))
    return WindowExample(mel, chart.star_rating, encoded[0], encoded[1], onset_target(stretched_notes, window_start_frame))


class ValidationWindows(Dataset):
    """Every window of every validation chart, tiled from frame 0."""

    def __init__(self, charts: list[PreparedChart], mel_store: MelStore) -> None:
        self.mel_store = mel_store
        self.windows = [(chart, start) for chart in charts for start in range(0, chart.frame_count, WINDOW_FRAMES)]
        self.windows = [(chart, start) for chart, start in self.windows if encode_window(chart.notes, start, chart.star_rating)]

    def __len__(self) -> int:
        return len(self.windows)

    def __getitem__(self, index: int) -> WindowExample:
        chart, window_start_frame = self.windows[index]
        tokens, separator_index = encode_window(chart.notes, window_start_frame, chart.star_rating)
        mel = self.mel_store.window(chart.set_id, window_start_frame)
        return WindowExample(mel, chart.star_rating, tokens, separator_index, onset_target(chart.notes, window_start_frame))


@dataclass
class Batch:
    mel: torch.Tensor
    star_ratings: torch.Tensor
    inputs: torch.Tensor
    targets: torch.Tensor
    loss_mask: torch.Tensor
    onset_targets: torch.Tensor

    def to(self, device: torch.device) -> "Batch":
        return Batch(
            self.mel.to(device, non_blocking=True),
            self.star_ratings.to(device, non_blocking=True),
            self.inputs.to(device, non_blocking=True),
            self.targets.to(device, non_blocking=True),
            self.loss_mask.to(device, non_blocking=True),
            self.onset_targets.to(device, non_blocking=True),
        )


def collate(examples: list[WindowExample]) -> Batch:
    """Teacher forcing: inputs are tokens[:-1], targets tokens[1:]; only targets after SEP count."""
    length = max(len(example.tokens) for example in examples) - 1
    inputs = torch.full((len(examples), length), PAD, dtype=torch.long)
    targets = torch.full((len(examples), length), PAD, dtype=torch.long)
    loss_mask = torch.zeros((len(examples), length), dtype=torch.bool)

    for row, example in enumerate(examples):
        sequence = torch.tensor(example.tokens, dtype=torch.long)
        inputs[row, : len(sequence) - 1] = sequence[:-1]
        targets[row, : len(sequence) - 1] = sequence[1:]
        loss_mask[row, example.separator_index : len(sequence) - 1] = True

    mel = torch.from_numpy(np.stack([example.mel for example in examples]))
    star_ratings = torch.tensor([example.star_rating for example in examples], dtype=torch.float32)
    onset_targets = torch.from_numpy(np.stack([example.onset_target for example in examples]))
    return Batch(mel, star_ratings, inputs, targets, loss_mask, onset_targets)
