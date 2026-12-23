"""ONNX export for the phone, checked against PyTorch with onnxruntime.

Writes to `out_dir`:
    log_mel.onnx          (1, samples) 24 kHz mono, padded by FFT_SIZE // 2 per side  ->  (1, frames, MEL_BANDS)
    encoder.onnx          (1, ENCODER_INPUT_FRAMES, MEL_BANDS) raw log-mel, (1,) star rating
                          ->  (1, ENCODER_INPUT_FRAMES) onset probabilities, cross keys, cross values
    decoder_prefill.onnx  (1, length) prompt tokens, cross keys, cross values
                          ->  (1, VOCABULARY_SIZE) logits after the last token, keys, values
    decoder_step.onnx     (1, 1) token, (1,) its position, past keys, past values, cross keys, cross values
                          ->  (1, VOCABULARY_SIZE) logits after it, keys and values grown by one position
    *_int8.onnx           encoder and decoders with int8 weights (dynamic quantization), same inputs and outputs
    manifest.json         every constant and token range the phone runtime needs

Keys and values are (decoder layers, 1, heads, positions, width / heads); see cached_decoder.py.
"""

import hashlib
import json
from pathlib import Path

import numpy as np
import onnxruntime
import torch
from torch import nn
from onnxruntime.quantization import QuantType, quantize_dynamic
from torch.export import Dim

from synapse_model import config, tokens
from synapse_model.audio import LOG_FLOOR, LogMel
from synapse_model.cached_decoder import cross_attention_cache, decode_cached
from synapse_model.config import (
    HUMAN_NOTE_RATES,
    MAX_NOTE_RATE_SHARE,
    MIN_NOTE_RATE_SHARE,
    NOTE_SPACING_SHARE,
    ONSET_PEAK_FLOOR,
    ONSET_PEAK_MIN_GAP_FRAMES,
    ONSET_PEAK_THRESHOLD,
)
from synapse_model.generate import DEFAULT_TEMPERATURE, DIFFICULTY_STARS
from synapse_model.model import ENCODER_POSITIONS, ChartModel, load_checkpoint

OPSET = 18
TOLERANCE = 2e-3
QUANTIZED_GRAPHS = ("encoder", "decoder_prefill", "decoder_step")
QUANTIZED_SUFFIX = "_int8"


class Encoder(nn.Module):
    """The onset head's per-frame probabilities, whose peaks are the note times, and the decoder's cross-attention cache."""

    def __init__(self, model: ChartModel) -> None:
        super().__init__()
        self.model = model

    def forward(self, mel: torch.Tensor, star_rating: torch.Tensor) -> tuple[torch.Tensor, torch.Tensor, torch.Tensor]:
        memory = self.model.encode(mel, star_rating)
        cross_keys, cross_values = cross_attention_cache(self.model, memory)
        return torch.sigmoid(self.model.onset_logits(memory)), cross_keys, cross_values


class DecoderPrefill(nn.Module):
    """Reads a window's prompt in one pass."""

    def __init__(self, model: ChartModel) -> None:
        super().__init__()
        self.model = model

    def forward(self, token_ids: torch.Tensor, cross_keys: torch.Tensor, cross_values: torch.Tensor) -> tuple[torch.Tensor, torch.Tensor, torch.Tensor]:
        logits, keys, values = decode_cached(self.model, token_ids, torch.tensor(0), None, None, cross_keys, cross_values)
        return logits[:, -1, :], keys, values


class DecoderStep(nn.Module):
    """Appends one token to the cached sequence."""

    def __init__(self, model: ChartModel) -> None:
        super().__init__()
        self.model = model

    def forward(
        self,
        token_id: torch.Tensor,
        position: torch.Tensor,
        past_keys: torch.Tensor,
        past_values: torch.Tensor,
        cross_keys: torch.Tensor,
        cross_values: torch.Tensor,
    ) -> tuple[torch.Tensor, torch.Tensor, torch.Tensor]:
        logits, new_keys, new_values = decode_cached(self.model, token_id, position[0], past_keys, past_values, cross_keys, cross_values)
        return logits[:, -1, :], new_keys, new_values


