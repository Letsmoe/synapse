"""Audio decoding (via ffmpeg) and the log-mel front end.

The front end is a torch module built from a convolution, so the exact same
computation exports to ONNX and runs on the phone.
"""

import subprocess
from pathlib import Path

import numpy as np
import torch
from torch import nn

from synapse_model.config import FFT_SIZE, HOP_LENGTH, MEL_BANDS, SAMPLE_RATE

LOG_FLOOR = 1e-6


def decode_audio(path: Path, sample_rate: int) -> np.ndarray:
    """Mono float32 samples in [-1, 1] at `sample_rate`."""
    command = [
        "ffmpeg", "-nostdin", "-loglevel", "error", "-i", str(path),
        "-ac", "1", "-ar", str(sample_rate), "-f", "f32le", "-",
    ]
    result = subprocess.run(command, capture_output=True, check=True)
    return np.frombuffer(result.stdout, dtype=np.float32).copy()


def hertz_to_mel(hertz: np.ndarray) -> np.ndarray:
    return 2595.0 * np.log10(1.0 + hertz / 700.0)


def mel_to_hertz(mel: np.ndarray) -> np.ndarray:
    return 700.0 * (10.0 ** (mel / 2595.0) - 1.0)


def mel_filterbank() -> np.ndarray:
    """Triangular HTK mel filters, shape (MEL_BANDS, FFT_SIZE // 2 + 1)."""
    bin_count = FFT_SIZE // 2 + 1
    bin_hertz = np.linspace(0.0, SAMPLE_RATE / 2, bin_count)
    edge_mels = np.linspace(hertz_to_mel(np.array(30.0)), hertz_to_mel(np.array(SAMPLE_RATE / 2)), MEL_BANDS + 2)
    edge_hertz = mel_to_hertz(edge_mels)

    lower, center, upper = edge_hertz[:-2, None], edge_hertz[1:-1, None], edge_hertz[2:, None]
    rising = (bin_hertz[None, :] - lower) / (center - lower)
    falling = (upper - bin_hertz[None, :]) / (upper - center)
    return np.maximum(0.0, np.minimum(rising, falling)).astype(np.float32)


def fourier_kernels() -> np.ndarray:
    """Hann-windowed DFT basis as conv1d weights, shape (2 * bins, 1, FFT_SIZE): real rows, then imaginary rows."""
    bin_count = FFT_SIZE // 2 + 1
    sample_index = np.arange(FFT_SIZE)
    window = 0.5 - 0.5 * np.cos(2 * np.pi * sample_index / FFT_SIZE)
    phase = 2 * np.pi * np.outer(np.arange(bin_count), sample_index) / FFT_SIZE
    kernels = np.concatenate([np.cos(phase) * window, -np.sin(phase) * window])
    return kernels[:, None, :].astype(np.float32)


class LogMel(nn.Module):
    """Mono samples (batch, samples) at SAMPLE_RATE to log-mel frames (batch, frames, MEL_BANDS).

    No padding: frame i covers samples [i * HOP_LENGTH, i * HOP_LENGTH + FFT_SIZE). Callers pad
    the song by FFT_SIZE // 2 on both sides so frame i is centred on song sample i * HOP_LENGTH.
    """

    def __init__(self) -> None:
        super().__init__()
        self.register_buffer("fourier", torch.from_numpy(fourier_kernels()))
        self.register_buffer("filterbank", torch.from_numpy(mel_filterbank()))

    def forward(self, samples: torch.Tensor) -> torch.Tensor:
        spectrum = nn.functional.conv1d(samples[:, None, :], self.fourier, stride=HOP_LENGTH)
        real, imaginary = spectrum.chunk(2, dim=1)
        power = real * real + imaginary * imaginary
        mel = torch.matmul(self.filterbank, power)
        return torch.log(mel + LOG_FLOOR).transpose(1, 2)


def compute_log_mel(samples: np.ndarray, device: torch.device) -> np.ndarray:
    """Log-mel frames at 100 Hz for a whole song, frame i centred on sample i * HOP_LENGTH.

    Computed in chunks whose inputs overlap by FFT_SIZE, so the result matches one pass.
    """
    log_mel = LogMel().to(device)
    frame_count = len(samples) // HOP_LENGTH + 1
    chunk_frames = 6000
    padded = np.pad(samples, (FFT_SIZE // 2, FFT_SIZE // 2 + chunk_frames * HOP_LENGTH))
    chunks = []

    with torch.no_grad():
        for first_frame in range(0, frame_count, chunk_frames):
            chunks.append(mel_chunk(log_mel, padded, first_frame, chunk_frames, device))

    return np.concatenate(chunks)[:frame_count]


def mel_chunk(log_mel: LogMel, padded: np.ndarray, first_frame: int, chunk_frames: int, device: torch.device) -> np.ndarray:
    start_sample = first_frame * HOP_LENGTH
    end_sample = start_sample + (chunk_frames - 1) * HOP_LENGTH + FFT_SIZE
    chunk = torch.from_numpy(padded[start_sample:end_sample]).to(device)
    return log_mel(chunk[None, :])[0].cpu().numpy()
