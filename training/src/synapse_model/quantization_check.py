"""Float versus int8 ONNX graphs on whole validation songs: onset F1 of each against the human
charts, how well the two agree with each other, and their speed on this machine.

Onset times come from the encoder alone. Notes are decoded greedily (temperature 0), so where both
variants place a note on the same frame, its type and x show the decoder's agreement without
sampling noise. The decoder's quality is its negative log-likelihood of the human charts' type, x and
duration tokens, each among the tokens the grammar allows there, with the human notes as prompts.
"""

import time
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

from synapse_model.config import MAX_SEQUENCE_TOKENS, WINDOW_FRAMES
from synapse_model.dataset import MelStore, PreparedChart, load_charts, load_index, mel_window
from synapse_model.evaluate import spread_over_star_ratings
from synapse_model.generate import OnsetCounts
from synapse_model.onnx_charting import OnnxCharter
from synapse_model.tokens import TIME_BASE, Note, NoteGrammar, is_time, note_tokens, notes_between, prompt_tokens, x_to_bin

QUANTIZED_SUFFIX = "_int8"


@dataclass
class VariantResult:
    counts: OnsetCounts = field(default_factory=OnsetCounts)
    seconds: float = 0.0
    notes_per_song: list[list[Note]] = field(default_factory=list)
    negative_log_likelihood: float = 0.0
    scored_tokens: int = 0


@dataclass
class Agreement:
    onsets: OnsetCounts = field(default_factory=OnsetCounts)
    same_frame: int = 0
    same_type: int = 0
    same_x_bin: int = 0

    def add(self, float_notes: list[Note], int8_notes: list[Note]) -> None:
        self.onsets.add([note.frame for note in int8_notes], [note.frame for note in float_notes])
        int8_by_frame = {note.frame: note for note in int8_notes}
        for note in float_notes:
            other = int8_by_frame.get(note.frame)
            if other is None:
                continue
            self.same_frame += 1
            self.same_type += int(other.note_type == note.note_type)
            self.same_x_bin += int(x_to_bin(other.x) == x_to_bin(note.x))


def compare_quantized(data_dir: Path, onnx_dir: Path, chart_limit: int) -> None:
    charts = spread_over_star_ratings(load_charts(load_index(data_dir), validation=True), chart_limit)
    mel_store = MelStore(data_dir / "mels")
    song_mels = [np.asarray(mel_store.song(chart.set_id), dtype=np.float32) for chart in charts]
    print(f"{len(charts)} validation charts, {sum(len(mel) for mel in song_mels) / 100 / 60:.1f} minutes of audio")

    results = {}
    for name, suffix in (("float", ""), ("int8", QUANTIZED_SUFFIX)):
        charter = OnnxCharter(onnx_dir, suffix)
        results[name] = chart_validation_songs(charter, charts, song_mels)
        score_human_tokens(charter, charts, song_mels, results[name])

    agreement = Agreement()
    for float_notes, int8_notes in zip(results["float"].notes_per_song, results["int8"].notes_per_song):
        agreement.add(float_notes, int8_notes)
    print_comparison(results, agreement)


def chart_validation_songs(charter: OnnxCharter, charts: list, song_mels: list[np.ndarray]) -> VariantResult:
    result = VariantResult()
    rng = np.random.default_rng(0)
    started = time.perf_counter()

    for chart, song_mel in zip(charts, song_mels):
        notes = charter.chart_song(song_mel, chart.star_rating, 0.0, rng)
        result.notes_per_song.append(notes)
        result.counts.add([note.frame for note in notes], [note.frame for note in chart.notes])

    result.seconds = time.perf_counter() - started
    return result


def score_human_tokens(charter: OnnxCharter, charts: list[PreparedChart], song_mels: list[np.ndarray], result: VariantResult) -> None:
    for chart, song_mel in zip(charts, song_mels):
        for window_start_frame in range(0, len(song_mel), WINDOW_FRAMES):
            score_window(charter, chart, song_mel, window_start_frame, result)


def score_window(charter: OnnxCharter, chart: PreparedChart, song_mel: np.ndarray, window_start_frame: int, result: VariantResult) -> None:
    window_notes = notes_between(chart.notes, window_start_frame, window_start_frame + WINDOW_FRAMES)
    if not window_notes:
        return

    window = charter.encode(mel_window(song_mel, window_start_frame), chart.star_rating)
    prompt = prompt_tokens(chart.notes, window_start_frame, chart.star_rating, MAX_SEQUENCE_TOKENS // 2)
    target = [token for note in window_notes for token in note_tokens(note, note.frame - window_start_frame, TIME_BASE)]
    grammar = NoteGrammar([note.frame - window_start_frame for note in window_notes])
    cache = charter.prefill(window, prompt)

    for token in target[: MAX_SEQUENCE_TOKENS - len(prompt) - 1]:
        if not is_time(token):
            result.negative_log_likelihood += token_negative_log_likelihood(cache.logits, grammar.allowed_tokens(), token)
            result.scored_tokens += 1
        grammar.advance(token)
        cache = charter.step(window, cache, token)


def token_negative_log_likelihood(logits: np.ndarray, allowed_tokens: list[int], token: int) -> float:
    allowed_logits = logits[allowed_tokens].astype(np.float64)
    largest = allowed_logits.max()
    log_partition = largest + np.log(np.exp(allowed_logits - largest).sum())
    return float(log_partition - logits[token])


def print_comparison(results: dict[str, VariantResult], agreement: Agreement) -> None:
    print("variant  onset F1  density ratio  notes (model / human)  charting seconds  human token NLL")
    for name, result in results.items():
        counts = result.counts
        token_loss = result.negative_log_likelihood / max(1, result.scored_tokens)
        print(f"{name:7s}  {counts.f1():8.4f}  {counts.density_ratio():13.3f}  {counts.predicted:>8d} / {counts.reference:<10d}  {result.seconds:16.1f}  {token_loss:.4f} over {result.scored_tokens} tokens")

    same = max(1, agreement.same_frame)
    print(f"int8 onsets against float onsets: F1 {agreement.onsets.f1():.4f}")
    print(f"notes on the same frame: {agreement.same_frame}, same type {agreement.same_type / same:.4f}, same x bin {agreement.same_x_bin / same:.4f}")

