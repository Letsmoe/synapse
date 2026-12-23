"""Sampling notes from a trained model, and onset F1 against human charts.

Note times are the onset head's peaks; the decoder, constrained by NoteGrammar to those
times, chooses each note's type, x and duration.
"""

import math
from collections.abc import Callable
from dataclasses import dataclass

import numpy as np
import torch

from synapse_model.config import (
    FRAMES_PER_SECOND,
    HUMAN_NOTE_RATES,
    MARGIN_FRAMES,
    MAX_NOTE_RATE_SHARE,
    MAX_SEQUENCE_TOKENS,
    MIN_NOTE_RATE_SHARE,
    NOTE_SPACING_SHARE,
    ONSET_PEAK_FLOOR,
    ONSET_PEAK_MIN_GAP_FRAMES,
    ONSET_PEAK_THRESHOLD,
    WINDOW_FRAMES,
)
from synapse_model.dataset import mel_window
from synapse_model.model import ChartModel
from synapse_model.tokens import EOS, PAD, Note, NoteGrammar, decode_window, prompt_tokens

DIFFICULTY_STARS = {"easy": 1.5, "normal": 2.5, "hard": 3.5, "expert": 4.8, "chaos": 6.2}
ONSET_TOLERANCE_FRAMES = 5
DEFAULT_TEMPERATURE = 0.8


@torch.no_grad()
def chart_windows(
    model: ChartModel,
    mel: torch.Tensor,
    star_ratings: list[float],
    prompts: list[list[int]],
    window_start_frames: list[int],
    temperature: float,
    note_frames_of: Callable[[int, np.ndarray], list[int]],
) -> list[list[Note]]:
    """The notes of a batch of windows, at the frames `note_frames_of(row, onset probabilities)`
    picks for each row. `mel` is (batch, ENCODER_INPUT_FRAMES, MEL_BANDS); each prompt ends in SEP."""
    memory = model.encode(mel, torch.tensor(star_ratings, device=mel.device))
    probabilities = torch.sigmoid(model.onset_logits(memory).float()).cpu().numpy()
    note_frames = [note_frames_of(row, window_probabilities) for row, window_probabilities in enumerate(probabilities)]
    sequences = sample_windows(model, memory, prompts, note_frames, temperature)
    return [decode_window(sequence, start) for sequence, start in zip(sequences, window_start_frames)]


def onset_peak_frames(probabilities: np.ndarray, threshold: float) -> list[int]:
    """Frames from the window start where `probabilities` (one per encoder input frame) peaks at
    `threshold` or more. Of peaks closer than ONSET_PEAK_MIN_GAP_FRAMES the strongest is kept."""
    return [frame for frame, _ in onset_peaks(probabilities, threshold)]


def onset_peaks(probabilities: np.ndarray, threshold: float) -> list[tuple[int, float]]:
    """onset_peak_frames with each peak's probability. The strongest peaks are kept first, so the
    peaks at a higher threshold are exactly these peaks that reach it."""
    peaks = [frame for frame in range(MARGIN_FRAMES, MARGIN_FRAMES + WINDOW_FRAMES) if is_onset_peak(probabilities, frame, threshold)]
    kept: list[int] = []

    for frame in sorted(peaks, key=lambda peak: -probabilities[peak]):
        if all(abs(frame - kept_frame) >= ONSET_PEAK_MIN_GAP_FRAMES for kept_frame in kept):
            kept.append(frame)
    return [(frame - MARGIN_FRAMES, float(probabilities[frame])) for frame in sorted(kept)]


def is_onset_peak(probabilities: np.ndarray, frame: int, threshold: float) -> bool:
    """At least the threshold, above the frame before and not below the frame after: a plateau counts once, at its start."""
    value = probabilities[frame]
    return value >= threshold and value > probabilities[frame - 1] and value >= probabilities[frame + 1]


def human_note_rate(star_rating: float) -> float:
    """Notes per second of a typical human chart at this star rating."""
    star_ratings = [stars for stars, _ in HUMAN_NOTE_RATES]
    rates = [rate for _, rate in HUMAN_NOTE_RATES]
    return float(np.interp(star_rating, star_ratings, rates))


