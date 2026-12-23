import json

from synapse_model import bundle
from synapse_model.bundle import bundle_charts, chart_path, encode_chart, missing_difficulties, song_folder, write_chart
from synapse_model.export import model_version
from synapse_model.generate import DIFFICULTY_STARS

# The same chart app/shared/src/commonTest/.../song/BundledSongsTest.kt decodes.
PYTHON_WRITTEN_CHART = """synapse-chart 1
140.0 480 12.5 0.0
2
0 0 0 0 1e-05 0
1 3 480 480 0.36374999999999996 2 480 0 0.9 960 0 0.1
1
0 1920 1
"""

CHART = {
    "bpm": 140.0,
    "time_base": 480,
    "length": 12.5,
    "start_offset_time": 0.0,
    "note_list": [
        {"id": 0, "type": 0, "tick": 0, "duration": 0, "x": 1e-05},
        {
            "id": 1, "type": 3, "tick": 480, "duration": 480, "x": 0.36374999999999996,
            "nodes": [{"tick": 480, "duration": 0, "x": 0.9}, {"tick": 960, "duration": 0, "x": 0.1}],
        },
    ],
    "page_list": [{"start_tick": 0, "end_tick": 1920, "scan_line_direction": 1}],
}

CREDITS = [
    {"title": "Poison", "artist": "Quaro", "audioFile": "quaro-poison/poison.mp3", "coverFile": "quaro-poison/cover.png"},
    {"title": "Hella", "artist": "Broke For Free", "audioFile": "broke-for-free-hella/hella.mp3", "coverFile": "broke-for-free-hella/cover.jpg"},
]


def music_folder(tmp_path):
    music_dir = tmp_path / "music"
    music_dir.mkdir()
    (music_dir / "credits.json").write_text(json.dumps(CREDITS))
    checkpoint = tmp_path / "best.pt"
    checkpoint.write_bytes(b"weights")
    return music_dir, checkpoint


def chart_every_difficulty(version_dir, credit):
    for difficulty in DIFFICULTY_STARS:
        write_chart(chart_path(version_dir, credit, difficulty), CHART)


def test_charts_are_written_in_the_app_chart_format():
    assert encode_chart(CHART) == PYTHON_WRITTEN_CHART


def test_charts_sit_in_the_song_folder_named_by_difficulty(tmp_path):
    assert song_folder(CREDITS[0]) == "quaro-poison"
    assert chart_path(tmp_path, CREDITS[0], "expert") == tmp_path / "quaro-poison" / "expert.chart"


def test_written_chart_counts_as_done_and_leaves_no_temporary_file(tmp_path):
    write_chart(chart_path(tmp_path, CREDITS[0], "easy"), CHART)

    assert missing_difficulties(tmp_path, CREDITS[0]) == ["normal", "hard", "expert", "chaos"]
    assert [path.name for path in (tmp_path / "quaro-poison").iterdir()] == ["easy.chart"]


def test_charts_of_the_current_model_are_kept(tmp_path, monkeypatch):
    music_dir, checkpoint = music_folder(tmp_path)
    out_dir = tmp_path / "charts"
    version_dir = out_dir / model_version(checkpoint)
    for credit in CREDITS:
        chart_every_difficulty(version_dir, credit)

    def fail_if_charting(*arguments):
        raise AssertionError("no song should be charted again")

    monkeypatch.setattr(bundle, "chart_songs", fail_if_charting)

    assert bundle_charts(music_dir, checkpoint, out_dir, temperature=0.8, seed=0) == version_dir
    assert (version_dir / "model_version").read_text() == model_version(checkpoint) + "\n"
    assert (out_dir / "latest").resolve() == version_dir.resolve()


def test_only_songs_missing_a_chart_are_charted(tmp_path, monkeypatch):
    music_dir, checkpoint = music_folder(tmp_path)
    out_dir = tmp_path / "charts"
    chart_every_difficulty(out_dir / model_version(checkpoint), CREDITS[0])
    charted_titles = []

    def record_charting(credits, *arguments):
        charted_titles.extend(credit["title"] for credit in credits)

    monkeypatch.setattr(bundle, "chart_songs", record_charting)
    bundle_charts(music_dir, checkpoint, out_dir, temperature=0.8, seed=0)

    assert charted_titles == ["Hella"]


def test_a_new_model_charts_every_song_again(tmp_path, monkeypatch):
    music_dir, checkpoint = music_folder(tmp_path)
    out_dir = tmp_path / "charts"
    for credit in CREDITS:
        chart_every_difficulty(out_dir / model_version(checkpoint), credit)
    checkpoint.write_bytes(b"retrained weights")
    charted_titles = []

    def record_charting(credits, *arguments):
        charted_titles.extend(credit["title"] for credit in credits)

    monkeypatch.setattr(bundle, "chart_songs", record_charting)
    bundle_charts(music_dir, checkpoint, out_dir, temperature=0.8, seed=0)

    assert charted_titles == ["Poison", "Hella"]
    assert (out_dir / "latest").resolve() == (out_dir / model_version(checkpoint)).resolve()


def test_a_new_onset_threshold_is_a_new_model_version(tmp_path, monkeypatch):
    from synapse_model import export

    _, checkpoint = music_folder(tmp_path)
    version = model_version(checkpoint)

    monkeypatch.setattr(export, "ONSET_PEAK_THRESHOLD", export.ONSET_PEAK_THRESHOLD + 0.05)

    assert model_version(checkpoint) != version
