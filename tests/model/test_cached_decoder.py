import torch

from synapse_model.cached_decoder import cross_attention_cache, decode_cached
from synapse_model.config import ENCODER_INPUT_FRAMES, MEL_BANDS
from synapse_model.model import ChartModel, ModelSize
from synapse_model.tokens import BOS, HOLD, SEP, TAP, TIME_BASE, X_BASE, difficulty_token


def tiny_model() -> ChartModel:
    torch.manual_seed(0)
    size = ModelSize(width=32, heads=2, encoder_layers=1, decoder_layers=2, feedforward=64)
    return ChartModel(size, torch.zeros(MEL_BANDS), torch.ones(MEL_BANDS)).eval()


def sample_inputs(model: ChartModel) -> tuple[torch.Tensor, torch.Tensor]:
    mel = torch.randn(1, ENCODER_INPUT_FRAMES, MEL_BANDS)
    tokens = torch.tensor([[BOS, difficulty_token(3.0), SEP, TIME_BASE + 40, TAP, X_BASE + 5, TIME_BASE + 90, HOLD, X_BASE + 2]])
    with torch.no_grad():
        memory = model.encode(mel, torch.tensor([3.0]))
    return tokens, memory


def test_a_whole_prompt_at_once_matches_the_full_decoder():
    model = tiny_model()
    tokens, memory = sample_inputs(model)

    with torch.no_grad():
        expected = model.decode(tokens, memory)
        cross_keys, cross_values = cross_attention_cache(model, memory)
        logits, _keys, _values = decode_cached(model, tokens, torch.tensor(0), None, None, cross_keys, cross_values)

    assert torch.allclose(logits, expected, atol=1e-4)


def test_one_token_at_a_time_matches_the_full_decoder():
    model = tiny_model()
    tokens, memory = sample_inputs(model)
    prompt_length = 3

    with torch.no_grad():
        expected = model.decode(tokens, memory)[:, -1]
        cross_keys, cross_values = cross_attention_cache(model, memory)
        logits, keys, values = decode_cached(model, tokens[:, :prompt_length], torch.tensor(0), None, None, cross_keys, cross_values)
        for position in range(prompt_length, tokens.shape[1]):
            step_token = tokens[:, position : position + 1]
            logits, keys, values = decode_cached(model, step_token, torch.tensor(position), keys, values, cross_keys, cross_values)

    assert keys.shape[3] == tokens.shape[1]
    assert torch.allclose(logits[:, -1], expected, atol=1e-4)
