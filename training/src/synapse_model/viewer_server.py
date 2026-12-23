"""HTTP server of the web viewer (viewer/): the built page and a small JSON API.

    GET  /api/songs                               {"songs", "settings"}
    POST /api/songs?name=<file name>              imports the request body and queues it for charting
    POST /api/songs/<id>/chart                    charts the song again
    DELETE /api/songs/<id>                        removes the song from the library
    GET  /api/songs/<id>/audio
    GET  /api/songs/<id>/spectrogram
    GET  /api/songs/<id>/charts/<difficulty>

It listens on the loopback interface only and refuses requests other websites send to it.
"""

import json
import mimetypes
from dataclasses import asdict
from functools import partial
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from synapse_model.config import FRAMES_PER_SECOND, MEL_BANDS, ONSET_PEAK_FLOOR, ONSET_PEAK_THRESHOLD
from synapse_model.generate import DIFFICULTY_STARS
from synapse_model.viewer_library import CHARTING, QUEUED, SPECTROGRAM_FILE, ChartingWorker, Song, SongLibrary, UnsupportedAudio

LOOPBACK_ADDRESS = "127.0.0.1"
LOCAL_HOST_NAMES = {LOOPBACK_ADDRESS, "localhost"}
MAX_UPLOAD_BYTES = 500 * 1024 * 1024
SETTINGS = {
    "frames_per_second": FRAMES_PER_SECOND,
    "mel_bands": MEL_BANDS,
    "confident_from": ONSET_PEAK_THRESHOLD,
    "filler_from": ONSET_PEAK_FLOOR,
    "difficulties": list(DIFFICULTY_STARS),
}


class ViewerHandler(BaseHTTPRequestHandler):
    def __init__(self, *arguments, library: SongLibrary, worker: ChartingWorker, page_dir: Path, **options) -> None:
        self.library = library
        self.worker = worker
        self.page_dir = page_dir
        super().__init__(*arguments, **options)

    def log_message(self, format: str, *arguments) -> None:
        pass

    def do_GET(self) -> None:
        if not self.is_from_viewer():
            return self.send_problem(HTTPStatus.FORBIDDEN, "Only the viewer's own page may use this server")
        path = urlsplit(self.path).path
        if path == "/api/songs":
            return self.send_json({"songs": [asdict(song) for song in self.library.songs()], "settings": SETTINGS})
        if path.startswith("/api/songs/"):
            return self.send_song_file(path.removeprefix("/api/songs/").split("/"))
        self.send_page_file(path)

    def do_POST(self) -> None:
        if not self.is_from_viewer():
            return self.send_problem(HTTPStatus.FORBIDDEN, "Only the viewer's own page may use this server")
        address = urlsplit(self.path)
        if address.path == "/api/songs":
            return self.import_song(parse_qs(address.query).get("name", [""])[0])
        self.chart_again(address.path.removeprefix("/api/songs/").split("/"))

    def do_DELETE(self) -> None:
        if not self.is_from_viewer():
            return self.send_problem(HTTPStatus.FORBIDDEN, "Only the viewer's own page may use this server")
        song = self.library.find(urlsplit(self.path).path.removeprefix("/api/songs/"))
        if song is None:
            return self.send_problem(HTTPStatus.NOT_FOUND, "No such song")
        if song.status in (QUEUED, CHARTING):
            return self.send_problem(HTTPStatus.CONFLICT, "The song is still being charted")
        self.library.remove(song)
        self.send_json(asdict(song))

    def is_from_viewer(self) -> bool:
        """The host check stops DNS rebinding, the origin check requests from other sites."""
        host_name = urlsplit(f"//{self.headers.get('Host', '')}").hostname
        origin = self.headers.get("Origin")
        if host_name not in LOCAL_HOST_NAMES:
            return False
        return origin is None or urlsplit(origin).hostname in LOCAL_HOST_NAMES

    def import_song(self, file_name: str) -> None:
        byte_count = int(self.headers.get("Content-Length", 0))
        if byte_count <= 0 or byte_count > MAX_UPLOAD_BYTES:
            return self.send_problem(HTTPStatus.REQUEST_ENTITY_TOO_LARGE, "The file is empty or larger than 500 MB")

        try:
            song = self.library.add(file_name, self.rfile, byte_count)
        except UnsupportedAudio as failure:
            return self.send_problem(HTTPStatus.UNSUPPORTED_MEDIA_TYPE, str(failure))
        self.send_json(asdict(self.worker.submit(song)))

    def chart_again(self, parts: list[str]) -> None:
        song = self.library.find(parts[0])
        if song is None or parts[1:] != ["chart"]:
            return self.send_problem(HTTPStatus.NOT_FOUND, "No such song")
        self.send_json(asdict(self.worker.submit(song)))

    def send_song_file(self, parts: list[str]) -> None:
        song = self.library.find(parts[0])
        file_name = None
        if song is not None:
            file_name = song_file_name(song, parts[1:])
        if file_name is None:
            return self.send_problem(HTTPStatus.NOT_FOUND, "No such song or file")
        self.send_file(self.library.folder(song) / file_name)

    def send_page_file(self, path: str) -> None:
        file = (self.page_dir / path.lstrip("/")).resolve()
        if path == "/":
            file = self.page_dir / "index.html"
        if not file.is_relative_to(self.page_dir):
            return self.send_problem(HTTPStatus.NOT_FOUND, "Not found")
        self.send_file(file)

    def send_file(self, file: Path) -> None:
        if not file.is_file():
            return self.send_problem(HTTPStatus.NOT_FOUND, "Not found")
        content_type = mimetypes.guess_type(file.name)[0]
        if content_type is None:
            content_type = "application/octet-stream"
        self.send_content(HTTPStatus.OK, content_type, file.read_bytes())

    def send_json(self, value) -> None:
        self.send_content(HTTPStatus.OK, "application/json", json.dumps(value).encode())

    def send_problem(self, status: HTTPStatus, message: str) -> None:
        self.send_content(status, "application/json", json.dumps({"problem": message}).encode())

    def send_content(self, status: HTTPStatus, content_type: str, content: bytes) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(content)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(content)


def song_file_name(song: Song, parts: list[str]) -> str | None:
    """The file in the song's folder that an API path below the song asks for."""
    if parts == ["audio"]:
        return song.audio_file
    if parts == ["spectrogram"]:
        return SPECTROGRAM_FILE
    if len(parts) == 2 and parts[0] == "charts" and parts[1] in DIFFICULTY_STARS:
        return f"{parts[1]}.json"
    return None


def viewer_server(library: SongLibrary, worker: ChartingWorker, page_dir: Path, port: int) -> ThreadingHTTPServer:
    handler = partial(ViewerHandler, library=library, worker=worker, page_dir=page_dir.resolve())
    return ThreadingHTTPServer((LOOPBACK_ADDRESS, port), handler)
