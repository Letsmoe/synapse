import http.client
import io
import json
import threading

import numpy as np
import pytest

from synapse_model.viewer_library import QUEUED, READY, SongLibrary, UnsupportedAudio, spectrogram_bytes
from synapse_model.viewer_server import viewer_server


class RecordingWorker:
    """Stands in for the charting worker: notes what it was asked to chart."""

    def __init__(self):
        self.submitted = []

    def submit(self, song):
        self.submitted.append(song.id)
        return song


@pytest.fixture
def viewer(tmp_path):
    page_dir = tmp_path / "page"
    page_dir.mkdir()
    (page_dir / "index.html").write_text("the page")
    (tmp_path / "secret.txt").write_text("secret")
    library = SongLibrary(tmp_path / "library")
    worker = RecordingWorker()
    server = viewer_server(library, worker, page_dir, 0)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield library, worker, server.server_address[1]
    server.shutdown()
    server.server_close()


def request(port, method, path, body=None, headers=None):
    connection = http.client.HTTPConnection("127.0.0.1", port)
    connection.request(method, path, body, headers or {})
    response = connection.getresponse()
    return response.status, response.read()


def test_importing_stores_the_audio_and_queues_it(viewer):
    library, worker, port = viewer

    status, body = request(port, "POST", "/api/songs?name=My%20Song.MP3", b"audio bytes")
    song = json.loads(body)

    assert status == 200
    assert song["title"] == "My Song"
    assert song["status"] == QUEUED
    assert worker.submitted == [song["id"]]
    assert request(port, "GET", f"/api/songs/{song['id']}/audio") == (200, b"audio bytes")


def test_songs_survive_a_restart(tmp_path):
    song = SongLibrary(tmp_path).add("a.ogg", io.BytesIO(b"audio"), 5)

    assert SongLibrary(tmp_path).find(song.id) == song


def test_the_same_audio_is_one_song(tmp_path):
    library = SongLibrary(tmp_path)
    library.add("first.ogg", io.BytesIO(b"audio"), 5)
    library.add("second.ogg", io.BytesIO(b"audio"), 5)

    assert [song.title for song in library.songs()] == ["second"]


def test_other_files_are_refused(tmp_path):
    with pytest.raises(UnsupportedAudio):
        SongLibrary(tmp_path).add("list.m3u8", io.BytesIO(b"x"), 1)


def test_an_upload_that_ends_early_leaves_nothing_behind(tmp_path):
    with pytest.raises(ConnectionError):
        SongLibrary(tmp_path).add("a.ogg", io.BytesIO(b"aud"), 5)

    assert list(tmp_path.iterdir()) == []


def test_charting_again_requires_a_known_song(viewer):
    _, worker, port = viewer

    assert request(port, "POST", "/api/songs/unknown/chart")[0] == 404
    assert worker.submitted == []


def test_removing_a_song_waits_until_it_is_charted(viewer):
    library, _, port = viewer
    song = library.add("a.ogg", io.BytesIO(b"audio"), 5)

    assert request(port, "DELETE", f"/api/songs/{song.id}")[0] == 409
    library.update(song.id, status=READY)
    assert request(port, "DELETE", f"/api/songs/{song.id}")[0] == 200
    assert library.songs() == []
    assert not library.folder(song).exists()


def test_other_websites_are_refused(viewer):
    _, _, port = viewer

    assert request(port, "GET", "/api/songs", headers={"Origin": "https://example.com"})[0] == 403
    assert request(port, "GET", "/api/songs", headers={"Host": "example.com"})[0] == 403
    assert request(port, "GET", "/api/songs", headers={"Origin": f"http://127.0.0.1:{port}"})[0] == 200


def test_only_files_of_the_page_are_served(viewer):
    _, _, port = viewer

    assert request(port, "GET", "/") == (200, b"the page")
    assert request(port, "GET", "/../secret.txt")[0] == 404


def test_the_spectrogram_spans_quiet_to_loud():
    levels = np.frombuffer(spectrogram_bytes(np.linspace(-10, 5, 1000).reshape(100, 10)), dtype=np.uint8)

    assert len(levels) == 1000
    assert levels[0] == 0 and levels[-1] == 255