def note_spacing_frames(star_rating: float) -> int:
    """The least distance between two note starts at this star rating."""
    spacing = math.ceil(NOTE_SPACING_SHARE / human_note_rate(star_rating) * FRAMES_PER_SECOND)
    return max(ONSET_PEAK_MIN_GAP_FRAMES, spacing)


def playable_note_frames(peaks: list[tuple[int, float]], star_rating: float, song_frames: int, previous_note_frame: int | None) -> list[int]:
    """The window's note frames from its onset peaks found at ONSET_PEAK_FLOOR: strongest first,
    at most MAX_NOTE_RATE_SHARE of the human note rate over the `song_frames` of the window inside
    the song, peaks under ONSET_PEAK_THRESHOLD only while fewer than MIN_NOTE_RATE_SHARE of it are
    kept, and each note_spacing_frames from the others and from `previous_note_frame` (the last
    note before the window, counted from the window start)."""
    expected_notes = human_note_rate(star_rating) * song_frames / FRAMES_PER_SECOND
    maximum = math.ceil(MAX_NOTE_RATE_SHARE * expected_notes)
    minimum = math.ceil(MIN_NOTE_RATE_SHARE * expected_notes)
    spacing = note_spacing_frames(star_rating)
    taken = [] if previous_note_frame is None else [previous_note_frame]
    kept: list[int] = []

    for frame, value in sorted([peak for peak in peaks if peak[0] < song_frames], key=lambda peak: -peak[1]):
        if len(kept) >= maximum or (value < ONSET_PEAK_THRESHOLD and len(kept) >= minimum):
            break
        if all(abs(frame - other) >= spacing for other in kept + taken):
            kept.append(frame)
    return sorted(kept)


@torch.no_grad()
def sample_windows(
    model: ChartModel, memory: torch.Tensor, prompts: list[list[int]], note_frames: list[list[int]], temperature: float,
) -> list[list[int]]:
    """Completes each prompt with one note per given frame, then EOS."""
    sequences = [list(prompt) for prompt in prompts]
    grammars = [NoteGrammar(frames) for frames in note_frames]
    active_rows = list(range(len(prompts)))

    while active_rows:
        next_logits = last_position_logits(model, sequences, active_rows, memory)
        for row, logits in zip(active_rows, next_logits):
            token = sample_allowed(logits, grammars[row].allowed_tokens(), temperature)
            sequences[row].append(token)
            grammars[row].advance(token)
        active_rows = [row for row in active_rows if not is_finished(sequences[row])]

    return sequences


def last_position_logits(model: ChartModel, sequences: list[list[int]], rows: list[int], memory: torch.Tensor) -> torch.Tensor:
    lengths = [len(sequences[row]) for row in rows]
    tokens = torch.full((len(rows), max(lengths)), PAD, dtype=torch.long, device=memory.device)
    for batch_row, row in enumerate(rows):
        tokens[batch_row, : lengths[batch_row]] = torch.tensor(sequences[row], device=memory.device)

    logits = model.decode(tokens, memory[rows])
    last_positions = torch.tensor(lengths, device=memory.device) - 1
    return logits[torch.arange(len(rows), device=memory.device), last_positions].float()


def sample_allowed(logits: torch.Tensor, allowed_tokens: list[int], temperature: float) -> int:
    if len(allowed_tokens) == 1:
        return allowed_tokens[0]

    allowed = torch.tensor(allowed_tokens, device=logits.device)
    allowed_logits = logits[allowed]

    if temperature <= 0:
        return allowed_tokens[int(allowed_logits.argmax())]

    probabilities = torch.softmax(allowed_logits / temperature, dim=0)
    return allowed_tokens[int(torch.multinomial(probabilities, 1))]


def is_finished(sequence: list[int]) -> bool:
    return sequence[-1] == EOS or len(sequence) >= MAX_SEQUENCE_TOKENS


def generate_notes(model: ChartModel, song_mel: np.ndarray, star_rating: float, temperature: float) -> list[Note]:
    """Charts a whole song window by window, each window prompted with the notes already placed."""
    return generate_notes_for_songs(model, [song_mel], [star_rating], temperature)[0]


