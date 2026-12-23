"""Token vocabulary, window encoding and the note grammar used for constrained decoding.

A training sequence for one window:

    BOS DIFFICULTY  (PAST_TIME TYPE X [...])*  SEP  (TIME TYPE X [...])*  EOS

where a note's tail depends on its type:

    TAP   X
    FLICK X
    HOLD  X DURATION
    CHAIN X DURATION X_MIDDLE X_END    (x at the chain's start, middle and end)

Times count mel frames from the window start. Past notes are the notes of the
WINDOW_FRAMES before the window, so the decoder attends to the most recent stretch of
chart.
"""

from dataclasses import dataclass
from enum import IntEnum

from synapse_model.config import (
    DIFFICULTY_BUCKETS,
    DURATION_STEP_FRAMES,
    MAX_DURATION_STEPS,
    MAX_SEQUENCE_TOKENS,
    WINDOW_FRAMES,
    X_BINS,
)

PAD = 0
BOS = 1
EOS = 2
SEP = 3
DIFFICULTY_BASE = 4
PAST_TIME_BASE = DIFFICULTY_BASE + DIFFICULTY_BUCKETS
TIME_BASE = PAST_TIME_BASE + WINDOW_FRAMES
TAP = TIME_BASE + WINDOW_FRAMES
FLICK = TAP + 1
HOLD = TAP + 2
CHAIN = TAP + 3
X_BASE = TAP + 4
DURATION_BASE = X_BASE + X_BINS
VOCABULARY_SIZE = DURATION_BASE + MAX_DURATION_STEPS


class NoteType(IntEnum):
    """Numbered like the game's NoteType enum."""

    TAP = 0
    FLICK = 1
    HOLD = 2
    CHAIN = 3


TYPE_TOKEN = {NoteType.TAP: TAP, NoteType.FLICK: FLICK, NoteType.HOLD: HOLD, NoteType.CHAIN: CHAIN}
TYPE_OF_TOKEN = {token: note_type for note_type, token in TYPE_TOKEN.items()}


@dataclass(frozen=True)
class Note:
    """A chart note in mel frames from the song start (10 ms steps).

    A chain's path_x is its x at its start, middle and end; other notes leave it empty.
    """

    frame: int
    note_type: NoteType
    x: float
    duration_frames: int
    path_x: tuple[float, ...] = ()


def difficulty_token(star_rating: float) -> int:
    bucket = min(DIFFICULTY_BUCKETS - 1, max(0, int(star_rating)))
    return DIFFICULTY_BASE + bucket


def x_to_bin(x: float) -> int:
    return min(X_BINS - 1, max(0, int(x * X_BINS)))


def bin_to_x(x_bin: int) -> float:
    return (x_bin + 0.5) / X_BINS


def duration_to_steps(duration_frames: int) -> int:
    steps = round(duration_frames / DURATION_STEP_FRAMES)
    return min(MAX_DURATION_STEPS, max(1, steps))


def note_tokens(note: Note, frame_in_window: int, time_base: int) -> list[int]:
    tokens = [time_base + frame_in_window, TYPE_TOKEN[note.note_type], X_BASE + x_to_bin(note.x)]

    if note.note_type in (NoteType.HOLD, NoteType.CHAIN):
        tokens.append(DURATION_BASE + duration_to_steps(note.duration_frames) - 1)
    if note.note_type == NoteType.CHAIN:
        tokens += [X_BASE + x_to_bin(note.path_x[1]), X_BASE + x_to_bin(note.path_x[2])]
    return tokens


def notes_between(notes: list[Note], start_frame: int, end_frame: int) -> list[Note]:
    return [note for note in notes if start_frame <= note.frame < end_frame]


def past_tokens(notes: list[Note], window_start_frame: int) -> list[int]:
    past_start_frame = window_start_frame - WINDOW_FRAMES
    tokens: list[int] = []

    for note in notes_between(notes, past_start_frame, window_start_frame):
        tokens += note_tokens(note, note.frame - past_start_frame, PAST_TIME_BASE)

    return tokens


def prompt_tokens(notes: list[Note], window_start_frame: int, star_rating: float, budget: int) -> list[int]:
    """BOS, difficulty, the past notes and SEP. Past notes are dropped oldest first to fit `budget`."""
    context = past_tokens(notes, window_start_frame)

    while len(context) + 3 > budget:
        context = drop_first_note(context)

    return [BOS, difficulty_token(star_rating)] + context + [SEP]


