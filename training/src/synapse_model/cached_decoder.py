"""The decoder run one step at a time with a key/value cache, for generation on the phone.

ChartModel.decode recomputes every position for each new token. Here each layer's self-attention
keys and values are kept, and the cross-attention keys and values of a window's encoder memory
are computed once, so a step costs one position. The math is nn.TransformerDecoderLayer's with
norm_first=True, reading the same weights; tests check both give the same logits.

Caches are stacked over layers: (layers, batch, heads, positions, head_width).
"""

import torch
from torch import nn
from torch.nn import functional

from synapse_model.model import ChartModel

QUERY, KEY, VALUE = 0, 1, 2


def cross_attention_cache(model: ChartModel, memory: torch.Tensor) -> tuple[torch.Tensor, torch.Tensor]:
    """Every layer's cross-attention keys and values for (batch, ENCODER_POSITIONS, width) memory."""
    keys = [split_heads(project(layer.multihead_attn, memory, KEY), model.size.heads) for layer in model.decoder.layers]
    values = [split_heads(project(layer.multihead_attn, memory, VALUE), model.size.heads) for layer in model.decoder.layers]
    return torch.stack(keys), torch.stack(values)


def decode_cached(
    model: ChartModel,
    tokens: torch.Tensor,
    first_position: torch.Tensor,
    past_keys: torch.Tensor | None,
    past_values: torch.Tensor | None,
    cross_keys: torch.Tensor,
    cross_values: torch.Tensor,
) -> tuple[torch.Tensor, torch.Tensor, torch.Tensor]:
    """Next-token logits (batch, length, VOCABULARY_SIZE) for `tokens`, which continue a sequence whose
    first `first_position` tokens are in the past caches (None when there are none), and the caches
    extended by `tokens`."""
    positions = first_position + torch.arange(tokens.shape[1], device=tokens.device)
    hidden = model.token_embedding(tokens) + model.decoder_position[positions] + model.time_token_positions(tokens)
    all_keys = []
    all_values = []

    for index, layer in enumerate(model.decoder.layers):
        layer_past_keys = None if past_keys is None else past_keys[index]
        layer_past_values = None if past_values is None else past_values[index]
        hidden, keys, values = cached_layer(
            layer, hidden, layer_past_keys, layer_past_values, cross_keys[index], cross_values[index], model.size.heads,
        )
        all_keys.append(keys)
        all_values.append(values)

    return model.output(model.decoder_norm(hidden)), torch.stack(all_keys), torch.stack(all_values)


def cached_layer(
    layer: nn.TransformerDecoderLayer,
    hidden: torch.Tensor,
    past_keys: torch.Tensor | None,
    past_values: torch.Tensor | None,
    cross_keys: torch.Tensor,
    cross_values: torch.Tensor,
    heads: int,
) -> tuple[torch.Tensor, torch.Tensor, torch.Tensor]:
    normed = layer.norm1(hidden)
    keys = with_past(past_keys, split_heads(project(layer.self_attn, normed, KEY), heads))
    values = with_past(past_values, split_heads(project(layer.self_attn, normed, VALUE), heads))
    hidden = hidden + attend(layer.self_attn, normed, keys, values, causal_mask(hidden.shape[1], keys.shape[2], hidden.device), heads)
    hidden = hidden + attend(layer.multihead_attn, layer.norm2(hidden), cross_keys, cross_values, None, heads)
    hidden = hidden + layer.linear2(layer.activation(layer.linear1(layer.norm3(hidden))))
    return hidden, keys, values


def with_past(past: torch.Tensor | None, new: torch.Tensor) -> torch.Tensor:
    if past is None:
        return new
    return torch.cat([past, new], dim=2)


def causal_mask(new_count: int, total_count: int, device: torch.device) -> torch.Tensor:
    """(new_count, total_count): the i-th new token sees every past token and the new ones up to itself."""
    past_count = total_count - new_count
    query_positions = past_count + torch.arange(new_count, device=device)
    return torch.arange(total_count, device=device)[None, :] <= query_positions[:, None]


def attend(
    attention: nn.MultiheadAttention,
    query_input: torch.Tensor,
    keys: torch.Tensor,
    values: torch.Tensor,
    mask: torch.Tensor | None,
    heads: int,
) -> torch.Tensor:
    queries = split_heads(project(attention, query_input, QUERY), heads)
    attended = functional.scaled_dot_product_attention(queries, keys, values, attn_mask=mask)
    batch, _heads, length, head_width = attended.shape
    return attention.out_proj(attended.transpose(1, 2).reshape(batch, length, heads * head_width))


def project(attention: nn.MultiheadAttention, inputs: torch.Tensor, part: int) -> torch.Tensor:
    width = attention.embed_dim
    weight = attention.in_proj_weight[part * width : (part + 1) * width]
    bias = attention.in_proj_bias[part * width : (part + 1) * width]
    return functional.linear(inputs, weight, bias)


def split_heads(projected: torch.Tensor, heads: int) -> torch.Tensor:
    """(batch, length, width) to (batch, heads, length, width / heads)."""
    batch, length, width = projected.shape
    return projected.reshape(batch, length, heads, width // heads).transpose(1, 2)
