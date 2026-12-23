"""The training objective: a token loss shaped for timing, plus the onset head's loss."""

import torch
from torch import nn

from synapse_model.config import (
    ONSET_POSITIVE_WEIGHT,
    TIME_TARGET_RADIUS_FRAMES,
    TIME_TARGET_SIGMA_FRAMES,
    WINDOW_FRAMES,
    X_BINS,
    X_LOSS_WEIGHT,
)
from synapse_model.tokens import TIME_BASE, X_BASE

TIME_OFFSETS = torch.arange(-TIME_TARGET_RADIUS_FRAMES, TIME_TARGET_RADIUS_FRAMES + 1)
TIME_OFFSET_WEIGHTS = torch.exp(-(TIME_OFFSETS.float() ** 2) / (2 * TIME_TARGET_SIGMA_FRAMES**2))


def token_loss(logits: torch.Tensor, targets: torch.Tensor, loss_mask: torch.Tensor) -> torch.Tensor:
    """Cross-entropy over the masked targets, with smoothed TIME targets and down-weighted x tokens."""
    log_probabilities = torch.log_softmax(logits[loss_mask].float(), dim=-1)
    selected_targets = targets[loss_mask]

    per_token = -log_probabilities.gather(1, selected_targets[:, None]).squeeze(1)
    # Only TIME rows go through the smoothed loss: a non-TIME row has no neighbours to weigh, and
    # its NaN would reach the gradient even if torch.where discarded it in the forward pass.
    is_time = (selected_targets >= TIME_BASE) & (selected_targets < TIME_BASE + WINDOW_FRAMES)
    per_token = per_token.clone()
    per_token[is_time] = smoothed_time_loss(log_probabilities[is_time], selected_targets[is_time])

    weights = token_weights(selected_targets)
    return (per_token * weights).sum() / weights.sum()


def smoothed_time_loss(log_probabilities: torch.Tensor, targets: torch.Tensor) -> torch.Tensor:
    """Cross-entropy against a Gaussian over the target's neighbouring TIME tokens inside the window."""
    offsets = TIME_OFFSETS.to(targets.device)
    neighbours = targets[:, None] + offsets[None, :]
    inside_window = (neighbours >= TIME_BASE) & (neighbours < TIME_BASE + WINDOW_FRAMES)

    weights = TIME_OFFSET_WEIGHTS.to(targets.device)[None, :] * inside_window
    weights = weights / weights.sum(dim=1, keepdim=True)
    neighbour_log_probabilities = log_probabilities.gather(1, neighbours.clamp(0, log_probabilities.shape[1] - 1))
    return -(weights * neighbour_log_probabilities).sum(dim=1)


def token_weights(targets: torch.Tensor) -> torch.Tensor:
    is_x = (targets >= X_BASE) & (targets < X_BASE + X_BINS)
    weights = torch.ones_like(targets, dtype=torch.float32)
    return torch.where(is_x, torch.full_like(weights, X_LOSS_WEIGHT), weights)


def onset_loss(onset_logits: torch.Tensor, onset_targets: torch.Tensor) -> torch.Tensor:
    """Per-frame binary cross-entropy; note starts are rare, so positives weigh more."""
    positive_weight = torch.tensor(ONSET_POSITIVE_WEIGHT, device=onset_logits.device)
    return nn.functional.binary_cross_entropy_with_logits(onset_logits.float(), onset_targets, pos_weight=positive_weight)