def export_model(checkpoint_path: Path, out_dir: Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    # The fused inference kernels of nn.TransformerEncoderLayer have no ONNX equivalent.
    torch.backends.mha.set_fastpath_enabled(False)
    model = load_checkpoint(checkpoint_path, torch.device("cpu"))

    with torch.no_grad():
        sample_audio = torch.randn(1, 12 * config.SAMPLE_RATE) * 0.1
        sample_window = LogMel()(sample_audio)[:, : config.ENCODER_INPUT_FRAMES]
        sample_star_rating = torch.tensor([DIFFICULTY_STARS["hard"]])
        _onsets, cross_keys, cross_values = Encoder(model)(sample_window, sample_star_rating)
        prompt = torch.tensor([[tokens.BOS, tokens.DIFFICULTY_BASE + 3, tokens.SEP, tokens.TIME_BASE + 40, tokens.TAP]])
        _logits, keys, values = DecoderPrefill(model)(prompt, cross_keys, cross_values)
    long_prompt = torch.randint(0, tokens.VOCABULARY_SIZE, (1, 300))
    step_token = torch.tensor([[tokens.X_BASE + 4]])
    step_position = torch.tensor([prompt.shape[1]])
    step_inputs = {"token_id": step_token, "position": step_position, "past_keys": keys, "past_values": values, "cross_keys": cross_keys, "cross_values": cross_values}

    sample_count = Dim("samples", min=config.FFT_SIZE)
    prompt_length = Dim("prompt_length", min=1, max=config.MAX_SEQUENCE_TOKENS)
    cached_length = Dim("cached_length", min=1, max=config.MAX_SEQUENCE_TOKENS)
    cache_shape = {3: cached_length}
    export_graph(LogMel().eval(), (sample_audio,), out_dir / "log_mel.onnx", ["samples"], ["log_mel"], {"samples": {1: sample_count}})
    export_graph(Encoder(model).eval(), (sample_window, sample_star_rating), out_dir / "encoder.onnx", ["mel", "star_rating"], ["onset_probabilities", "cross_keys", "cross_values"], None)
    export_graph(
        DecoderPrefill(model).eval(), (prompt, cross_keys, cross_values), out_dir / "decoder_prefill.onnx",
        ["token_ids", "cross_keys", "cross_values"], ["logits", "keys", "values"],
        {"token_ids": {1: prompt_length}, "cross_keys": None, "cross_values": None},
    )
    export_graph(
        DecoderStep(model).eval(), tuple(step_inputs.values()), out_dir / "decoder_step.onnx",
        list(step_inputs), ["logits", "keys", "values"],
        {"token_id": None, "position": None, "past_keys": cache_shape, "past_values": cache_shape, "cross_keys": None, "cross_values": None},
    )

    verify(out_dir / "log_mel.onnx", LogMel().eval(), {"samples": sample_audio})
    verify(out_dir / "encoder.onnx", Encoder(model).eval(), {"mel": sample_window, "star_rating": sample_star_rating})
    verify(out_dir / "decoder_prefill.onnx", DecoderPrefill(model).eval(), {"token_ids": prompt, "cross_keys": cross_keys, "cross_values": cross_values})
    verify(out_dir / "decoder_prefill.onnx", DecoderPrefill(model).eval(), {"token_ids": long_prompt, "cross_keys": cross_keys, "cross_values": cross_values})
    verify(out_dir / "decoder_step.onnx", DecoderStep(model).eval(), step_inputs)

    quantize_graphs(out_dir)
    (out_dir / "manifest.json").write_text(json.dumps(manifest(model, model_version(checkpoint_path)), indent=2))
    print(f"exported to {out_dir}")


def export_graph(module: nn.Module, inputs: tuple, path: Path, input_names: list[str], output_names: list[str], dynamic_shapes: dict | None) -> None:
    with torch.no_grad():
        torch.onnx.export(
            module, inputs, str(path), input_names=input_names, output_names=output_names,
            dynamic_shapes=dynamic_shapes, opset_version=OPSET, dynamo=True, external_data=False,
        )
    print(f"wrote {path} ({path.stat().st_size / 1e6:.1f} MB)")


def quantize_graphs(out_dir: Path) -> None:
    """int8 weights for every MatMul; activations stay float and are quantized on the fly."""
    for name in QUANTIZED_GRAPHS:
        quantized_path = out_dir / f"{name}{QUANTIZED_SUFFIX}.onnx"
        quantize_dynamic(str(out_dir / f"{name}.onnx"), str(quantized_path), weight_type=QuantType.QInt8)
        print(f"wrote {quantized_path} ({quantized_path.stat().st_size / 1e6:.1f} MB)")


def model_version(checkpoint_path: Path) -> str:
    """Identifies the trained weights and the settings that turn their output into notes, so the
    phone and the bundled charts can tell charts made any other way apart."""
    digest = hashlib.sha256(checkpoint_path.read_bytes())
    charting = (
        ONSET_PEAK_THRESHOLD, ONSET_PEAK_MIN_GAP_FRAMES, ONSET_PEAK_FLOOR, MIN_NOTE_RATE_SHARE, MAX_NOTE_RATE_SHARE, NOTE_SPACING_SHARE,
        HUMAN_NOTE_RATES, DEFAULT_TEMPERATURE,
    )
    digest.update(repr(charting).encode())
    return digest.hexdigest()[:16]


def verify(path: Path, module: nn.Module, inputs: dict[str, torch.Tensor]) -> None:
    """Runs the ONNX graph and PyTorch on the same inputs and compares the outputs."""
    session = onnxruntime.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    with torch.no_grad():
        expected = module(*inputs.values())
    if isinstance(expected, torch.Tensor):
        expected = (expected,)

    actual = session.run(None, {name: tensor.numpy() for name, tensor in inputs.items()})
    difference = max(float(np.abs(output - tensor.numpy()).max()) for output, tensor in zip(actual, expected))
    if difference > TOLERANCE:
        raise RuntimeError(f"{path.name} differs from PyTorch by {difference}")
    print(f"verified {path.name}: max difference {difference:.2e}")


def manifest(model: ChartModel, version: str) -> dict:
    return {
        "model_version": version,
        "audio": {
            "sample_rate": config.SAMPLE_RATE,
            "hop_length": config.HOP_LENGTH,
            "fft_size": config.FFT_SIZE,
            "pad_each_side": config.FFT_SIZE // 2,
            "mel_bands": config.MEL_BANDS,
            "frames_per_second": config.FRAMES_PER_SECOND,
            "silence_value": float(np.log(LOG_FLOOR)),
        },
        "windows": {
            "window_frames": config.WINDOW_FRAMES,
            "margin_frames": config.MARGIN_FRAMES,
            "encoder_input_frames": config.ENCODER_INPUT_FRAMES,
            "encoder_positions": ENCODER_POSITIONS,
            "max_sequence_tokens": config.MAX_SEQUENCE_TOKENS,
            "prompt_budget_tokens": config.MAX_SEQUENCE_TOKENS // 2,
        },
        "tokens": {
            "vocabulary_size": tokens.VOCABULARY_SIZE,
            "pad": tokens.PAD,
            "bos": tokens.BOS,
            "eos": tokens.EOS,
            "sep": tokens.SEP,
            "difficulty_base": tokens.DIFFICULTY_BASE,
            "difficulty_buckets": config.DIFFICULTY_BUCKETS,
            "past_time_base": tokens.PAST_TIME_BASE,
            "time_base": tokens.TIME_BASE,
            "tap": tokens.TAP,
            "flick": tokens.FLICK,
            "hold": tokens.HOLD,
            "chain": tokens.CHAIN,
            "note_grammar": "TIME TYPE X, then DURATION for holds and chains, then X_MIDDLE X_END for chains",
            "x_base": tokens.X_BASE,
            "x_bins": config.X_BINS,
            "duration_base": tokens.DURATION_BASE,
            "duration_step_frames": config.DURATION_STEP_FRAMES,
            "max_duration_steps": config.MAX_DURATION_STEPS,
        },
        "onset_peaks": {
            "description": "the window's candidate notes are the frames where onset_probabilities is at least floor, above the frame before and not below the frame after (a plateau counts once, at its start); of peaks closer than min_gap_frames the strongest is kept. Frame 0 of onset_probabilities is margin_frames before the window; only frames inside the window count. playable_selection picks the note times; decode with the grammar fixed to them in order, then EOS",
            "threshold": ONSET_PEAK_THRESHOLD,
            "min_gap_frames": ONSET_PEAK_MIN_GAP_FRAMES,
            "playable_selection": "per window, from the peaks found at floor that start inside the song: expected = human rate * in-song window seconds, the human rate interpolated linearly in human_note_rates (stars, notes per second; clamped at the ends); spacing = max(min_gap_frames, ceil(note_spacing_share / human rate * frames_per_second)). Go through the peaks strongest first; stop once ceil(max_note_rate_share * expected) are kept, or at a peak under threshold once ceil(min_note_rate_share * expected) are kept; keep a peak at least spacing frames from every kept one and from the previous window's last note start. The kept frames, in order, are the window's note times",
            "floor": ONSET_PEAK_FLOOR,
            "min_note_rate_share": MIN_NOTE_RATE_SHARE,
            "max_note_rate_share": MAX_NOTE_RATE_SHARE,
            "note_spacing_share": NOTE_SPACING_SHARE,
            "human_note_rates": [list(point) for point in HUMAN_NOTE_RATES],
        },
        "temperature": DEFAULT_TEMPERATURE,
        "difficulty_stars": DIFFICULTY_STARS,
        "model": model.size.to_dict(),
    }
