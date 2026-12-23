"""Full-song evaluation: the model charts whole validation songs window by window, each window
prompted with its own earlier notes (as on the phone), scored by onset F1 against the human
charts at several sampling temperatures.
"""

from dataclasses import dataclass
from pathlib import Path

import numpy as np
import torch

from synapse_model.dataset import MelStore, PreparedChart, load_charts, load_index
from synapse_model.generate import OnsetCounts, generate_notes_for_songs
from synapse_model.model import ChartModel, load_checkpoint

SONGS_PER_BATCH = 16
# Measured on the validation set: the procedural generator on full songs, and human charts
# of adjacent difficulties of the same song scored against each other.
BASELINE_F1 = {"procedural generator": 0.408, "human vs human (adjacent difficulty)": 0.778}


@dataclass(frozen=True)
class EvaluationSettings:
    data_dir: Path
    checkpoint: Path
    temperatures: tuple[float, ...]
    chart_limit: int
    seed: int


@dataclass(frozen=True)
class TemperatureScore:
    temperature: float
    counts: OnsetCounts


def evaluate_checkpoint(settings: EvaluationSettings) -> list[TemperatureScore]:
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model = load_checkpoint(settings.checkpoint, device)
    charts = spread_over_star_ratings(load_charts(load_index(settings.data_dir), validation=True), settings.chart_limit)
    mel_store = MelStore(settings.data_dir / "mels")
    song_mels = [np.asarray(mel_store.song(chart.set_id), dtype=np.float32) for chart in charts]
    print(f"{len(charts)} validation charts, {min_max_stars(charts)} stars, {settings.checkpoint}")

    scores = []
    print("temperature  onset F1  density ratio  notes (model / human)")
    for temperature in settings.temperatures:
        torch.manual_seed(settings.seed)
        scores.append(TemperatureScore(temperature, score_full_songs(model, charts, song_mels, temperature)))
        print_score(scores[-1])

    print_baselines()
    return scores


def spread_over_star_ratings(charts: list[PreparedChart], chart_limit: int) -> list[PreparedChart]:
    """Up to `chart_limit` charts evenly spaced through the charts ordered by star rating."""
    ordered = sorted(charts, key=lambda chart: (chart.star_rating, chart.set_id))
    if chart_limit >= len(ordered):
        return ordered

    positions = np.linspace(0, len(ordered) - 1, chart_limit).round().astype(int)
    return [ordered[position] for position in positions]


@torch.no_grad()
def score_full_songs(model: ChartModel, charts: list[PreparedChart], song_mels: list[np.ndarray], temperature: float) -> OnsetCounts:
    counts = OnsetCounts()
    device_type = next(model.parameters()).device.type

    for batch_start in range(0, len(charts), SONGS_PER_BATCH):
        batch_charts = charts[batch_start : batch_start + SONGS_PER_BATCH]
        star_ratings = [chart.star_rating for chart in batch_charts]
        with torch.autocast(device_type=device_type, dtype=torch.bfloat16):
            notes_per_song = generate_notes_for_songs(model, song_mels[batch_start : batch_start + SONGS_PER_BATCH], star_ratings, temperature)
        for chart, notes in zip(batch_charts, notes_per_song):
            counts.add([note.frame for note in notes], [note.frame for note in chart.notes])

    return counts


def min_max_stars(charts: list[PreparedChart]) -> str:
    star_ratings = [chart.star_rating for chart in charts]
    return f"{min(star_ratings):.1f}-{max(star_ratings):.1f}"


def print_score(score: TemperatureScore) -> None:
    counts = score.counts
    print(f"{score.temperature:11.2f}  {counts.f1():8.3f}  {counts.density_ratio():13.2f}  {counts.predicted} / {counts.reference}")


def print_baselines() -> None:
    for name, f1 in BASELINE_F1.items():
        print(f"baseline onset F1 {f1:.3f}: {name}")
