"""Summaries and plots for notebook.ipynb."""

import json
from collections import Counter
from pathlib import Path

import matplotlib.pyplot as plt
import torch

from synapse_model.native_chart import DEFAULT_LIBRARY_PATH
from synapse_model.tokens import NoteType

NOTE_COLORS = {"tap": "#3fa7f5", "flick": "#f5b83f", "hold": "#4cc27a", "chain": "#a77bf3"}
BASELINES = {"old generator": 0.408, "human vs human": 0.778}


def print_environment() -> None:
    if torch.cuda.is_available():
        print("GPU:", torch.cuda.get_device_name(0))
    else:
        print("GPU: none, training will be slow")

    if DEFAULT_LIBRARY_PATH.exists():
        print("native library: found")
    else:
        print("native library: missing, run `go-task model:native`")


def scraped_sets(source_dir: Path) -> list[dict]:
    return [json.loads(path.read_text()) for path in sorted(source_dir.glob("*/set.json"))]


def print_scraped_summary(sets: list[dict]) -> None:
    with_favourites = [entry for entry in sets if entry.get("favouriteCount") is not None]
    difficulty_total = sum(len(entry["difficulties"]) for entry in sets)

    print(f"{len(sets)} sets, {difficulty_total} difficulties")
    print(f"{len(with_favourites)} sets have favourites recorded; {len(sets) - len(with_favourites)} do not")
    for cutoff in (100, 1000, 5000, 10000):
        count = sum(1 for entry in with_favourites if entry["favouriteCount"] >= cutoff)
        print(f"  at least {cutoff:>5} favourites: {count} sets")


def plot_genres(sets: list[dict]) -> None:
    genres = Counter(entry.get("genre") for entry in sets if entry.get("genre"))
    names, counts = zip(*genres.most_common())

    figure, axis = plt.subplots(figsize=(8, 3))
    axis.barh(names[::-1], counts[::-1], color="#3fa7f5")
    axis.set_title("Sets per genre (sets with favourites recorded)")
    axis.set_xlabel("sets")
    figure.tight_layout()


def print_index_summary(index: dict) -> None:
    charts = index["charts"]
    validation = [chart for chart in charts if chart["validation"]]
    note_types = Counter(NoteType(note[1]).name.lower() for chart in charts for note in chart["notes"])
    hours = sum(chart["frame_count"] for chart in charts) / 100 / 3600

    print(f"{len(charts)} charts from {len({chart['set_id'] for chart in charts})} songs, {hours:.1f} h of charted audio")
    print(f"{len(charts) - len(validation)} training charts, {len(validation)} validation charts")
    print("notes: " + ", ".join(f"{name} {count}" for name, count in note_types.most_common()))


def plot_star_ratings(index: dict) -> None:
    stars = [chart["star_rating"] for chart in index["charts"]]

    figure, axis = plt.subplots(figsize=(8, 2.5))
    axis.hist(stars, bins=30, color="#a77bf3")
    axis.set_title("Charts per star rating")
    axis.set_xlabel("stars")
    figure.tight_layout()


def plot_training_curves(run_dir: Path) -> None:
    """Training loss at every preview step; validation metrics where an evaluation ran."""
    steps = json.loads((run_dir / "preview" / "steps.json").read_text())
    figure, (loss_axis, f1_axis) = plt.subplots(1, 2, figsize=(12, 3.5))

    plot_metric(loss_axis, steps, "training_loss", "training loss")
    plot_metric(loss_axis, steps, "validation_loss", "validation loss")
    loss_axis.set_title("Loss")
    plot_metric(f1_axis, steps, "onset_f1", "onset F1 (windows)")
    plot_metric(f1_axis, steps, "density_ratio", "density ratio")
    f1_axis.axhline(1.0, color="grey", linewidth=0.5)
    f1_axis.set_title("Onset F1 and density")

    for axis in (loss_axis, f1_axis):
        axis.set_xlabel("step")
        axis.legend()
    figure.tight_layout()


def plot_metric(axis, steps: list[dict], name: str, label: str) -> None:
    points = [(step["step"], step["metrics"][name]) for step in steps if name in step["metrics"]]
    if not points:
        return

    step_numbers, values = zip(*points)
    axis.plot(step_numbers, values, marker=".", label=label)


def plot_evaluation(scores: list) -> None:
    """Full-song onset F1 per temperature, against the two baselines."""
    labels = [f"model @ {score.temperature}" for score in scores] + list(BASELINES)
    values = [score.counts.f1() for score in scores] + list(BASELINES.values())
    colors = ["#3fa7f5"] * len(scores) + ["#999999"] * len(BASELINES)

    figure, axis = plt.subplots(figsize=(8, 3))
    axis.barh(labels[::-1], values[::-1], color=colors[::-1])
    axis.set_xlim(0, 1)
    axis.set_title("Onset F1 on full validation songs")
    figure.tight_layout()


def plot_chart(chart: dict, seconds: float) -> None:
    """The first `seconds` of a game-format chart: time across, x up, colour by note type."""
    seconds_per_tick = 60 / (chart["bpm"] * chart["time_base"])
    figure, axis = plt.subplots(figsize=(14, 3))

    for note in chart["note_list"]:
        plot_note(axis, note, seconds_per_tick, seconds)

    for page in chart["page_list"]:
        axis.axvline(page["start_tick"] * seconds_per_tick, color="#dddddd", linewidth=0.6, zorder=0)
    axis.set_xlim(0, seconds)
    axis.set_ylim(0, 1)
    axis.set_xlabel("seconds (grey lines: page turns)")
    axis.set_ylabel("x")
    axis.set_title(f"{len(chart['note_list'])} notes, {chart['bpm']:.1f} BPM")
    figure.tight_layout()


def plot_note(axis, note: dict, seconds_per_tick: float, seconds: float) -> None:
    note_type = NoteType(note["type"]).name.lower()
    color = NOTE_COLORS[note_type]

    if note_type == "chain":
        times = [node["tick"] * seconds_per_tick for node in note["nodes"]]
        axis.plot(times, [node["x"] for node in note["nodes"]], color=color, marker="o", markersize=3)
        return

    start = note["tick"] * seconds_per_tick
    if start > seconds:
        return
    if note_type == "hold":
        axis.plot([start, start + note["duration"] * seconds_per_tick], [note["x"]] * 2, color=color, linewidth=4)

    marker = "o"
    if note_type == "flick":
        marker = "D"
    axis.scatter([start], [note["x"]], color=color, marker=marker, s=30, zorder=3)
