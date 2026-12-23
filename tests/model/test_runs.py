from datetime import datetime

from synapse_model.runs import latest_run_path, start_run, timestamped_run_dir

FIRST_START = datetime(2026, 12, 19, 5, 4, 3)
SECOND_START = datetime(2026, 12, 19, 7, 0, 0)


def test_run_folders_are_named_by_start_time(tmp_path):
    assert timestamped_run_dir(tmp_path, FIRST_START) == tmp_path / "20261219-050403"


def test_default_run_gets_its_own_folder_and_becomes_latest(tmp_path):
    run_dir = start_run(None, tmp_path, FIRST_START)
    (run_dir / "best.pt").write_text("first")

    assert run_dir == tmp_path / "20261219-050403"
    assert run_dir.is_dir()
    assert latest_run_path(tmp_path, "best.pt").read_text() == "first"
    assert latest_run_path(tmp_path).resolve() == run_dir.resolve()


def test_newer_run_takes_over_latest(tmp_path):
    first_run = start_run(None, tmp_path, FIRST_START)
    second_run = start_run(None, tmp_path, SECOND_START)
    (first_run / "best.pt").write_text("first")
    (second_run / "best.pt").write_text("second")

    assert latest_run_path(tmp_path, "best.pt").read_text() == "second"
    assert latest_run_path(tmp_path, "preview").resolve() == (second_run / "preview").resolve()


def test_explicit_folder_inside_runs_becomes_latest(tmp_path):
    start_run(None, tmp_path, FIRST_START)
    named_run = start_run(tmp_path / "wide-model", tmp_path, SECOND_START)

    assert latest_run_path(tmp_path).resolve() == named_run.resolve()


def test_explicit_folder_elsewhere_leaves_latest_alone(tmp_path):
    runs_dir = tmp_path / "runs"
    default_run = start_run(None, runs_dir, FIRST_START)
    elsewhere = start_run(tmp_path / "scratch", runs_dir, SECOND_START)

    assert elsewhere == tmp_path / "scratch"
    assert elsewhere.is_dir()
    assert latest_run_path(runs_dir).resolve() == default_run.resolve()
