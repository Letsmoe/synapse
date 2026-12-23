"""Model notes to a playable game chart through the native generator's C API
(synapse_build_chart_from_notes), the same code the phone runs: it fits the beat grid
and pages to the notes, snaps them, and resolves on-screen overlaps.

Build the shared library with `go-task model:native`.
"""

import ctypes
import os
from pathlib import Path

from synapse_model.config import FRAMES_PER_SECOND
from synapse_model.tokens import Note, NoteType

STATUS_OK = 0
DEFAULT_LIBRARY_PATH = Path(__file__).resolve().parents[2] / ".native" / "libsynapse_generator.so"


class SynapseModelNote(ctypes.Structure):
    _fields_ = [
        ("time_sec", ctypes.c_double),
        ("type", ctypes.c_int32),
        ("x", ctypes.c_double),
        ("duration_sec", ctypes.c_double),
        ("path_x", ctypes.POINTER(ctypes.c_double)),
        ("path_count", ctypes.c_int32),
    ]


class SynapseChainNode(ctypes.Structure):
    _fields_ = [("tick", ctypes.c_int32), ("duration", ctypes.c_int32), ("x", ctypes.c_double)]


class SynapseNote(ctypes.Structure):
    _fields_ = [
        ("id", ctypes.c_int32),
        ("type", ctypes.c_int32),
        ("tick", ctypes.c_int32),
        ("duration", ctypes.c_int32),
        ("x", ctypes.c_double),
        ("nodes", ctypes.POINTER(SynapseChainNode)),
        ("node_count", ctypes.c_int32),
    ]


class SynapsePage(ctypes.Structure):
    _fields_ = [("start_tick", ctypes.c_int32), ("end_tick", ctypes.c_int32), ("scan_line_direction", ctypes.c_int32)]


class SynapseChart(ctypes.Structure):
    _fields_ = [
        ("bpm", ctypes.c_double),
        ("time_base", ctypes.c_int32),
        ("length", ctypes.c_double),
        ("start_offset_time", ctypes.c_double),
        ("notes", ctypes.POINTER(SynapseNote)),
        ("note_count", ctypes.c_int32),
        ("pages", ctypes.POINTER(SynapsePage)),
        ("page_count", ctypes.c_int32),
    ]


class NativeCharter:
    def __init__(self) -> None:
        library_path = Path(os.environ.get("SYNAPSE_GENERATOR_LIBRARY", DEFAULT_LIBRARY_PATH))
        if not library_path.exists():
            raise FileNotFoundError(f"{library_path} not found; build it with `go-task model:native`")

        self.library = ctypes.CDLL(str(library_path))
        self.library.synapse_build_chart_from_notes.argtypes = [
            ctypes.POINTER(SynapseModelNote), ctypes.c_size_t, ctypes.c_double, ctypes.POINTER(ctypes.POINTER(SynapseChart)),
        ]
        self.library.synapse_build_chart_from_notes.restype = ctypes.c_int
        self.library.synapse_chart_free.argtypes = [ctypes.POINTER(SynapseChart)]
        self.library.synapse_status_message.argtypes = [ctypes.c_int]
        self.library.synapse_status_message.restype = ctypes.c_char_p

    def build_chart(self, notes: list[Note], duration_seconds: float) -> dict:
        """A game-format chart (app/shared/src/commonMain/kotlin/com/letsmoe/synapse/chart/Chart.kt) for frame-timed notes."""
        paths = [(ctypes.c_double * len(note.path_x))(*note.path_x) for note in notes]
        model_notes = (SynapseModelNote * max(1, len(notes)))(*[model_note(note, path) for note, path in zip(notes, paths)])
        chart_pointer = ctypes.POINTER(SynapseChart)()

        status = self.library.synapse_build_chart_from_notes(model_notes, len(notes), duration_seconds, ctypes.byref(chart_pointer))
        if status != STATUS_OK:
            raise RuntimeError(f"synapse_build_chart_from_notes: {self.library.synapse_status_message(status).decode()}")

        try:
            return chart_dict(chart_pointer.contents)
        finally:
            self.library.synapse_chart_free(chart_pointer)


def model_note(note: Note, path) -> SynapseModelNote:
    return SynapseModelNote(
        time_sec=note.frame / FRAMES_PER_SECOND,
        type=int(note.note_type),
        x=note.x,
        duration_sec=note.duration_frames / FRAMES_PER_SECOND,
        path_x=ctypes.cast(path, ctypes.POINTER(ctypes.c_double)),
        path_count=len(note.path_x),
    )


def chart_dict(chart: SynapseChart) -> dict:
    return {
        "bpm": chart.bpm,
        "time_base": chart.time_base,
        "length": chart.length,
        "start_offset_time": chart.start_offset_time,
        "note_list": [note_dict(chart.notes[index]) for index in range(chart.note_count)],
        "page_list": [page_dict(chart.pages[index]) for index in range(chart.page_count)],
    }


def note_dict(note: SynapseNote) -> dict:
    chart_note = {"id": note.id, "type": note.type, "tick": note.tick, "duration": note.duration, "x": note.x}
    if note.type == NoteType.CHAIN:
        chart_note["nodes"] = [{"tick": node.tick, "duration": node.duration, "x": node.x} for node in note.nodes[: note.node_count]]
    return chart_note


def page_dict(page: SynapsePage) -> dict:
    return {"start_tick": page.start_tick, "end_tick": page.end_tick, "scan_line_direction": page.scan_line_direction}
