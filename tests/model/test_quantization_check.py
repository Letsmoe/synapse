import numpy as np

from synapse_model.onnx_charting import sample_allowed
from synapse_model.quantization_check import Agreement, token_negative_log_likelihood
from synapse_model.tokens import Note, NoteType


def test_negative_log_likelihood_is_taken_among_the_allowed_tokens_only():
    logits = np.zeros(10, dtype=np.float32)
    logits[[2, 3]] = [1.0, 2.0]
    logits[7] = 50.0

    expected = -np.log(np.exp(2.0) / (np.exp(1.0) + np.exp(2.0)))
    assert np.isclose(token_negative_log_likelihood(logits, [2, 3], 3), expected)


def test_greedy_sampling_picks_the_best_allowed_token_and_a_forced_token_needs_no_logits():
    logits = np.array([0.0, 5.0, 3.0, 4.0], dtype=np.float32)
    rng = np.random.default_rng(0)

    assert sample_allowed(logits, [2, 3], 0.0, rng) == 3
    assert sample_allowed(logits, [0], 0.8, rng) == 0


def test_agreement_compares_notes_on_the_same_frame():
    float_notes = [Note(10, NoteType.TAP, 0.1, 0), Note(50, NoteType.HOLD, 0.5, 20), Note(90, NoteType.TAP, 0.9, 0)]
    int8_notes = [Note(10, NoteType.TAP, 0.1, 0), Note(50, NoteType.TAP, 0.9, 0), Note(200, NoteType.TAP, 0.2, 0)]
    agreement = Agreement()

    agreement.add(float_notes, int8_notes)

    assert (agreement.same_frame, agreement.same_type, agreement.same_x_bin) == (2, 1, 1)
    assert agreement.onsets.matched == 2
