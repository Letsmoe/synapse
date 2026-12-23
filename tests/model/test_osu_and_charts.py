import math

import pytest

from synapse_model.generate import OnsetCounts, count_matched_onsets
from synapse_model.native_chart import DEFAULT_LIBRARY_PATH, NativeCharter
from synapse_model.osu_beatmap import circular_arc, cut_to_length, parse_osu
from synapse_model.osu_notes import notes_from_osu
from synapse_model.tokens import Note, NoteType

# 120 BPM (500 ms per beat), slider multiplier 1: 100 px of slider take one beat.
OSU_FILE = """osu file format v14

[General]
Mode: 0

[Metadata]
Version:Test
BeatmapID:42

[Difficulty]
SliderMultiplier:1

[TimingPoints]
0,500,4,2,0,60,1,0

[HitObjects]
256,192,1000,1,0,0:0:0:0:
256,192,1500,1,4,0:0:0:0:
100,192,2000,2,0,L|300:192,1,200
256,192,3000,2,0,L|276:192,1,20
256,192,4000,2,0,L|256:292,1,100
256,192,5000,12,0,6000,0:0:0:0:
"""


def test_osu_objects_become_taps_flicks_chains_and_holds():
    beatmap = parse_osu(OSU_FILE)
    notes = notes_from_osu(beatmap)

    assert beatmap.beatmap_id == 42
    assert [note.note_type for note in notes] == [
        NoteType.TAP,
        NoteType.FLICK,
        NoteType.CHAIN,
        NoteType.HOLD,
        NoteType.HOLD,
        NoteType.HOLD,
    ]
    chain = notes[2]
    assert chain.frame == 200
    assert chain.duration_frames == 100
    assert chain.path_x == pytest.approx((100 / 512, 200 / 512, 300 / 512))
    assert notes[5].x == 0.5


def test_repeating_slider_returns_to_its_start():
    slider = parse_osu(OSU_FILE.replace("L|300:192,1,200", "L|300:192,2,200")).objects[2]

    assert slider.x_at(0.5) == pytest.approx(300)
    assert slider.x_at(1.0) == pytest.approx(100)


def test_curves_are_cut_to_the_slider_length():
    arc = circular_arc([(0.0, 0.0), (100.0, 100.0), (200.0, 0.0)])
    cut = cut_to_length(arc, 50)

    assert all(math.dist(point, (100.0, 0.0)) == pytest.approx(100, abs=0.5) for point in arc)
    assert sum(math.dist(first, second) for first, second in zip(cut, cut[1:])) == pytest.approx(50)


@pytest.mark.skipif(not DEFAULT_LIBRARY_PATH.exists(), reason="native library not built; run go-task model:native")
def test_native_chart_keeps_note_types_and_fits_the_tempo():
    beat_frames = 50
    notes = [Note(100 + beat * beat_frames, NoteType.TAP, 0.2 + 0.15 * (beat % 4), 0) for beat in range(40)]
    notes.append(Note(2200, NoteType.CHAIN, 0.1, 80, (0.1, 0.5, 0.9)))
    notes.append(Note(2500, NoteType.FLICK, 0.5, 0))

    chart = NativeCharter().build_chart(notes, duration_seconds=30)
    types = {note["type"] for note in chart["note_list"]}

    assert chart["bpm"] == pytest.approx(120, abs=0.1)
    assert {int(NoteType.TAP), int(NoteType.CHAIN), int(NoteType.FLICK)} <= types
    chain = next(note for note in chart["note_list"] if note["type"] == NoteType.CHAIN)
    assert len(chain["nodes"]) >= 3
    assert chain["nodes"][0]["x"] < chain["nodes"][-1]["x"]


def test_onsets_match_one_to_one_within_fifty_milliseconds():
    assert count_matched_onsets([100, 103, 200], [101, 205, 300]) == 2
    assert count_matched_onsets([100, 101], [100]) == 1


def test_onset_f1_counts_misses_and_extras():
    counts = OnsetCounts()
    counts.add([100, 200, 300, 400], [100, 200])

    assert counts.f1() == 2 * 2 / 6
    assert counts.density_ratio() == 2.0
