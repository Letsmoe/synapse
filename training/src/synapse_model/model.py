"""Encoder-decoder chart model.

Encoder: one window of log-mel frames (plus margins), convolutional stem at half frame
rate, transformer with full attention inside the window.
Decoder: causal transformer over the note tokens (recent past notes, then the window's
notes) with cross-attention to the encoder.

The encoder also hears the chart's star rating, so the onset head can learn each
difficulty's density: it predicts, for every mel frame, whether a note starts there, and
its peaks are the times of generated notes.

Each TIME token also receives the encoder's positional embedding of the audio frame it
names, so cross-attention can line notes up with the audio without learning the mapping.
"""

from dataclasses import asdict, dataclass

import torch
from torch import nn

from synapse_model.config import (
    ENCODER_INPUT_FRAMES,
    ENCODER_STRIDE,
    MARGIN_FRAMES,
    MAX_SEQUENCE_TOKENS,
    MAX_STAR_RATING,
    MEL_BANDS,
    WINDOW_FRAMES,
)
from synapse_model.tokens import TIME_BASE, VOCABULARY_SIZE

ENCODER_POSITIONS = ENCODER_INPUT_FRAMES // ENCODER_STRIDE


@dataclass(frozen=True)
class ModelSize:
    width: int = 256
    heads: int = 4
    encoder_layers: int = 4
    decoder_layers: int = 4
    feedforward: int = 1024
    dropout: float = 0.1

    def to_dict(self) -> dict:
        return asdict(self)


class ChartModel(nn.Module):
    def __init__(self, size: ModelSize, mel_mean: torch.Tensor, mel_std: torch.Tensor) -> None:
        super().__init__()
        self.size = size
        self.register_buffer("mel_mean", mel_mean.float())
        self.register_buffer("mel_std", mel_std.float())
        self.register_buffer("token_encoder_position", time_token_encoder_positions())

        self.stem = nn.Sequential(
            nn.Conv1d(MEL_BANDS, size.width, kernel_size=3, padding=1),
            nn.GELU(),
            nn.Conv1d(size.width, size.width, kernel_size=3, stride=ENCODER_STRIDE, padding=1),
            nn.GELU(),
        )
        self.encoder_position = nn.Parameter(torch.randn(ENCODER_POSITIONS, size.width) * 0.02)
        self.difficulty_embedding = nn.Sequential(nn.Linear(1, size.width), nn.GELU(), nn.Linear(size.width, size.width))
        self.encoder = nn.TransformerEncoder(transformer_encoder_layer(size), size.encoder_layers, enable_nested_tensor=False)
        self.encoder_norm = nn.LayerNorm(size.width)
        # One logit per mel frame: each encoder position covers ENCODER_STRIDE frames.
        self.onset_head = nn.Linear(size.width, ENCODER_STRIDE)

        self.token_embedding = nn.Embedding(VOCABULARY_SIZE, size.width)
        self.decoder_position = nn.Parameter(torch.randn(MAX_SEQUENCE_TOKENS, size.width) * 0.02)
        self.decoder = nn.TransformerDecoder(transformer_decoder_layer(size), size.decoder_layers)
        self.decoder_norm = nn.LayerNorm(size.width)
        self.output = nn.Linear(size.width, VOCABULARY_SIZE, bias=False)
        self.output.weight = self.token_embedding.weight

    def encode(self, mel: torch.Tensor, star_ratings: torch.Tensor) -> torch.Tensor:
        """(batch, ENCODER_INPUT_FRAMES, MEL_BANDS) raw log-mel and (batch,) star ratings to
        (batch, ENCODER_POSITIONS, width)."""
        normalized = (mel - self.mel_mean) / self.mel_std
        features = self.stem(normalized.transpose(1, 2)).transpose(1, 2)
        difficulty = self.difficulty_embedding(scaled_star_ratings(star_ratings).to(features.dtype)[:, None])
        return self.encoder_norm(self.encoder(features + self.encoder_position + difficulty[:, None, :]))

    def decode(self, tokens: torch.Tensor, memory: torch.Tensor) -> torch.Tensor:
        """(batch, length) tokens to (batch, length, VOCABULARY_SIZE) next-token logits."""
        length = tokens.shape[1]
        embedded = self.token_embedding(tokens) + self.decoder_position[:length] + self.time_token_positions(tokens)
        causal_mask = nn.Transformer.generate_square_subsequent_mask(length, device=tokens.device, dtype=embedded.dtype)
        hidden = self.decoder(embedded, memory, tgt_mask=causal_mask, tgt_is_causal=True)
        return self.output(self.decoder_norm(hidden))

    def onset_logits(self, memory: torch.Tensor) -> torch.Tensor:
        """(batch, ENCODER_POSITIONS, width) memory to (batch, ENCODER_INPUT_FRAMES) per-frame onset logits."""
        return self.onset_head(memory).reshape(memory.shape[0], -1)

    def forward(self, mel: torch.Tensor, star_ratings: torch.Tensor, tokens: torch.Tensor) -> tuple[torch.Tensor, torch.Tensor]:
        """Next-token logits for `tokens` and onset logits for every frame of `mel`."""
        memory = self.encode(mel, star_ratings)
        return self.decode(tokens, memory), self.onset_logits(memory)

    def time_token_positions(self, tokens: torch.Tensor) -> torch.Tensor:
        """The encoder positional embedding for TIME tokens, zero for every other token."""
        position_table = torch.cat([self.encoder_position, torch.zeros_like(self.encoder_position[:1])])
        return position_table[self.token_encoder_position[tokens]]


def scaled_star_ratings(star_ratings: torch.Tensor) -> torch.Tensor:
    return star_ratings.float().clamp(0.0, MAX_STAR_RATING) / MAX_STAR_RATING


def time_token_encoder_positions() -> torch.Tensor:
    """For each token id, the encoder position of the frame a TIME token names; ENCODER_POSITIONS (a zero row) otherwise."""
    positions = torch.full((VOCABULARY_SIZE,), ENCODER_POSITIONS, dtype=torch.long)
    window_frames = torch.arange(WINDOW_FRAMES)
    positions[TIME_BASE + window_frames] = (MARGIN_FRAMES + window_frames) // ENCODER_STRIDE
    return positions


def transformer_encoder_layer(size: ModelSize) -> nn.TransformerEncoderLayer:
    return nn.TransformerEncoderLayer(
        size.width, size.heads, size.feedforward, size.dropout, activation="gelu", batch_first=True, norm_first=True,
    )


def transformer_decoder_layer(size: ModelSize) -> nn.TransformerDecoderLayer:
    return nn.TransformerDecoderLayer(
        size.width, size.heads, size.feedforward, size.dropout, activation="gelu", batch_first=True, norm_first=True,
    )


def save_checkpoint(path, model: ChartModel, step: int, metrics: dict) -> None:
    torch.save({"size": model.size.to_dict(), "state": model.state_dict(), "step": step, "metrics": metrics}, path)


def load_checkpoint(path, device: torch.device) -> ChartModel:
    checkpoint = torch.load(path, map_location=device, weights_only=True)
    state = checkpoint["state"]
    model = ChartModel(ModelSize(**checkpoint["size"]), state["mel_mean"], state["mel_std"])
    model.load_state_dict(state)
    return model.to(device).eval()
