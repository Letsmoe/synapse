"""osu! hit objects to game notes.

    circle                        -> TAP, or FLICK when it carries a finish (crash cymbal) hitsound
    slider travelling sideways    -> CHAIN along its path
    other slider                  -> HOLD
    slider too short to hold      -> TAP / FLICK like a circle
    spinner                       -> HOLD in the middle

osu! has no swipe, so flicks stand in for accents: mappers put the finish hitsound on
crashes and section starts, where a flick belongs.
"""

from synapse_model.config import FRAMES_PER_SECOND
from synapse_model.osu_beatmap import HITSOUND_FINISH, PLAYFIELD_WIDTH, OsuBeatmap, OsuObject, OsuObjectKind
from synapse_model.tokens import Note, NoteType

# A slider whose path covers this share of the playfield's width is a drag, not a hold.
CHAIN_MIN_TRAVEL = 100 / PLAYFIELD_WIDTH
MIN_SUSTAIN_SECONDS = 0.1
TRAVEL_SAMPLES = 16


def notes_from_osu(beatmap: OsuBeatmap) -> list[Note]:
    return [note_from_object(osu_object) for osu_object in beatmap.objects]


def note_from_object(osu_object: OsuObject) -> Note:
    frame = round(osu_object.time_ms / 1000 * FRAMES_PER_SECOND)
    duration_seconds = (osu_object.end_ms - osu_object.time_ms) / 1000
    duration_frames = round(duration_seconds * FRAMES_PER_SECOND)
    x = normalized(osu_object.x)

    if osu_object.kind == OsuObjectKind.CIRCLE or duration_seconds < MIN_SUSTAIN_SECONDS:
        return Note(frame, instant_type(osu_object), x, 0)
    if osu_object.kind == OsuObjectKind.SPINNER:
        return Note(frame, NoteType.HOLD, 0.5, duration_frames)
    if horizontal_travel(osu_object) >= CHAIN_MIN_TRAVEL:
        path_x = tuple(normalized(osu_object.x_at(progress)) for progress in (0.0, 0.5, 1.0))
        return Note(frame, NoteType.CHAIN, path_x[0], duration_frames, path_x)
    return Note(frame, NoteType.HOLD, x, duration_frames)


def instant_type(osu_object: OsuObject) -> NoteType:
    if osu_object.hitsound & HITSOUND_FINISH:
        return NoteType.FLICK
    return NoteType.TAP


def horizontal_travel(osu_object: OsuObject) -> float:
    xs = [normalized(osu_object.x_at(step / TRAVEL_SAMPLES)) for step in range(TRAVEL_SAMPLES + 1)]
    return max(xs) - min(xs)


def normalized(osu_x: float) -> float:
    return min(1.0, max(0.0, osu_x / PLAYFIELD_WIDTH))
