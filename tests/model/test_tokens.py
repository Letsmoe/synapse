from synapse_model.config import DURATION_STEP_FRAMES, MAX_SEQUENCE_TOKENS, WINDOW_FRAMES
from synapse_model.tokens import (
    CHAIN,
    DURATION_BASE,
    EOS,
    FLICK,
    HOLD,
    PAST_TIME_BASE,
    SEP,
    TAP,
    TIME_BASE,
    X_BASE,
    Note,
    NoteGrammar,
    NoteType,
    decode_window,
    encode_window,
    prompt_tokens,
    x_to_bin,
)

WINDOW_START = 2 * WINDOW_FRAMES


def test_window_round_trips_every_note_type():
    notes = [
        Note(WINDOW_START + 10, NoteType.TAP, 0.53, 0),
        Note(WINDOW_START + 90, NoteType.FLICK, 0.3, 0),
        Note(WINDOW_START + 250, NoteType.HOLD, 0.1, 10 * DURATION_STEP_FRAMES),
        Note(WINDOW_START + 400, NoteType.CHAIN, 0.1, 20 * DURATION_STEP_FRAMES, (0.1, 0.5, 0.9)),
    ]

    tokens, separator_index = encode_window(notes, WINDOW_START, star_rating=3.2)
    decoded = decode_window(tokens, WINDOW_START)

    assert tokens[separator_index] == SEP
    assert tokens[-1] == EOS
    assert [(note.frame, note.note_type, note.duration_frames) for note in decoded] == [
        (WINDOW_START + 10, NoteType.TAP, 0),
        (WINDOW_START + 90, NoteType.FLICK, 0),
        (WINDOW_START + 250, NoteType.HOLD, 10 * DURATION_STEP_FRAMES),
        (WINDOW_START + 400, NoteType.CHAIN, 20 * DURATION_STEP_FRAMES),
    ]
    assert abs(decoded[0].x - 0.53) < 1 / 16
    assert all(abs(decoded_x - wanted_x) < 1 / 16 for decoded_x, wanted_x in zip(decoded[3].path_x, (0.1, 0.5, 0.9)))


def test_sequence_cut_mid_chain_drops_the_unfinished_chain():
    notes = [Note(WINDOW_START + 10, NoteType.TAP, 0.5, 0), Note(WINDOW_START + 20, NoteType.CHAIN, 0.1, 50, (0.1, 0.5, 0.9))]
    tokens, _ = encode_window(notes, WINDOW_START, star_rating=3.0)

    decoded = decode_window(tokens[:-3], WINDOW_START)

    assert [note.note_type for note in decoded] == [NoteType.TAP]


def test_previous_window_notes_become_past_context():
    past_note = Note(WINDOW_START - 30, NoteType.TAP, 0.5, 0)
    too_old_note = Note(WINDOW_START - WINDOW_FRAMES - 1, NoteType.TAP, 0.5, 0)

    tokens, separator_index = encode_window([too_old_note, past_note], WINDOW_START, star_rating=2.0)

    assert tokens[2:separator_index] == [PAST_TIME_BASE + WINDOW_FRAMES - 30, TAP, X_BASE + x_to_bin(0.5)]
    assert tokens[separator_index + 1 :] == [EOS]


def test_prompt_drops_oldest_past_notes_to_fit_budget():
    past_notes = [Note(WINDOW_START - WINDOW_FRAMES + frame, NoteType.TAP, 0.5, 0) for frame in range(0, 600, 10)]

    prompt = prompt_tokens(past_notes, WINDOW_START, star_rating=4.0, budget=20)
    past_times = [token - PAST_TIME_BASE for token in prompt if PAST_TIME_BASE <= token < TIME_BASE]

    assert len(prompt) <= 20
    assert prompt[-1] == SEP
    assert past_times == [590 - 10 * index for index in reversed(range(len(past_times)))]


def test_overfull_window_is_rejected():
    notes = [Note(WINDOW_START + frame, NoteType.TAP, 0.5, 0) for frame in range(0, WINDOW_FRAMES, 2)]

    assert len(notes) * 3 > MAX_SEQUENCE_TOKENS // 2
    assert encode_window(notes, WINDOW_START, star_rating=8.0) is None


def test_grammar_spells_out_a_chain_then_moves_to_the_next_given_time():
    grammar = NoteGrammar([100, 180])

    grammar.advance(TIME_BASE + 100)
    assert grammar.allowed_tokens() == [TAP, FLICK, HOLD, CHAIN]
    grammar.advance(CHAIN)
    expected_parts = [X_BASE, DURATION_BASE, X_BASE, X_BASE]
    for part_base in expected_parts:
        assert grammar.allowed_tokens()[0] == part_base
        assert EOS not in grammar.allowed_tokens()
        grammar.advance(part_base)

    assert grammar.allowed_tokens() == [TIME_BASE + 180]


def test_grammar_constants_survive_repeated_notes():
    grammar = NoteGrammar([5, 5, 5, 6])

    for _ in range(3):
        grammar.advance(TIME_BASE + 5)
        grammar.advance(HOLD)
        grammar.advance(X_BASE)
        grammar.advance(DURATION_BASE)

    grammar.advance(TIME_BASE + 6)
    grammar.advance(HOLD)
    assert grammar.allowed_tokens()[0] == X_BASE
