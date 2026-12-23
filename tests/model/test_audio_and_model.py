import numpy as np
import torch

from synapse_model.audio import LogMel, compute_log_mel, mel_filterbank
from synapse_model.config import (
    ENCODER_INPUT_FRAMES,
    FFT_SIZE,
    MARGIN_FRAMES,
    MEL_BANDS,
    SAMPLE_RATE,
)
from synapse_model.model import ENCODER_POSITIONS, ChartModel, ModelSize, time_token_encoder_positions
from synapse_model.tokens import BOS, SEP, TAP, TIME_BASE, VOCABULARY_SIZE


def test_chunked_features_equal_a_single_pass():
    samples = np.random.default_rng(0).standard_normal(SAMPLE_RATE * 70).astype(np.float32) * 0.1

    chunked = compute_log_mel(samples, torch.device("cpu"))
    padded = torch.from_numpy(np.pad(samples, (FFT_SIZE // 2, FFT_SIZE // 2)))
    single_pass = LogMel()(padded[None])[0].numpy()

    assert chunked.shape == single_pass.shape
    assert np.abs(chunked - single_pass).max() < 1e-4


def test_sine_peaks_in_the_mel_band_of_its_frequency():
    seconds = np.arange(SAMPLE_RATE) / SAMPLE_RATE
    sine = np.sin(2 * np.pi * 1000 * seconds).astype(np.float32)

    features = compute_log_mel(sine, torch.device("cpu"))
    band_centres = np.argmax(mel_filterbank(), axis=1) * (SAMPLE_RATE / FFT_SIZE)
    loudest_band = int(np.argmax(features[50]))

    assert abs(band_centres[loudest_band] - 1000) < 100


def test_time_tokens_point_at_their_audio_frame_in_the_encoder():
    positions = time_token_encoder_positions()

    assert positions[TIME_BASE] == MARGIN_FRAMES // 2
    assert positions[TIME_BASE + 100] == (MARGIN_FRAMES + 100) // 2
    assert positions[TAP] == ENCODER_POSITIONS


def test_model_predicts_one_distribution_per_token():
    size = ModelSize(width=32, heads=2, encoder_layers=1, decoder_layers=1, feedforward=64)
    model = ChartModel(size, torch.zeros(MEL_BANDS), torch.ones(MEL_BANDS)).eval()
    mel = torch.zeros(2, ENCODER_INPUT_FRAMES, MEL_BANDS)
    tokens = torch.tensor([[BOS, SEP, TIME_BASE + 5], [BOS, SEP, TAP]])

    with torch.no_grad():
        logits, onset_logits = model(mel, torch.tensor([2.0, 5.0]), tokens)

    assert logits.shape == (2, 3, VOCABULARY_SIZE)
    assert onset_logits.shape == (2, ENCODER_INPUT_FRAMES)
