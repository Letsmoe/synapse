"""osu! songs charted twice, by their human mappers and by the model, to compare the two in the app.

For every chosen set and every app difficulty with an osu! chart near its star rating, this writes

    <out>/osu-<set>-mappers/<difficulty>.chart   the human chart
    <out>/osu-<set>-model/<difficulty>.chart     the model's chart at the human chart's star rating

with the song's audio in both folders, plus `<out>/credits.json` in the bundled songs' format, so
`go-task music:reference` can merge them into the app's assets. Both charts go through the same
native layout, so only the notes differ. The songs are copyrighted: these files stay on this machine.
"""

import json
import shutil
from pathlib import Path

import torch

from synapse_model.bundle import write_chart
from synapse_model.config import SAMPLE_RATE
from synapse_model.generate import DIFFICULTY_STARS
from synapse_model.tokens import Note, NoteType

DEFAULT_SET_IDS = [332532, 1455997, 487907, 7380]
MAX_STAR_GAP = 0.6
AUDIO_FILE = "audio.mp3"


def chart_reference_songs(index_path: Path, osu_dir: Path, checkpoint: Path, out_dir: Path, set_ids: list[int], temperature: float, seed: int) -> None:
    from synapse_model.model import load_checkpoint
    from synapse_model.native_chart import NativeCharter

    charts = json.loads(index_path.read_text())["charts"]
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model = load_checkpoint(checkpoint, device)
    charter = NativeCharter()

    if out_dir.exists():
        shutil.rmtree(out_dir)
    credits = []
    for set_id in set_ids:
        set_charts = [chart for chart in charts if chart["set_id"] == set_id]
        if not set_charts:
            raise ValueError(f"set {set_id} is not in {index_path}; run `go-task model:prepare` after downloading it")
        torch.manual_seed(seed)
        metadata = json.loads((osu_dir / str(set_id) / "set.json").read_text())
        credits += chart_reference_song(model, charter, metadata, set_charts, out_dir, temperature)
    (out_dir / "credits.json").write_text(json.dumps(credits, indent=2, ensure_ascii=False) + "\n")


def closest_charts(set_charts: list[dict]) -> dict[str, dict]:
    """Each app difficulty's nearest osu! chart by star rating, if one is within MAX_STAR_GAP."""
    chosen = {}
    for difficulty, stars in DIFFICULTY_STARS.items():
        nearest = min(set_charts, key=lambda chart: abs(chart["star_rating"] - stars))
        if abs(nearest["star_rating"] - stars) <= MAX_STAR_GAP:
            chosen[difficulty] = nearest
    return chosen


def index_notes(chart: dict) -> list[Note]:
    return [Note(frame, NoteType(note_type), x, duration, tuple(path)) for frame, note_type, x, duration, path in chart["notes"]]


def chart_reference_song(model, charter, metadata: dict, set_charts: list[dict], out_dir: Path, temperature: float) -> list[dict]:
    from synapse_model.audio import compute_log_mel, decode_audio
    from synapse_model.generate import generate_notes_for_songs

    chosen = closest_charts(set_charts)
    audio_path = Path(set_charts[0]["audio_path"])
    samples = decode_audio(audio_path, SAMPLE_RATE)
    duration_seconds = len(samples) / SAMPLE_RATE
    mel = compute_log_mel(samples, next(model.parameters()).device)
    star_ratings = [chart["star_rating"] for chart in chosen.values()]
    model_notes = generate_notes_for_songs(model, [mel] * len(chosen), star_ratings, temperature)

    mappers_folder = f"osu-{metadata['setId']}-mappers"
    model_folder = f"osu-{metadata['setId']}-model"
    for folder in (mappers_folder, model_folder):
        (out_dir / folder).mkdir(parents=True)
        shutil.copyfile(audio_path, out_dir / folder / AUDIO_FILE)

    for (difficulty, human_chart), notes in zip(chosen.items(), model_notes):
        human = charter.build_chart(index_notes(human_chart), duration_seconds)
        generated = charter.build_chart(notes, duration_seconds)
        write_chart(out_dir / mappers_folder / f"{difficulty}.chart", human)
        write_chart(out_dir / model_folder / f"{difficulty}.chart", generated)
        print(
            f"{metadata['title']} {difficulty} ({human_chart['star_rating']:.1f}★): "
            f"mappers {len(human['note_list'])} notes at {human['bpm']:.1f} BPM, "
            f"model {len(generated['note_list'])} notes at {generated['bpm']:.1f} BPM"
        )

    return [
        reference_credit(metadata, mappers_folder, f"{metadata['artist']} · mapped by {metadata['creator']}"),
        reference_credit(metadata, model_folder, f"{metadata['artist']} · Synapse model"),
    ]


def reference_credit(metadata: dict, folder: str, artist_line: str) -> dict:
    set_url = f"https://osu.ppy.sh/beatmapsets/{metadata['setId']}"
    return {
        "title": metadata["title"],
        "artist": artist_line,
        "album": "osu! comparison",
        "genre": metadata.get("genre") or "",
        "licenseName": "Copyrighted, local comparison only",
        "licenseUrl": set_url,
        "sourcePageUrl": set_url,
        "attributionText": f"\"{metadata['title']}\" by {metadata['artist']}, beatmap set by {metadata['creator']} ({set_url}). Not for distribution.",
        "audioFile": f"{folder}/{AUDIO_FILE}",
        "coverFile": f"{folder}/cover.jpg",
    }
