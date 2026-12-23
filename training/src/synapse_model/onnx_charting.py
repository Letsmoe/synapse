"""Charting with the exported ONNX graphs, the way the phone runs them: the encoder per window,
then the cached decoder token by token. Used to check quantized graphs against the float ones.
"""

from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
import onnxruntime

from synapse_model.config import MAX_SEQUENCE_TOKENS, ONSET_PEAK_FLOOR, WINDOW_FRAMES
from synapse_model.dataset import mel_window
from synapse_model.generate import onset_peaks, playable_note_frames, previous_note_frame
from synapse_model.tokens import EOS, Note, NoteGrammar, decode_window, prompt_tokens

GRAPH_NAMES = ("encoder", "decoder_prefill", "decoder_step")


@dataclass
class EncodedWindow:
    onset_probabilities: np.ndarray
    cross_keys: np.ndarray
    cross_values: np.ndarray


@dataclass
class DecoderCache:
    logits: np.ndarray
    keys: np.ndarray
    values: np.ndarray
    length: int


@dataclass
class OnnxCharter:
    """ONNX Runtime sessions for one exported model; `suffix` picks a variant such as "_int8"."""

    onnx_dir: Path
    suffix: str = ""
    threads: int = 1
    sessions: dict[str, onnxruntime.InferenceSession] = field(init=False)

    def __post_init__(self) -> None:
        options = onnxruntime.SessionOptions()
        options.intra_op_num_threads = self.threads
        self.sessions = {
            name: onnxruntime.InferenceSession(str(self.onnx_dir / f"{name}{self.suffix}.onnx"), options, providers=["CPUExecutionProvider"])
            for name in GRAPH_NAMES
        }

    def encode(self, mel: np.ndarray, star_rating: float) -> EncodedWindow:
        inputs = {"mel": mel[None].astype(np.float32), "star_rating": np.array([star_rating], dtype=np.float32)}
        onsets, cross_keys, cross_values = self.sessions["encoder"].run(None, inputs)
        return EncodedWindow(onsets[0], cross_keys, cross_values)

    def prefill(self, window: EncodedWindow, prompt: list[int]) -> DecoderCache:
        inputs = {"token_ids": np.array([prompt], dtype=np.int64), "cross_keys": window.cross_keys, "cross_values": window.cross_values}
        logits, keys, values = self.sessions["decoder_prefill"].run(None, inputs)
        return DecoderCache(logits[0], keys, values, len(prompt))

    def step(self, window: EncodedWindow, cache: DecoderCache, token: int) -> DecoderCache:
        inputs = {
            "token_id": np.array([[token]], dtype=np.int64),
            "position": np.array([cache.length], dtype=np.int64),
            "past_keys": cache.keys,
            "past_values": cache.values,
            "cross_keys": window.cross_keys,
            "cross_values": window.cross_values,
        }
        logits, keys, values = self.sessions["decoder_step"].run(None, inputs)
        return DecoderCache(logits[0], keys, values, cache.length + 1)

    def chart_song(self, song_mel: np.ndarray, star_rating: float, temperature: float, rng: np.random.Generator) -> list[Note]:
        """Window by window, each prompted with the notes already placed, at the notes
        playable_note_frames picks, as generate.generate_notes does."""
        notes: list[Note] = []
        for window_start_frame in range(0, len(song_mel), WINDOW_FRAMES):
            window = self.encode(mel_window(song_mel, window_start_frame), star_rating)
            peaks = onset_peaks(window.onset_probabilities, ONSET_PEAK_FLOOR)
            song_frames = min(WINDOW_FRAMES, len(song_mel) - window_start_frame)
            note_frames = playable_note_frames(peaks, star_rating, song_frames, previous_note_frame(notes, window_start_frame))
            prompt = prompt_tokens(notes, window_start_frame, star_rating, MAX_SEQUENCE_TOKENS // 2)
            sequence = self.sample_window(window, prompt, note_frames, temperature, rng)
            notes += [note for note in decode_window(sequence, window_start_frame) if note.frame < len(song_mel)]
        return notes

    def sample_window(self, window: EncodedWindow, prompt: list[int], note_frames: list[int], temperature: float, rng: np.random.Generator) -> list[int]:
        sequence = list(prompt)
        grammar = NoteGrammar(note_frames)
        cache = self.prefill(window, prompt)

        while len(sequence) < MAX_SEQUENCE_TOKENS:
            token = sample_allowed(cache.logits, grammar.allowed_tokens(), temperature, rng)
            sequence.append(token)
            grammar.advance(token)
            if token == EOS or len(sequence) >= MAX_SEQUENCE_TOKENS:
                break
            cache = self.step(window, cache, token)
        return sequence


def sample_allowed(logits: np.ndarray, allowed_tokens: list[int], temperature: float, rng: np.random.Generator) -> int:
    if len(allowed_tokens) == 1:
        return allowed_tokens[0]

    allowed_logits = logits[allowed_tokens].astype(np.float64)
    if temperature <= 0:
        return allowed_tokens[int(allowed_logits.argmax())]

    scaled = allowed_logits / temperature
    probabilities = np.exp(scaled - scaled.max())
    return allowed_tokens[int(rng.choice(len(allowed_tokens), p=probabilities / probabilities.sum()))]
