from synapse_model.reference import closest_charts, index_notes, reference_credit
from synapse_model.tokens import NoteType


def chart_with_stars(star_rating: float) -> dict:
    return {"star_rating": star_rating, "notes": []}


def test_each_difficulty_takes_the_nearest_chart_within_reach():
    charts = [chart_with_stars(1.7), chart_with_stars(2.2), chart_with_stars(4.0), chart_with_stars(5.9)]

    chosen = closest_charts(charts)

    assert {difficulty: chart["star_rating"] for difficulty, chart in chosen.items()} == {
        "easy": 1.7,
        "normal": 2.2,
        "hard": 4.0,
        "chaos": 5.9,
    }


def test_a_difficulty_without_a_close_chart_is_left_out():
    chosen = closest_charts([chart_with_stars(1.5)])

    assert list(chosen) == ["easy"]


def test_index_notes_become_model_notes():
    notes = index_notes({"notes": [[120, 3, 0.25, 40, [0.25, 0.5, 0.75]]]})

    assert notes[0].frame == 120
    assert notes[0].note_type == NoteType(3)
    assert notes[0].path_x == (0.25, 0.5, 0.75)


def test_credits_keep_both_versions_of_a_song_in_their_own_folders():
    metadata = {"setId": 7380, "title": "Song", "artist": "Band", "creator": "Mapper", "genre": None}

    credit = reference_credit(metadata, "osu-7380-model", "Band · Synapse model")

    assert credit["audioFile"] == "osu-7380-model/audio.mp3"
    assert credit["coverFile"] == "osu-7380-model/cover.jpg"
    assert credit["genre"] == ""
    assert credit["album"] == "osu! comparison"
