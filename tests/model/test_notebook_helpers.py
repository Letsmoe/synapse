import json

import matplotlib

matplotlib.use("Agg")

from synapse_model import notebook_helpers as helpers
from synapse_model.evaluate import TemperatureScore
from synapse_model.generate import OnsetCounts


def write_set(directory, favourites, genre):
    directory.mkdir()
    manifest = {"difficulties": [{"beatmapId": 1}], "genre": genre}
    if favourites is not None:
        manifest["favouriteCount"] = favourites
    (directory / "set.json").write_text(json.dumps(manifest))


def test_scraped_summary_counts_sets_with_and_without_favourites(tmp_path, capsys):
    write_set(tmp_path / "1", 5000, "Anime")
    write_set(tmp_path / "2", None, None)

    sets = helpers.scraped_sets(tmp_path)
    helpers.print_scraped_summary(sets)
    helpers.plot_genres(sets)

    output = capsys.readouterr().out
    assert "2 sets, 2 difficulties" in output
    assert "1 sets have favourites recorded; 1 do not" in output


def test_index_summary_and_star_plot(capsys):
    index = {"charts": [
        {"set_id": 1, "validation": False, "frame_count": 360_000, "star_rating": 3.0, "notes": [[0, 0, 0.5, 0, []], [10, 3, 0.5, 50, [0.1, 0.5, 0.9]]]},
        {"set_id": 2, "validation": True, "frame_count": 360_000, "star_rating": 5.0, "notes": [[0, 1, 0.5, 0, []]]},
    ]}

    helpers.print_index_summary(index)
    helpers.plot_star_ratings(index)

    output = capsys.readouterr().out
    assert "2 charts from 2 songs, 2.0 h" in output
    assert "1 training charts, 1 validation charts" in output


def test_training_curves_skip_metrics_that_were_not_measured(tmp_path):
    (tmp_path / "preview").mkdir()
    steps = [
        {"step": 500, "metrics": {"training_loss": 3.0}},
        {"step": 1000, "metrics": {"training_loss": 2.5, "validation_loss": 2.6, "onset_f1": 0.3, "density_ratio": 0.8}},
    ]
    (tmp_path / "preview" / "steps.json").write_text(json.dumps(steps))

    helpers.plot_training_curves(tmp_path)


def test_evaluation_and_chart_plots_accept_every_note_type():
    counts = OnsetCounts()
    counts.add([100, 200], [100, 205])
    helpers.plot_evaluation([TemperatureScore(0.8, counts)])

    chart = {
        "bpm": 120, "time_base": 480,
        "page_list": [{"start_tick": 0, "end_tick": 1920, "scan_line_direction": -1}],
        "note_list": [
            {"type": 0, "tick": 480, "duration": 0, "x": 0.2},
            {"type": 1, "tick": 960, "duration": 0, "x": 0.4},
            {"type": 2, "tick": 1440, "duration": 480, "x": 0.6},
            {"type": 3, "tick": 0, "duration": 0, "x": 0, "nodes": [{"tick": 1920, "x": 0.2}, {"tick": 2160, "x": 0.8}]},
        ],
    }
    helpers.plot_chart(chart, seconds=30)
