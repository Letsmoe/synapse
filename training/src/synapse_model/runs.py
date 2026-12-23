"""One folder per training run under RUNS_DIR, named by its start time, with a `latest`
symlink to the newest run. Commands that read a trained model default to the latest run.

Run folder layout:
    best.pt, last.pt   checkpoints (see train.py)
    preview/           the training preview player (see preview.py)
"""

import os
from datetime import datetime
from pathlib import Path

RUNS_DIR = Path("../data/model/runs")
LATEST_LINK_NAME = "latest"
RUN_NAME_FORMAT = "%Y%m%d-%H%M%S"


def latest_run_path(runs_dir: Path, *parts: str) -> Path:
    """A path inside the latest run, through the `latest` symlink."""
    return runs_dir.joinpath(LATEST_LINK_NAME, *parts)


def timestamped_run_dir(runs_dir: Path, started_at: datetime) -> Path:
    return runs_dir / started_at.strftime(RUN_NAME_FORMAT)


def start_run(out_dir: Path | None, runs_dir: Path, started_at: datetime) -> Path:
    """Creates the run folder: `out_dir`, else a new timestamped folder in `runs_dir`.

    Runs inside `runs_dir` become the `latest` run.
    """
    run_dir = out_dir
    if run_dir is None:
        run_dir = timestamped_run_dir(runs_dir, started_at)

    run_dir.mkdir(parents=True, exist_ok=True)
    if run_dir.resolve().parent == runs_dir.resolve():
        point_latest_at(runs_dir, run_dir)
    return run_dir


def point_latest_at(runs_dir: Path, run_dir: Path) -> None:
    """Replaces the `latest` symlink atomically; it points at the run's name, so `runs_dir` can move."""
    temporary_link = runs_dir / f".{LATEST_LINK_NAME}.tmp"
    temporary_link.unlink(missing_ok=True)
    os.symlink(run_dir.resolve().name, temporary_link)
    os.replace(temporary_link, runs_dir / LATEST_LINK_NAME)
