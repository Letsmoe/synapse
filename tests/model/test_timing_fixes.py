import random

import torch

from synapse_model.config import ENCODER_INPUT_FRAMES, MARGIN_FRAMES, WINDOW_FRAMES, X_LOSS_WEIGHT
from synapse_model.dataset import TempoStretch, onset_target
from synapse_model.losses import onset_loss, token_loss
from synapse_model.tokens import TIME_BASE, VOCABULARY_SIZE, X_BASE, Note, NoteType, decode_window, encode_window


def one_hot_logits(token: int) -> torch.Tensor:
    logits = torch.full((1, 1, VOCABULARY_SIZE), -10.0)
    logits[0, 0, token] = 10.0
    return logits


def loss_for(predicted_token: int, target_token: int) -> float:
    targets = torch.tensor([[target_token]])
    return float(token_loss(one_hot_logits(predicted_token), targets, torch.ones_like(targets, dtype=torch.bool)))


def test_a_near_miss_in_time_costs_less_than_a_far_one():
    target = TIME_BASE + 400

    exact = loss_for(target, target)
    ten_ms_off = loss_for(target + 1, target)
    far_off = loss_for(target + 200, target)

    # Even against a fully confident wrong guess, the neighbouring frame keeps part of the credit.
    assert exact < ten_ms_off < far_off
    assert far_off - ten_ms_off > 3


def test_x_tokens_weigh_less_than_time_tokens():
    logits = torch.zeros((1, 2, VOCABULARY_SIZE))
    mask = torch.ones((1, 2), dtype=torch.bool)
    time_target = TIME_BASE + 50
    x_target = X_BASE + 3
    logits[0, 0, time_target] = 5.0
    uniform_x_loss = float(token_loss(torch.zeros((1, 1, VOCABULARY_SIZE)), torch.tensor([[x_target]]), torch.ones((1, 1), dtype=torch.bool)))
    time_loss = float(token_loss(logits[:, :1], torch.tensor([[time_target]]), torch.ones((1, 1), dtype=torch.bool)))

    combined = float(token_loss(logits, torch.tensor([[time_target, x_target]]), mask))

    expected = (time_loss + X_LOSS_WEIGHT * uniform_x_loss) / (1 + X_LOSS_WEIGHT)
    assert abs(combined - expected) < 1e-4


def test_onset_target_marks_note_starts_and_their_neighbours():
    window_start = 1000
    notes = [Note(window_start + 50, NoteType.TAP, 0.5, 0), Note(window_start - MARGIN_FRAMES, NoteType.HOLD, 0.5, 20)]

    target = onset_target(notes, window_start)

    assert target.shape == (ENCODER_INPUT_FRAMES,)
    assert target[MARGIN_FRAMES + 50] == 1.0
    assert target[MARGIN_FRAMES + 49] == 0.5 and target[MARGIN_FRAMES + 51] == 0.5
    assert target[0] == 1.0
    assert target.sum() == 1.0 + 1.0 + 0.5 * 3


def test_stretched_onset_targets_line_up_with_the_stretched_tokens():
    random.seed(3)
    window_start = 2000
    notes = [Note(frame, NoteType.TAP, 0.5, 0) for frame in range(window_start - 900, window_start + 1000, 37)]

    for factor in (0.9, 1.1):
        stretch = TempoStretch(window_start, factor)
        stretched = stretch.notes(notes)
        tokens, _ = encode_window(stretched, window_start, 4.0)
        target = onset_target(stretched, window_start)
        window_frames = [note.frame - window_start + MARGIN_FRAMES for note in decode_window(tokens, window_start)]
        assert window_frames
        assert all(target[frame] == 1.0 for frame in window_frames)
        trailing_margin = target[MARGIN_FRAMES + WINDOW_FRAMES :]
        assert trailing_margin.max() == 1.0


def test_onset_loss_prefers_peaks_where_notes_start():
    target = torch.zeros((1, ENCODER_INPUT_FRAMES))
    target[0, 300] = 1.0
    right = torch.full((1, ENCODER_INPUT_FRAMES), -5.0)
    right[0, 300] = 5.0
    wrong = torch.full((1, ENCODER_INPUT_FRAMES), -5.0)
    wrong[0, 320] = 5.0

    assert float(onset_loss(right, target)) < float(onset_loss(wrong, target))


def test_gradients_stay_finite_for_every_token_kind():
    logits = torch.randn((1, 3, VOCABULARY_SIZE), requires_grad=True)
    targets = torch.tensor([[TIME_BASE + 10, X_BASE + 2, 5]])

    token_loss(logits, targets, torch.ones_like(targets, dtype=torch.bool)).backward()

    assert torch.isfinite(logits.grad).all()
