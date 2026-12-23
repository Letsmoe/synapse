import random

import numpy as np
import pytest

from synapse_model.config import ENCODER_INPUT_FRAMES, MARGIN_FRAMES, MEL_BANDS, WINDOW_FRAMES
from synapse_model.dataset import (
    SILENCE,
    MelStore,
    PreparedChart,
    TempoStretch,
    TrainingWindows,
    augment_spectrum,
    mask_stripes,
    shift_bands,
)
from synapse_model.tokens import PAST_TIME_BASE, TIME_BASE, Note, NoteType, decode_window, encode_window

WINDOW_START = 2 * WINDOW_FRAMES
SONG_FRAMES = 6 * WINDOW_FRAMES


def song_with_clicks(click_frames: list[int]) -> np.ndarray:
    song = np.full((SONG_FRAMES, MEL_BANDS), SILENCE, dtype=np.float32)
    song[click_frames] = 0.0
    return song


def window_frame_of_loudest_audio(mel: np.ndarray) -> int:
    return int(np.argmax(mel[:, 0])) - MARGIN_FRAMES


@pytest.mark.parametrize("factor", [0.9, 1.0, 1.1])
def test_stretched_note_lands_on_its_stretched_audio(factor):
    click_frame = WINDOW_START + 300
    stretch = TempoStretch(WINDOW_START, factor)

    mel = stretch.mel(song_with_clicks([click_frame]))
    tokens, _ = encode_window(stretch.notes([Note(click_frame, NoteType.TAP, 0.5, 0)]), WINDOW_START, star_rating=3.0)
    decoded = decode_window(tokens, WINDOW_START)

    assert mel.shape == (ENCODER_INPUT_FRAMES, MEL_BANDS)
    assert len(decoded) == 1
    assert abs(window_frame_of_loudest_audio(mel) - (decoded[0].frame - WINDOW_START)) <= 1


def test_faster_tempo_pulls_later_notes_into_the_window():
    late_note = Note(WINDOW_START + 850, NoteType.TAP, 0.5, 0)
    stretch = TempoStretch(WINDOW_START, 1.1)

    mel = stretch.mel(song_with_clicks([late_note.frame]))
    tokens, _ = encode_window(stretch.notes([late_note]), WINDOW_START, star_rating=3.0)
    decoded = decode_window(tokens, WINDOW_START)

    assert decode_window(encode_window([late_note], WINDOW_START, star_rating=3.0)[0], WINDOW_START) == []
    assert len(decoded) == 1
    assert abs(window_frame_of_loudest_audio(mel) - (decoded[0].frame - WINDOW_START)) <= 1
    assert 0 < decoded[0].frame - WINDOW_START < WINDOW_FRAMES


def test_slower_tempo_pushes_notes_out_of_the_window_and_past_context():
    window_note = Note(WINDOW_START + 750, NoteType.TAP, 0.5, 0)
    old_past_note = Note(WINDOW_START - 760, NoteType.TAP, 0.5, 0)

    tokens, separator_index = encode_window(TempoStretch(WINDOW_START, 0.9).notes([old_past_note, window_note]), WINDOW_START, 3.0)

    assert tokens[2:separator_index] == []
    assert decode_window(tokens, WINDOW_START) == []


def test_past_context_and_durations_stretch_with_the_audio():
    past_note = Note(WINDOW_START - 850, NoteType.TAP, 0.5, 0)
    hold = Note(WINDOW_START + 100, NoteType.HOLD, 0.5, 110)
    stretch = TempoStretch(WINDOW_START, 1.1)

    tokens, separator_index = encode_window(stretch.notes([past_note, hold]), WINDOW_START, star_rating=3.0)
    past_frame = tokens[2] - PAST_TIME_BASE - WINDOW_FRAMES
    decoded = decode_window(tokens, WINDOW_START)

    assert separator_index == 5
    assert past_frame == pytest.approx(-850 / 1.1, abs=1)
    assert tokens[separator_index + 1] - TIME_BASE == pytest.approx(100 / 1.1, abs=1)
    assert decoded[0].duration_frames == 100


def test_stretch_at_the_song_start_pads_with_silence():
    mel = TempoStretch(-MARGIN_FRAMES, 1.1).mel(song_with_clicks([500]))

    assert mel.shape == (ENCODER_INPUT_FRAMES, MEL_BANDS)
    assert np.all(mel[:10] == SILENCE)


def test_pitch_shift_moves_bands_and_repeats_the_edge():
    mel = np.tile(np.arange(MEL_BANDS, dtype=np.float32), (ENCODER_INPUT_FRAMES, 1))

    up = shift_bands(mel, 2)
    down = shift_bands(mel, -2)

    assert up.shape == mel.shape
    assert list(up[0, :4]) == [0, 0, 0, 1]
    assert up[0, MEL_BANDS - 1] == MEL_BANDS - 3
    assert list(down[0, -3:]) == [MEL_BANDS - 1, MEL_BANDS - 1, MEL_BANDS - 1]
    assert down[0, 0] == 2


def test_masks_silence_whole_stripes_and_keep_the_shape():
    random.seed(3)
    mel = np.zeros((ENCODER_INPUT_FRAMES, MEL_BANDS), dtype=np.float32)

    band_masked = mask_stripes(mel, 1, mask_count=2, max_width=8)
    frame_masked = mask_stripes(mel, 0, mask_count=2, max_width=20)

    assert band_masked.shape == mel.shape
    assert frame_masked.shape == mel.shape
    assert 0 < np.count_nonzero(np.all(band_masked == SILENCE, axis=0)) <= 16
    assert np.all(np.any(band_masked == SILENCE, axis=0) == np.all(band_masked == SILENCE, axis=0))
    assert 0 < np.count_nonzero(np.all(frame_masked == SILENCE, axis=1)) <= 40
    assert np.all(mel == 0)


def test_augmented_spectrum_keeps_shape_and_type():
    random.seed(0)
    mel = np.random.default_rng(0).standard_normal((ENCODER_INPUT_FRAMES, MEL_BANDS)).astype(np.float32)

    augmented = augment_spectrum(mel)

    assert augmented.shape == mel.shape
    assert augmented.dtype == np.float32
    assert augmented.min() >= SILENCE


@pytest.mark.parametrize("augment", [True, False])
def test_training_windows_hold_full_encoder_inputs(tmp_path, augment):
    random.seed(1)
    np.save(tmp_path / "7.npy", song_with_clicks([100 * beat for beat in range(1, 40)]))
    notes = [Note(100 * beat, NoteType.TAP, 0.5, 0) for beat in range(1, 40)]
    chart = PreparedChart(set_id=7, star_rating=3.0, frame_count=SONG_FRAMES, notes=notes)

    windows = TrainingWindows([chart], MelStore(tmp_path), windows_per_epoch=8, augment=augment)
    examples = [windows[index] for index in range(len(windows))]

    assert all(example.mel.shape == (ENCODER_INPUT_FRAMES, MEL_BANDS) for example in examples)
    assert all(example.mel.dtype == np.float32 for example in examples)