def drop_first_note(context: list[int]) -> list[int]:
    for position in range(1, len(context)):
        if PAST_TIME_BASE <= context[position] < TIME_BASE:
            return context[position:]
    return []


def encode_window(notes: list[Note], window_start_frame: int, star_rating: float) -> tuple[list[int], int] | None:
    """The token sequence and the index of SEP; the loss covers everything after SEP.

    None when the window alone holds more than half the token budget.
    """
    target: list[int] = []
    for note in notes_between(notes, window_start_frame, window_start_frame + WINDOW_FRAMES):
        target += note_tokens(note, note.frame - window_start_frame, TIME_BASE)
    target.append(EOS)

    if len(target) > MAX_SEQUENCE_TOKENS // 2:
        return None

    prompt = prompt_tokens(notes, window_start_frame, star_rating, MAX_SEQUENCE_TOKENS - len(target))
    return prompt + target, len(prompt) - 1


def decode_window(tokens: list[int], window_start_frame: int) -> list[Note]:
    """The notes after SEP in a (generated) sequence. An incomplete trailing note is dropped."""
    notes: list[Note] = []
    position = tokens.index(SEP) + 1

    while position + 2 < len(tokens) and is_time(tokens[position]):
        note, position = read_note(tokens, position, window_start_frame)
        if note is None:
            break
        notes.append(note)

    return notes


TAIL_LENGTH = {TAP: 0, FLICK: 0, HOLD: 1, CHAIN: 3}


def read_note(tokens: list[int], position: int, window_start_frame: int) -> tuple[Note | None, int]:
    """The note starting at `position` and the position after it; None when the sequence ends mid-note."""
    frame = window_start_frame + tokens[position] - TIME_BASE
    type_token = tokens[position + 1]
    x = bin_to_x(tokens[position + 2] - X_BASE)
    tail = tokens[position + 3 : position + 3 + TAIL_LENGTH.get(type_token, 0)]

    if type_token not in TAIL_LENGTH or len(tail) < TAIL_LENGTH[type_token]:
        return None, position
    if type_token in (TAP, FLICK):
        return Note(frame, TYPE_OF_TOKEN[type_token], x, 0), position + 3

    duration_frames = (tail[0] - DURATION_BASE + 1) * DURATION_STEP_FRAMES
    if type_token == HOLD:
        return Note(frame, NoteType.HOLD, x, duration_frames), position + 4

    path_x = (x, bin_to_x(tail[1] - X_BASE), bin_to_x(tail[2] - X_BASE))
    return Note(frame, NoteType.CHAIN, x, duration_frames, path_x), position + 6


def is_time(token: int) -> bool:
    return TIME_BASE <= token < TIME_BASE + WINDOW_FRAMES


def is_duration(token: int) -> bool:
    return DURATION_BASE <= token < DURATION_BASE + MAX_DURATION_STEPS


class NoteGrammar:
    """Tracks where a generated window is inside the note grammar and lists the tokens allowed next.

    Note times are given (frames from the window start, in order): each note starts with the
    next of them, and the window ends once they are used up.
    """

    def __init__(self, note_frames: list[int]) -> None:
        self.remaining_frames = list(note_frames)
        self.pending: list[str] = []

    def allowed_tokens(self) -> list[int]:
        if self.pending:
            return ALLOWED_BY_PART[self.pending[0]]
        if self.remaining_frames:
            return [TIME_BASE + self.remaining_frames[0]]
        return [EOS]

    def advance(self, token: int) -> None:
        if token == EOS:
            return
        if not self.pending:
            self.remaining_frames.pop(0)
            self.pending = ["type"]
            return

        part = self.pending.pop(0)
        if part == "type":
            self.pending = list(NOTE_PARTS_AFTER_TYPE[token])


ALLOWED_BY_PART = {
    "type": [TAP, FLICK, HOLD, CHAIN],
    "x": list(range(X_BASE, X_BASE + X_BINS)),
    "duration": list(range(DURATION_BASE, DURATION_BASE + MAX_DURATION_STEPS)),
}
NOTE_PARTS_AFTER_TYPE = {
    TAP: ["x"],
    FLICK: ["x"],
    HOLD: ["x", "duration"],
    CHAIN: ["x", "duration", "x", "x"],
}
