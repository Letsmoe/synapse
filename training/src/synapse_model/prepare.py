"""Turns scraped beatmap sets into training data.

Input, per set (scraper/osu): set.json, the song, and the original <beatmapId>.osu per difficulty.
Output in `out_dir`:
    mels/<setId>.npy  log-mel frames of the song, float16, (frames, MEL_BANDS)
    index.json        every difficulty's notes (frame, type, x, duration, chain path) and star
                      rating, the validation split, and per-band mel statistics
"""

import json
import zlib
from pathlib import Path

import numpy as np
import torch
from tqdm import tqdm

from synapse_model.audio import compute_log_mel, decode_audio
from synapse_model.config import FRAMES_PER_SECOND, SAMPLE_RATE
from synapse_model.osu_beatmap import parse_osu
from synapse_model.osu_notes import notes_from_osu
from synapse_model.tokens import NoteType

SET_MANIFEST_FILE = "set.json"


def prepare_dataset(source_dir: Path, out_dir: Path, validation_percent: int, min_favourites: int) -> None:
    mel_dir = out_dir / "mels"
    mel_dir.mkdir(parents=True, exist_ok=True)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    all_set_dirs = sorted(path.parent for path in source_dir.glob(f"*/{SET_MANIFEST_FILE}"))
    set_dirs = [set_dir for set_dir in all_set_dirs if is_popular_enough(set_dir, min_favourites)]
    print(f"{len(set_dirs)} of {len(all_set_dirs)} sets have at least {min_favourites} favourites")
    charts: list[dict] = []
    failures: list[str] = []

    for set_dir in tqdm(set_dirs, desc="sets", unit="set"):
        try:
            charts += prepare_set(set_dir, mel_dir, device)
        except Exception as error:
            failures.append(f"{set_dir.name}: {error}")

    for failure in failures:
        print(f"skipped {failure}")

    for chart in charts:
        chart["validation"] = is_validation_set(chart["set_id"], validation_percent)

    index = {"charts": charts, "mel_statistics": mel_statistics(mel_dir, charts)}
    (out_dir / "index.json").write_text(json.dumps(index))
    print_summary(charts, failures)


def is_popular_enough(set_dir: Path, min_favourites: int) -> bool:
    """Sets scraped before favourites were recorded have none, and count as unpopular unless the bar is 0."""
    if min_favourites <= 0:
        return True

    manifest = json.loads((set_dir / SET_MANIFEST_FILE).read_text())
    favourites = manifest.get("favouriteCount")
    return favourites is not None and favourites >= min_favourites


def prepare_set(set_dir: Path, mel_dir: Path, device: torch.device) -> list[dict]:
    manifest = json.loads((set_dir / SET_MANIFEST_FILE).read_text())
    mel_path = mel_dir / f"{manifest['setId']}.npy"

    if not mel_path.exists():
        samples = decode_audio(set_dir / manifest["audioFile"], SAMPLE_RATE)
        np.save(mel_path, compute_log_mel(samples, device).astype(np.float16))

    frame_count = np.load(mel_path, mmap_mode="r").shape[0]
    return [chart_entry(set_dir, manifest, difficulty, frame_count) for difficulty in manifest["difficulties"]]


def chart_entry(set_dir: Path, manifest: dict, difficulty: dict, frame_count: int) -> dict:
    beatmap = parse_osu((set_dir / f"{difficulty['beatmapId']}.osu").read_text(encoding="utf-8", errors="replace"))
    notes = [note for note in notes_from_osu(beatmap) if 0 <= note.frame < frame_count]

    return {
        "set_id": manifest["setId"],
        "beatmap_id": difficulty["beatmapId"],
        "title": f"{manifest['artist']} - {manifest['title']} [{difficulty['version']}]",
        "audio_path": str((set_dir / manifest["audioFile"]).resolve()),
        "star_rating": difficulty["starRating"],
        "favourites": manifest.get("favouriteCount"),
        "frame_count": frame_count,
        "notes": [[note.frame, int(note.note_type), note.x, note.duration_frames, list(note.path_x)] for note in notes],
    }


def is_validation_set(set_id: int, validation_percent: int) -> bool:
    """Split by set, not chart, so no song is heard in both training and validation."""
    return zlib.crc32(str(set_id).encode()) % 100 < validation_percent


def mel_statistics(mel_dir: Path, charts: list[dict]) -> dict:
    training_set_ids = sorted({chart["set_id"] for chart in charts if not chart["validation"]})
    band_sums = None
    band_square_sums = None
    frame_total = 0

    for set_id in training_set_ids:
        frames = np.load(mel_dir / f"{set_id}.npy").astype(np.float64)
        band_sums = accumulate(band_sums, frames.sum(axis=0))
        band_square_sums = accumulate(band_square_sums, (frames * frames).sum(axis=0))
        frame_total += len(frames)

    mean = band_sums / frame_total
    standard_deviation = np.sqrt(np.maximum(band_square_sums / frame_total - mean * mean, 1e-8))
    return {"mean": mean.tolist(), "std": standard_deviation.tolist()}


def accumulate(total: np.ndarray | None, addition: np.ndarray) -> np.ndarray:
    if total is None:
        return addition
    return total + addition


def print_summary(charts: list[dict], failures: list[str]) -> None:
    validation_charts = [chart for chart in charts if chart["validation"]]
    note_total = sum(len(chart["notes"]) for chart in charts)
    hours = sum(chart["frame_count"] for chart in charts) / FRAMES_PER_SECOND / 3600

    print(f"{len(charts)} charts ({len(validation_charts)} validation), {note_total} notes, {hours:.1f} h of charted audio")
    print(f"{len(failures)} sets skipped")
    print_type_counts(charts)


def print_type_counts(charts: list[dict]) -> None:
    counts = {note_type: 0 for note_type in NoteType}
    for chart in charts:
        for note in chart["notes"]:
            counts[NoteType(note[1])] += 1
    print("note types: " + ", ".join(f"{note_type.name.lower()} {count}" for note_type, count in counts.items()))

