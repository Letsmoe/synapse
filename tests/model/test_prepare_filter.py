import json

from synapse_model.prepare import is_popular_enough


def write_manifest(directory, manifest):
    directory.mkdir()
    (directory / "set.json").write_text(json.dumps(manifest))
    return directory


def test_sets_below_the_cutoff_or_without_favourites_are_left_out(tmp_path):
    popular = write_manifest(tmp_path / "popular", {"favouriteCount": 500})
    unpopular = write_manifest(tmp_path / "unpopular", {"favouriteCount": 20})
    unknown = write_manifest(tmp_path / "unknown", {})

    assert is_popular_enough(popular, 100)
    assert not is_popular_enough(unpopular, 100)
    assert not is_popular_enough(unknown, 100)


def test_a_cutoff_of_zero_keeps_every_set(tmp_path):
    unknown = write_manifest(tmp_path / "unknown", {})

    assert is_popular_enough(unknown, 0)