def generate_notes_for_songs(model: ChartModel, song_mels: list[np.ndarray], star_ratings: list[float], temperature: float) -> list[list[Note]]:
    """Charts several songs at once: their windows are sampled in one batch, window by window,
    each at the notes playable_note_frames picks."""
    notes_per_song: list[list[Note]] = [[] for _ in song_mels]

    for window_start_frame, songs in song_windows(song_mels):
        prompts = [prompt_tokens(notes_per_song[index], window_start_frame, star_ratings[index], MAX_SEQUENCE_TOKENS // 2) for index in songs]
        mel = window_mels(model, song_mels, songs, window_start_frame)
        song_star_ratings = [star_ratings[index] for index in songs]
        note_frames_of = playable_note_frames_of(song_mels, notes_per_song, star_ratings, songs, window_start_frame)
        window_notes = chart_windows(model, mel, song_star_ratings, prompts, [window_start_frame] * len(songs), temperature, note_frames_of)
        for index, notes in zip(songs, window_notes):
            notes_per_song[index] += [note for note in notes if note.frame < len(song_mels[index])]

    return notes_per_song


def playable_note_frames_of(
    song_mels: list[np.ndarray], notes_per_song: list[list[Note]], star_ratings: list[float], songs: list[int], window_start_frame: int,
) -> Callable[[int, np.ndarray], list[int]]:
    """chart_windows' note picker for the window at `window_start_frame` of each of `songs`, one per row."""

    def note_frames_of(row: int, probabilities: np.ndarray) -> list[int]:
        index = songs[row]
        song_frames = min(WINDOW_FRAMES, len(song_mels[index]) - window_start_frame)
        previous = previous_note_frame(notes_per_song[index], window_start_frame)
        return playable_note_frames(onset_peaks(probabilities, ONSET_PEAK_FLOOR), star_ratings[index], song_frames, previous)

    return note_frames_of


def previous_note_frame(notes: list[Note], window_start_frame: int) -> int | None:
    """The last note's start, counted from the window start; None before the first note."""
    if not notes:
        return None
    return notes[-1].frame - window_start_frame


def song_windows(song_mels: list[np.ndarray]) -> list[tuple[int, list[int]]]:
    """Each window start, with the songs still playing there."""
    longest_song_frames = max(len(song_mel) for song_mel in song_mels)
    return [
        (window_start_frame, [index for index, song_mel in enumerate(song_mels) if window_start_frame < len(song_mel)])
        for window_start_frame in range(0, longest_song_frames, WINDOW_FRAMES)
    ]


def window_mels(model: ChartModel, song_mels: list[np.ndarray], songs: list[int], window_start_frame: int) -> torch.Tensor:
    device = next(model.parameters()).device
    return torch.from_numpy(np.stack([mel_window(song_mels[index], window_start_frame) for index in songs])).to(device)


@dataclass
class OnsetCounts:
    matched: int = 0
    predicted: int = 0
    reference: int = 0

    def add(self, predicted_frames: list[int], reference_frames: list[int]) -> None:
        self.matched += count_matched_onsets(predicted_frames, reference_frames)
        self.predicted += len(predicted_frames)
        self.reference += len(reference_frames)

    def f1(self) -> float:
        if self.predicted + self.reference == 0:
            return 1.0
        return 2 * self.matched / (self.predicted + self.reference)

    def density_ratio(self) -> float:
        if self.reference == 0:
            return math.inf
        return self.predicted / self.reference


def count_matched_onsets(predicted_frames: list[int], reference_frames: list[int]) -> int:
    """Greedy one-to-one matching of sorted onsets within ONSET_TOLERANCE_FRAMES (±50 ms)."""
    predicted_sorted = sorted(predicted_frames)
    reference_sorted = sorted(reference_frames)
    predicted_index = 0
    reference_index = 0
    matched = 0

    while predicted_index < len(predicted_sorted) and reference_index < len(reference_sorted):
        difference = predicted_sorted[predicted_index] - reference_sorted[reference_index]
        if abs(difference) <= ONSET_TOLERANCE_FRAMES:
            matched += 1
            predicted_index += 1
            reference_index += 1
        elif difference < 0:
            predicted_index += 1
        else:
            reference_index += 1

    return matched
