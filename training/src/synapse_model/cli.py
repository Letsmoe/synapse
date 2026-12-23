"""synapse-model: prepare data, train, evaluate, generate charts and export to ONNX. See `synapse-model --help`."""

import argparse
import json
from datetime import datetime
from pathlib import Path

import torch

from synapse_model.config import SAMPLE_RATE
from synapse_model.runs import RUNS_DIR, latest_run_path

LATEST_CHECKPOINT = latest_run_path(RUNS_DIR, "best.pt")


def main() -> None:
    parser = argparse.ArgumentParser(prog="synapse-model", description="Learned chart generator for Synapse.")
    commands = parser.add_subparsers(dest="command", required=True)
    add_prepare_command(commands)
    add_train_command(commands)
    add_evaluate_command(commands)
    add_generate_command(commands)
    add_bundle_command(commands)
    add_reference_command(commands)
    add_export_command(commands)
    add_compare_quantized_command(commands)
    add_preview_command(commands)
    add_viewer_command(commands)

    arguments = parser.parse_args()
    arguments.run(arguments)


def add_prepare_command(commands) -> None:
    command = commands.add_parser("prepare", help="cache audio features and index the scraped charts")
    command.add_argument("--source", type=Path, default=Path("../data/osu"), help="scraper output (default: ../data/osu)")
    command.add_argument("--out", type=Path, default=Path("../data/model"), help="prepared data (default: ../data/model)")
    command.add_argument("--validation-percent", type=int, default=10, help="share of sets held out (default: 10)")
    command.add_argument(
        "--min-favourites", type=int, default=100,
        help="leave out sets fewer players favourited, and sets with no recorded favourites (default: 100; 0 keeps all)",
    )
    command.set_defaults(run=run_prepare)


def run_prepare(arguments: argparse.Namespace) -> None:
    from synapse_model.prepare import prepare_dataset

    prepare_dataset(arguments.source, arguments.out, arguments.validation_percent, arguments.min_favourites)


def add_train_command(commands) -> None:
    from synapse_model.generate import DEFAULT_TEMPERATURE

    command = commands.add_parser("train", help="train the model")
    command.add_argument("--data", type=Path, default=Path("../data/model"))
    command.add_argument("--out", type=Path, help=f"run folder for checkpoints and preview/ (default: {RUNS_DIR}/<YYYYmmdd-HHMMSS>)")
    command.add_argument("--steps", type=int, default=20_000)
    command.add_argument("--batch-size", type=int, default=32)
    command.add_argument("--learning-rate", type=float, default=3e-4)
    command.add_argument("--warmup-steps", type=int, default=1_000)
    command.add_argument("--evaluate-every", type=int, default=1_000)
    command.add_argument("--sampled-windows", type=int, default=128, help="validation windows sampled for onset F1")
    command.add_argument(
        "--temperature", type=float, default=DEFAULT_TEMPERATURE,
        help=f"sampling temperature of the onset F1 windows and previews (default: {DEFAULT_TEMPERATURE})",
    )
    command.add_argument(
        "--augment", action=argparse.BooleanOptionalAction, default=True,
        help="tempo stretch, pitch shift and masking of training windows; the loudness shift always applies (default: on)",
    )
    command.add_argument("--workers", type=int, default=4)
    command.add_argument("--seed", type=int, default=0)
    command.add_argument("--width", type=int, default=256)
    command.add_argument("--layers", type=int, default=4, help="encoder and decoder layers each")
    command.add_argument("--compile", action=argparse.BooleanOptionalAction, default=True, help="compile the training forward pass with torch.compile (default: on)")
    command.add_argument("--preview-every", type=int, default=500, help="steps between player previews (default: 500)")
    command.add_argument("--preview-port", type=int, default=8765, help="port of the preview player (default: 8765)")
    command.add_argument(
        "--preview-song", type=Path, action="append", dest="preview_songs",
        help="a song outside the dataset to preview; repeatable (default: two songs from ../audios)",
    )
    command.set_defaults(run=run_train)


