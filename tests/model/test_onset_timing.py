import math

import numpy as np
import pytest
import torch

from synapse_model.config import (
    ENCODER_INPUT_FRAMES,
    FRAMES_PER_SECOND,
    MARGIN_FRAMES,
    MEL_BANDS,
    MAX_NOTE_RATE_SHARE,
    MIN_NOTE_RATE_SHARE,
    ONSET_PEAK_FLOOR,
    ONSET_PEAK_MIN_GAP_FRAMES,
    ONSET_PEAK_THRESHOLD,
    WINDOW_FRAMES,
)
from synapse_model.generate import (
    chart_windows,
    human_note_rate,
    note_spacing_frames,
    onset_peak_frames,
    onset_peaks,
    playable_note_frames,
)
from synapse_model.model import ChartModel, ModelSize
from synapse_model.tokens import BOS, EOS, SEP, TIME_BASE, NoteGrammar, difficulty_token

STRONG = (ONSET_PEAK_THRESHOLD + 1) / 2
WEAK = ONSET_PEAK_THRESHOLD / 2


def tiny_model() -> ChartModel:
    torch.manual_seed(0)
    size = ModelSize(width=32, heads=2, encoder_layers=1, decoder_layers=1, feedforward=64)
    return ChartModel(size, torch.zeros(MEL_BANDS), torch.ones(MEL_BANDS)).eval()


def probabilities_with(peaks: dict[int, float]) -> np.ndarray:
    """Onset probabilities with the given values at frames counted from the window start."""
    probabilities = np.zeros(ENCODER_INPUT_FRAMES, dtype=np.float32)
    for frame, value in peaks.items():
        probabilities[MARGIN_FRAMES + frame] = value
    return probabilities


def test_note_times_are_the_confident_peaks_inside_the_window():
    probabilities = probabilities_with({100: STRONG, 300: WEAK, 500: STRONG, -20: STRONG, WINDOW_FRAMES + 20: STRONG})

    assert onset_peak_frames(probabilities, ONSET_PEAK_THRESHOLD) == [100, 500]


def test_of_two_close_peaks_the_stronger_is_kept():
    gap = ONSET_PEAK_MIN_GAP_FRAMES - 1
    probabilities = probabilities_with({200: STRONG, 200 + gap: STRONG + 0.1, 400: STRONG, 400 + ONSET_PEAK_MIN_GAP_FRAMES: STRONG})

    assert onset_peak_frames(probabilities, ONSET_PEAK_THRESHOLD) == [200 + gap, 400, 400 + ONSET_PEAK_MIN_GAP_FRAMES]


def test_a_plateau_is_one_peak():
    probabilities = probabilities_with({250: STRONG, 251: STRONG, 252: STRONG})

    assert onset_peak_frames(probabilities, ONSET_PEAK_THRESHOLD) == [250]


def test_the_grammar_starts_each_note_at_the_given_times_then_ends():
    grammar = NoteGrammar([40, 90])

    assert grammar.allowed_tokens() == [TIME_BASE + 40]
    grammar.advance(TIME_BASE + 40)
    assert TIME_BASE + 90 not in grammar.allowed_tokens()
    while grammar.pending:
        grammar.advance(grammar.allowed_tokens()[0])
    assert grammar.allowed_tokens() == [TIME_BASE + 90]
    grammar.advance(TIME_BASE + 90)
    while grammar.pending:
        grammar.advance(grammar.allowed_tokens()[0])
    assert grammar.allowed_tokens() == [EOS]


def test_every_onset_peak_becomes_a_note(monkeypatch):
    """No window comes back empty while the onset head hears notes: the decoder cannot end it early."""
    model = tiny_model()
    peaks = probabilities_with({30: STRONG, 260: STRONG, 700: STRONG})
    logits = torch.from_numpy(np.log(peaks + 1e-6) - np.log1p(-peaks + 1e-6))[None].repeat(2, 1)
    monkeypatch.setattr(model, "onset_logits", lambda memory: logits)
    mel = torch.zeros(2, ENCODER_INPUT_FRAMES, MEL_BANDS)
    prompts = [[BOS, difficulty_token(3.0), SEP]] * 2

    notes_per_window = chart_windows(model, mel, [3.0, 3.0], prompts, [0, 800], temperature=1.0, note_frames_of=lambda row, probabilities: onset_peak_frames(probabilities, ONSET_PEAK_THRESHOLD))

    assert [[note.frame for note in notes] for notes in notes_per_window] == [[30, 260, 700], [830, 1060, 1500]]


