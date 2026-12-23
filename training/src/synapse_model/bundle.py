"""Charts for the songs the app ships with, generated ahead of time by the trained model.

For every song in `<music>/credits.json` and every difficulty this writes

    <out>/<model version>/<song folder>/<difficulty>.chart

in the app's chart text format (ChartCodec.kt), plus `<out>/<model version>/model_version`.
The model version is the checkpoint's, as export.py records it in manifest.json; `<out>/latest`
links to the newest one. Charts that already exist for that version are kept, so only a new
model or a new song costs generation time.
"""

import json
from pathlib import Path

import torch

from synapse_model.config import SAMPLE_RATE
from synapse_model.generate import DIFFICULTY_STARS
from synapse_model.runs import point_latest_at

CHART_FORMAT_HEADER = "synapse-chart 1"
CHART_SUFFIX = ".chart"


def encode_chart(chart: dict) -> str:
    """The chart as ChartCodec.encode writes it. Note types are NoteType ordinals, as the native generator returns them."""
    lines = [
        CHART_FORMAT_HEADER,
        f"{chart['bpm']!r} {chart['time_base']} {chart['length']!r} {chart['start_offset_time']!r}",
        str(len(chart["note_list"])),
    ]
    lines += [encode_note(note) for note in chart["note_list"]]
    lines.append(str(len(chart["page_list"])))
    lines += [f"{page['start_tick']} {page['end_tick']} {page['scan_line_direction']}" for page in chart["page_list"]]
    return "\n".join(lines) + "\n"


def encode_note(note: dict) -> str:
    nodes = note.get("nodes", [])
    fields = [str(note["id"]), str(note["type"]), str(note["tick"]), str(note["duration"]), repr(float(note["x"])), str(len(nodes))]
    for node in nodes:
        fields += [str(node["tick"]), str(node["duration"]), repr(float(node["x"]))]
    return " ".join(fields)


def song_folder(credit: dict) -> str:
    """The song's folder under music/, which holds its audio and cover."""
    return Path(credit["audioFile"]).parent.name


def chart_path(version_dir: Path, credit: dict, difficulty: str) -> Path:
    return version_dir / song_folder(credit) / f"{difficulty}{CHART_SUFFIX}"


def missing_difficulties(version_dir: Path, credit: dict) -> list[str]:
    return [difficulty for difficulty in DIFFICULTY_STARS if not chart_path(version_dir, credit, difficulty).exists()]


def write_chart(path: Path, chart: dict) -> None:
    """Writes through a temporary file, so an interrupted run never leaves a truncated chart that would count as done."""
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text(encode_chart(chart))
    temporary.replace(path)


def bundle_charts(music_dir: Path, checkpoint: Path, out_dir: Path, temperature: float, seed: int) -> Path:
    """Charts every bundled song at every difficulty it has no chart for yet; returns the model version's folder."""
    from synapse_model.export import model_version

    version = model_version(checkpoint)
    version_dir = out_dir / version
    credits = json.loads((music_dir / "credits.json").read_text())
    pending = [credit for credit in credits if missing_difficulties(version_dir, credit)]
    print(f"model {version}: {len(credits) - len(pending)} of {len(credits)} songs already charted in {version_dir}")
    if pending:
        chart_songs(pending, music_dir, checkpoint, version_dir, temperature, seed)
    version_dir.mkdir(parents=True, exist_ok=True)
    (version_dir / "model_version").write_text(version + "\n")
    point_latest_at(out_dir, version_dir)
    return version_dir


def chart_songs(credits: list[dict], music_dir: Path, checkpoint: Path, version_dir: Path, temperature: float, seed: int) -> None:
    from synapse_model.model import load_checkpoint
    from synapse_model.native_chart import NativeCharter

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model = load_checkpoint(checkpoint, device)
    charter = NativeCharter()
    for credit in credits:
        torch.manual_seed(seed)
        chart_song(model, charter, credit, music_dir, version_dir, temperature)


def chart_song(model, charter, credit: dict, music_dir: Path, version_dir: Path, temperature: float) -> None:
    """Charts the song's missing difficulties in one batch, so they share the song's decoding and log-mel."""
    from synapse_model.audio import compute_log_mel, decode_audio
    from synapse_model.generate import generate_notes_for_songs

    difficulties = missing_difficulties(version_dir, credit)
    samples = decode_audio(music_dir / credit["audioFile"], SAMPLE_RATE)
    mel = compute_log_mel(samples, next(model.parameters()).device)
    star_ratings = [DIFFICULTY_STARS[difficulty] for difficulty in difficulties]
    notes_per_difficulty = generate_notes_for_songs(model, [mel] * len(difficulties), star_ratings, temperature)

    for difficulty, notes in zip(difficulties, notes_per_difficulty):
        chart = charter.build_chart(notes, len(samples) / SAMPLE_RATE)
        write_chart(chart_path(version_dir, credit, difficulty), chart)
        print(f"{song_folder(credit)} {difficulty}: {len(chart['note_list'])} notes at {chart['bpm']:.1f} BPM")