def run_train(arguments: argparse.Namespace) -> None:
    from synapse_model.model import ModelSize
    from synapse_model.runs import start_run
    from synapse_model.train import TrainingSettings, train

    run_dir = start_run(arguments.out, RUNS_DIR, datetime.now())
    print(f"run folder: {run_dir}")
    settings = TrainingSettings(
        data_dir=arguments.data,
        out_dir=run_dir,
        steps=arguments.steps,
        batch_size=arguments.batch_size,
        learning_rate=arguments.learning_rate,
        warmup_steps=arguments.warmup_steps,
        evaluate_every=arguments.evaluate_every,
        sampled_windows=arguments.sampled_windows,
        temperature=arguments.temperature,
        augment=arguments.augment,
        workers=arguments.workers,
        seed=arguments.seed,
        compile_model=arguments.compile,
        preview_every=arguments.preview_every,
        preview_port=arguments.preview_port,
        preview_songs=tuple(preview_songs(arguments.preview_songs)),
    )
    size = ModelSize(
        width=arguments.width,
        heads=max(1, arguments.width // 64),
        encoder_layers=arguments.layers,
        decoder_layers=arguments.layers,
        feedforward=4 * arguments.width,
    )
    train(settings, size)


DEFAULT_PREVIEW_SONGS = (
    Path("../audios/Brian Tyler - Formula 1 Theme.mp3"),
    Path("../audios/Metrik - We Are The Energy.mp3"),
    Path("../audios/Sizzle Bird,Owl City - Vanilla Twilight (SizzleBird Remix).mp3"),
)


def preview_songs(chosen_songs: list[Path] | None) -> list[Path]:
    """The songs given with --preview-song, else whichever default songs exist locally."""
    if chosen_songs is not None:
        return chosen_songs
    return [song for song in DEFAULT_PREVIEW_SONGS if song.exists()]


def add_evaluate_command(commands) -> None:
    command = commands.add_parser("evaluate", help="chart whole validation songs from the model's own notes and score onset F1")
    command.add_argument("--data", type=Path, default=Path("../data/model"))
    command.add_argument("--checkpoint", type=Path, default=LATEST_CHECKPOINT, help=f"(default: {LATEST_CHECKPOINT})")
    command.add_argument("--temperatures", type=temperature_list, default="0.5,0.7,0.9", help="comma-separated (default: 0.5,0.7,0.9)")
    command.add_argument("--charts", type=int, default=24, help="validation charts, spread over star ratings (default: 24)")
    command.add_argument("--seed", type=int, default=0)
    command.set_defaults(run=run_evaluate)


def temperature_list(text: str) -> tuple[float, ...]:
    return tuple(float(temperature) for temperature in text.split(","))


def run_evaluate(arguments: argparse.Namespace) -> None:
    from synapse_model.evaluate import EvaluationSettings, evaluate_checkpoint

    settings = EvaluationSettings(
        data_dir=arguments.data,
        checkpoint=arguments.checkpoint,
        temperatures=arguments.temperatures,
        chart_limit=arguments.charts,
        seed=arguments.seed,
    )
    evaluate_checkpoint(settings)


def add_generate_command(commands) -> None:
    from synapse_model.generate import DEFAULT_TEMPERATURE, DIFFICULTY_STARS

    command = commands.add_parser("generate", help="chart an audio file")
    command.add_argument("audio", type=Path)
    command.add_argument("--checkpoint", type=Path, default=LATEST_CHECKPOINT, help=f"(default: {LATEST_CHECKPOINT})")
    command.add_argument("--difficulty", choices=list(DIFFICULTY_STARS), default="hard")
    command.add_argument("--stars", type=float, help="star rating to aim for; overrides --difficulty")
    command.add_argument("--temperature", type=float, default=DEFAULT_TEMPERATURE)
    command.add_argument("--seed", type=int, default=0)
    command.add_argument("--out", type=Path, help="chart JSON to write (default: <audio>.<difficulty>.chart.json)")
    command.add_argument("--reference", type=Path, help="an .osu file from the scraper to score onset F1 against")
    command.set_defaults(run=run_generate)


def run_generate(arguments: argparse.Namespace) -> None:
    from synapse_model.audio import compute_log_mel, decode_audio
    from synapse_model.generate import DIFFICULTY_STARS, generate_notes
    from synapse_model.model import load_checkpoint
    from synapse_model.native_chart import NativeCharter

    torch.manual_seed(arguments.seed)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model = load_checkpoint(arguments.checkpoint, device)
    star_rating = arguments.stars
    if star_rating is None:
        star_rating = DIFFICULTY_STARS[arguments.difficulty]

    samples = decode_audio(arguments.audio, SAMPLE_RATE)
    notes = generate_notes(model, compute_log_mel(samples, device), star_rating, arguments.temperature)
    chart = NativeCharter().build_chart(notes, len(samples) / SAMPLE_RATE)

    out_path = arguments.out
    if out_path is None:
        out_path = arguments.audio.with_suffix(f".{arguments.difficulty}.chart.json")
    out_path.write_text(json.dumps(chart))
    print(f"{len(chart['note_list'])} of {len(notes)} generated notes laid out at {chart['bpm']:.1f} BPM, written to {out_path}")

    if arguments.reference is not None:
        print_reference_score(notes, arguments.reference)


def print_reference_score(notes: list, reference_path: Path) -> None:
    from synapse_model.generate import OnsetCounts
    from synapse_model.osu_beatmap import parse_osu
    from synapse_model.osu_notes import notes_from_osu

    reference_notes = notes_from_osu(parse_osu(reference_path.read_text(encoding="utf-8", errors="replace")))
    counts = OnsetCounts()
    counts.add([note.frame for note in notes], [note.frame for note in reference_notes])
    print(f"onset F1 {counts.f1():.3f}, density ratio {counts.density_ratio():.2f} against {reference_path}")


def add_bundle_command(commands) -> None:
    from synapse_model.generate import DEFAULT_TEMPERATURE

    command = commands.add_parser("bundle", help="chart the app's bundled songs at every difficulty, keeping charts the model already made")
    command.add_argument("--music", type=Path, default=Path("../music"), help="songs and credits.json (default: ../music)")
    command.add_argument("--checkpoint", type=Path, default=LATEST_CHECKPOINT, help=f"(default: {LATEST_CHECKPOINT})")
    command.add_argument("--out", type=Path, default=Path("../data/music-charts"), help="one folder per model version (default: ../data/music-charts)")
    command.add_argument("--temperature", type=float, default=DEFAULT_TEMPERATURE)
    command.add_argument("--seed", type=int, default=0)
    command.set_defaults(run=run_bundle)


def run_bundle(arguments: argparse.Namespace) -> None:
    from synapse_model.bundle import bundle_charts

    version_dir = bundle_charts(arguments.music, arguments.checkpoint, arguments.out, arguments.temperature, arguments.seed)
    print(f"charts in {version_dir}")


def add_reference_command(commands) -> None:
    from synapse_model.generate import DEFAULT_TEMPERATURE
    from synapse_model.reference import DEFAULT_SET_IDS

    command = commands.add_parser("reference", help="chart osu! songs by their mappers and by the model, to compare both in the app")
    command.add_argument("--index", type=Path, default=Path("../data/model/index.json"), help="prepared charts (default: ../data/model/index.json)")
    command.add_argument("--osu", type=Path, default=Path("../data/osu"), help="scraper output (default: ../data/osu)")
    command.add_argument("--checkpoint", type=Path, default=LATEST_CHECKPOINT, help=f"(default: {LATEST_CHECKPOINT})")
    command.add_argument("--out", type=Path, default=Path("../data/reference-songs"), help="replaced on every run (default: ../data/reference-songs)")
    command.add_argument("--set", dest="set_ids", type=int, action="append", help=f"osu! beatmap set id; repeatable (default: {DEFAULT_SET_IDS})")
    command.add_argument("--temperature", type=float, default=DEFAULT_TEMPERATURE)
    command.add_argument("--seed", type=int, default=0)
    command.set_defaults(run=run_reference)


def run_reference(arguments: argparse.Namespace) -> None:
    from synapse_model.reference import DEFAULT_SET_IDS, chart_reference_songs

    set_ids = arguments.set_ids
    if set_ids is None:
        set_ids = DEFAULT_SET_IDS
    chart_reference_songs(arguments.index, arguments.osu, arguments.checkpoint, arguments.out, set_ids, arguments.temperature, arguments.seed)
    print(f"songs in {arguments.out}")


def add_export_command(commands) -> None:
    command = commands.add_parser("export", help="export ONNX graphs and a manifest for the phone")
    command.add_argument("--checkpoint", type=Path, default=LATEST_CHECKPOINT, help=f"(default: {LATEST_CHECKPOINT})")
    command.add_argument("--out", type=Path, default=Path("../data/model/onnx"))
    command.set_defaults(run=run_export)


def run_export(arguments: argparse.Namespace) -> None:
    from synapse_model.export import export_model

    export_model(arguments.checkpoint, arguments.out)


def add_compare_quantized_command(commands) -> None:
    command = commands.add_parser("compare-quantized", help="compare the exported float and int8 ONNX graphs on validation songs")
    command.add_argument("--data", type=Path, default=Path("../data/model"))
    command.add_argument("--onnx", type=Path, default=Path("../data/model/onnx"))
    command.add_argument("--charts", type=int, default=64, help="validation charts, spread over star ratings (default: 64)")
    command.set_defaults(run=run_compare_quantized)


def run_compare_quantized(arguments: argparse.Namespace) -> None:
    from synapse_model.quantization_check import compare_quantized

    compare_quantized(arguments.data, arguments.onnx, arguments.charts)


def add_preview_command(commands) -> None:
    command = commands.add_parser("preview", help="serve the training preview player, e.g. after training ended")
    command.add_argument("--dir", type=Path, default=latest_run_path(RUNS_DIR, "preview"), help="(default: the latest run's preview/)")
    command.add_argument("--port", type=int, default=8765)
    command.set_defaults(run=run_preview)


def run_preview(arguments: argparse.Namespace) -> None:
    import time

    from synapse_model.preview import start_preview_server

    print(f"preview player: {start_preview_server(arguments.dir, arguments.port)} (Ctrl-C to stop)")
    while True:
        time.sleep(3600)


def add_viewer_command(commands) -> None:
    command = commands.add_parser("viewer", help="serve the web viewer: import songs, chart them and inspect the result")
    command.add_argument("--checkpoint", type=Path, default=LATEST_CHECKPOINT, help=f"(default: {LATEST_CHECKPOINT})")
    command.add_argument("--library", type=Path, default=Path("../data/viewer"), help="imported songs (default: ../data/viewer)")
    command.add_argument("--page", type=Path, default=Path("../viewer/dist"), help="the built page (default: ../viewer/dist)")
    command.add_argument("--port", type=int, default=8770)
    command.set_defaults(run=run_viewer)


def run_viewer(arguments: argparse.Namespace) -> None:
    from synapse_model.viewer_library import ChartingWorker, SongLibrary
    from synapse_model.viewer_server import viewer_server

    library = SongLibrary(arguments.library)
    worker = ChartingWorker(library, arguments.checkpoint)
    server = viewer_server(library, worker, arguments.page, arguments.port)
    worker.start()
    print(f"viewer: http://127.0.0.1:{arguments.port}/ (Ctrl-C to stop)", flush=True)
    server.serve_forever()