def test_the_star_rating_changes_what_the_encoder_hears():
    model = tiny_model()
    mel = torch.randn(1, ENCODER_INPUT_FRAMES, MEL_BANDS)

    with torch.no_grad():
        easy = model.encode(mel, torch.tensor([1.5]))
        hard = model.encode(mel, torch.tensor([6.0]))

    assert not torch.allclose(easy, hard)


def test_peaks_at_a_higher_threshold_are_the_lower_thresholds_peaks_that_reach_it():
    probabilities = probabilities_with({100: 0.6, 103: 0.55, 300: 0.8, 302: 0.95, 500: 0.52})

    low = onset_peaks(probabilities, ONSET_PEAK_FLOOR)

    assert [frame for frame, value in low if value >= ONSET_PEAK_THRESHOLD] == onset_peak_frames(probabilities, ONSET_PEAK_THRESHOLD)
    assert [frame for frame, _ in low] == [100, 302, 500]


def test_the_human_note_rate_follows_the_star_rating():
    assert human_note_rate(1.25) == pytest.approx(0.69)
    assert human_note_rate(1.5) == pytest.approx((0.69 + 1.03) / 2)
    assert human_note_rate(20.0) == pytest.approx(5.36)


STARS = 3.0


def expected_notes(window_frames: int = WINDOW_FRAMES) -> float:
    return human_note_rate(STARS) * window_frames / FRAMES_PER_SECOND


def spaced_peaks(values: list[float]) -> list[tuple[int, float]]:
    """One peak per value, spaced far enough apart to all be playable."""
    spacing = note_spacing_frames(STARS)
    return [(index * spacing, value) for index, value in enumerate(values)]


def test_the_spacing_widens_as_the_star_rating_falls():
    assert note_spacing_frames(1.0) > note_spacing_frames(3.0) > note_spacing_frames(6.0) >= ONSET_PEAK_MIN_GAP_FRAMES


def test_a_dense_window_keeps_only_its_strongest_peaks_up_to_the_maximum_rate():
    maximum = math.ceil(MAX_NOTE_RATE_SHARE * expected_notes())
    peaks = spaced_peaks([0.8] * maximum + [0.9] * 5)
    peaks = [(frame, value) for frame, value in peaks if frame < WINDOW_FRAMES]

    frames = playable_note_frames(peaks, STARS, WINDOW_FRAMES, None)

    assert len(frames) == min(maximum, len(peaks))
    assert all(frame in frames for frame, value in peaks if value == 0.9)


def test_a_sparse_window_is_topped_up_with_weaker_peaks_to_the_minimum_rate():
    minimum = math.ceil(MIN_NOTE_RATE_SHARE * expected_notes())
    peaks = spaced_peaks([0.9] * 2 + [0.6] * (minimum + 5))

    frames = playable_note_frames(peaks, STARS, WINDOW_FRAMES, None)

    assert len(frames) == minimum
    assert [frame for frame, value in peaks if value == 0.9] == frames[:2]


def test_confident_peaks_beyond_the_minimum_are_all_kept():
    minimum = math.ceil(MIN_NOTE_RATE_SHARE * expected_notes())
    peaks = spaced_peaks([0.9] * (minimum + 2) + [0.6] * 5)

    assert len(playable_note_frames(peaks, STARS, WINDOW_FRAMES, None)) == minimum + 2


def test_of_two_peaks_closer_than_the_spacing_the_stronger_is_kept():
    spacing = note_spacing_frames(STARS)
    peaks = [(100, 0.8), (100 + spacing - 1, 0.9), (300, 0.8)]

    assert playable_note_frames(peaks, STARS, WINDOW_FRAMES, None) == [100 + spacing - 1, 300]


def test_a_peak_too_close_to_the_previous_windows_last_note_is_dropped():
    spacing = note_spacing_frames(STARS)
    peaks = [(2, 0.9), (spacing, 0.9)]

    assert playable_note_frames(peaks, STARS, WINDOW_FRAMES, previous_note_frame=-3) == [spacing]


def test_peaks_after_the_song_ends_are_ignored():
    peaks = [(10, 0.9), (150, 0.9)]

    assert playable_note_frames(peaks, STARS, 100, None) == [10]
