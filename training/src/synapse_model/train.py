"""Training loop: teacher-forced cross-entropy on the window's tokens, with periodic validation.

Validation reports the teacher-forced loss and, more tellingly, onset F1 of sampled
windows against the human charts. Those windows are prompted with the human past notes, so
the F1 is optimistic; `synapse-model evaluate` charts whole songs from the model's own notes.
The best-F1 checkpoint is kept as best.pt.
"""

import math
import random
import time
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
import torch
from torch import nn
from torch.utils.data import DataLoader
from tqdm import tqdm

from synapse_model.dataset import (
    Batch,
    MelStore,
    TrainingWindows,
    ValidationWindows,
    collate,
    load_charts,
    load_index,
)
from synapse_model.generate import ONSET_TOLERANCE_FRAMES, OnsetCounts, chart_windows, onset_peak_frames
from synapse_model.losses import onset_loss, token_loss
from synapse_model.config import ONSET_LOSS_WEIGHT, ONSET_PEAK_THRESHOLD, WINDOW_FRAMES
from synapse_model.model import ChartModel, ModelSize, save_checkpoint
from synapse_model.preview import PreviewWriter, start_preview_server
from synapse_model.tokens import TIME_BASE, decode_window


@dataclass(frozen=True)
class TrainingSettings:
    data_dir: Path
    out_dir: Path
    steps: int
    batch_size: int
    learning_rate: float
    warmup_steps: int
    evaluate_every: int
    sampled_windows: int
    temperature: float
    augment: bool
    workers: int
    seed: int
    compile_model: bool
    preview_every: int
    preview_port: int
    preview_songs: tuple[Path, ...]


def train(settings: TrainingSettings, size: ModelSize) -> None:
    random.seed(settings.seed)
    torch.manual_seed(settings.seed)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    settings.out_dir.mkdir(parents=True, exist_ok=True)

    index = load_index(settings.data_dir)
    mel_store = MelStore(settings.data_dir / "mels")
    training_charts = load_charts(index, validation=False)
    validation = ValidationWindows(load_charts(index, validation=True), mel_store)
    print(f"{len(training_charts)} training charts, {len(validation)} validation windows")

    statistics = index["mel_statistics"]
    model = ChartModel(size, torch.tensor(statistics["mean"]), torch.tensor(statistics["std"])).to(device)
    print(f"{sum(parameter.numel() for parameter in model.parameters()) / 1e6:.1f} M parameters on {device}")

    training_windows = TrainingWindows(training_charts, mel_store, settings.steps * settings.batch_size, settings.augment)
    loader = DataLoader(
        training_windows, batch_size=settings.batch_size, collate_fn=collate,
        num_workers=settings.workers, pin_memory=True, persistent_workers=settings.workers > 0,
        worker_init_fn=seed_worker,
    )
    preview = PreviewWriter(settings.data_dir, settings.out_dir / "preview", index, list(settings.preview_songs), settings.temperature)
    print(f"preview player: {start_preview_server(settings.out_dir / 'preview', settings.preview_port)}")
    run_training(model, loader, validation, preview, settings, device)


def seed_worker(worker_id: int) -> None:
    worker_seed = torch.initial_seed() % 2**32
    random.seed(worker_seed + worker_id)
    np.random.seed((worker_seed + worker_id) % 2**32)


def run_training(
    model: ChartModel,
    loader: DataLoader,
    validation: ValidationWindows,
    preview: PreviewWriter,
    settings: TrainingSettings,
    device: torch.device,
) -> None:
    optimizer = torch.optim.AdamW(model.parameters(), lr=settings.learning_rate, weight_decay=0.01, betas=(0.9, 0.98))
    scheduler = torch.optim.lr_scheduler.LambdaLR(optimizer, lambda step: learning_rate_factor(step, settings))
    forward = training_forward(model, settings.compile_model)
    progress_state = ProgressState()
    progress = tqdm(enumerate(loader, start=1), total=settings.steps, unit="step", dynamic_ncols=True)

    for step, batch in progress:
        progress_state.record_loss(training_step(model, forward, batch.to(device), optimizer, scheduler))
        progress.set_postfix(loss=f"{progress_state.average_loss():.3f}", lr=f"{scheduler.get_last_lr()[0]:.1e}")
        report_progress(step, model, validation, preview, settings, progress_state, device)


@dataclass
class ProgressState:
    """Smoothed training loss, the latest validation metrics and the best onset F1 so far."""

    recent_losses: list[float] = field(default_factory=list)
    latest_metrics: dict = field(default_factory=dict)
    best_f1: float = -1.0

    def record_loss(self, loss: float) -> None:
        self.recent_losses = self.recent_losses[-99:] + [loss]

    def average_loss(self) -> float:
        return sum(self.recent_losses) / len(self.recent_losses)


def report_progress(
    step: int,
    model: ChartModel,
    validation: ValidationWindows,
    preview: PreviewWriter,
    settings: TrainingSettings,
    progress_state: ProgressState,
    device: torch.device,
) -> None:
    is_last_step = step == settings.steps
    if step % settings.evaluate_every == 0 or is_last_step:
        progress_state.latest_metrics = evaluate(model, validation, settings, step, device)
        progress_state.best_f1 = save_checkpoints(model, settings, step, progress_state.latest_metrics, progress_state.best_f1)

    if step % settings.preview_every == 0 or is_last_step:
        preview.write_step(model, step, {"training_loss": progress_state.average_loss(), **progress_state.latest_metrics})


def training_forward(model: ChartModel, compile_model: bool):
    """The training forward pass, optionally compiled; token lengths vary, so shapes are dynamic."""
    if not compile_model:
        return model
    return torch.compile(model, dynamic=True)


def learning_rate_factor(step: int, settings: TrainingSettings) -> float:
    """Linear warmup, then cosine decay to 5% of the peak."""
    if step < settings.warmup_steps:
        return (step + 1) / settings.warmup_steps
    progress = (step - settings.warmup_steps) / max(1, settings.steps - settings.warmup_steps)
    return 0.05 + 0.95 * 0.5 * (1 + math.cos(math.pi * min(1.0, progress)))


def training_step(model: ChartModel, forward, batch: Batch, optimizer, scheduler) -> float:
    model.train()
    with torch.autocast(device_type=batch.mel.device.type, dtype=torch.bfloat16):
        token_logits, onset_logits = forward(batch.mel, batch.star_ratings, batch.inputs)
        loss = combined_loss(token_logits, onset_logits, batch)

    optimizer.zero_grad(set_to_none=True)
    loss.backward()
    nn.utils.clip_grad_norm_(model.parameters(), 1.0)
    optimizer.step()
    scheduler.step()
    return float(loss)


def combined_loss(token_logits: torch.Tensor, onset_logits: torch.Tensor, batch: Batch) -> torch.Tensor:
    tokens = token_loss(token_logits, batch.targets, batch.loss_mask)
    return tokens + ONSET_LOSS_WEIGHT * onset_loss(onset_logits, batch.onset_targets)


def evaluate(model: ChartModel, validation: ValidationWindows, settings: TrainingSettings, step: int, device: torch.device) -> dict:
    metrics = validation_losses(model, validation, settings, device)
    metrics.update(sampled_onset_metrics(model, validation, settings.sampled_windows, settings.temperature, device))
    tqdm.write(f"step {step}: " + ", ".join(f"{name} {value:.3f}" for name, value in metrics.items()))
    return metrics


def save_checkpoints(model: ChartModel, settings: TrainingSettings, step: int, metrics: dict, best_f1: float) -> float:
    """Always saves last.pt; saves best.pt when onset F1 improved. Returns the best F1 so far."""
    save_checkpoint(settings.out_dir / "last.pt", model, step, metrics)
    if metrics["onset_f1"] <= best_f1:
        return best_f1

    save_checkpoint(settings.out_dir / "best.pt", model, step, metrics)
    tqdm.write(f"  new best onset F1, saved {settings.out_dir / 'best.pt'}")
    return metrics["onset_f1"]


@dataclass
class ValidationTotals:
    token_loss: float = 0.0
    onset_loss: float = 0.0
    tokens: int = 0
    batches: int = 0
    time_targets: int = 0
    times_within_50_ms: int = 0

    def add(self, token_logits: torch.Tensor, onset_logits: torch.Tensor, batch: Batch) -> None:
        token_count = int(batch.loss_mask.sum())
        self.token_loss += float(token_loss(token_logits, batch.targets, batch.loss_mask)) * token_count
        self.tokens += token_count
        self.onset_loss += float(onset_loss(onset_logits, batch.onset_targets))
        self.batches += 1
        targets, guesses = time_targets_and_guesses(token_logits, batch)
        self.time_targets += len(targets)
        self.times_within_50_ms += int(((guesses - targets).abs() <= ONSET_TOLERANCE_FRAMES).sum())

    def metrics(self) -> dict:
        return {
            "validation_loss": self.token_loss / max(1, self.tokens),
            "validation_onset_loss": self.onset_loss / max(1, self.batches),
            "time_within_50ms": self.times_within_50_ms / max(1, self.time_targets),
        }


def time_targets_and_guesses(token_logits: torch.Tensor, batch: Batch) -> tuple[torch.Tensor, torch.Tensor]:
    """Teacher-forced next-note times: the human's, and the model's most likely TIME token."""
    targets = batch.targets[batch.loss_mask]
    is_time = (targets >= TIME_BASE) & (targets < TIME_BASE + WINDOW_FRAMES)
    time_logits = token_logits[batch.loss_mask][is_time][:, TIME_BASE : TIME_BASE + WINDOW_FRAMES]
    return targets[is_time] - TIME_BASE, time_logits.argmax(dim=-1)


@torch.no_grad()
def validation_losses(model: ChartModel, validation: ValidationWindows, settings: TrainingSettings, device: torch.device) -> dict:
    model.eval()
    loader = DataLoader(validation, batch_size=settings.batch_size, collate_fn=collate, num_workers=settings.workers)
    totals = ValidationTotals()

    for batch in loader:
        batch = batch.to(device)
        with torch.autocast(device_type=device.type, dtype=torch.bfloat16):
            token_logits, onset_logits = model(batch.mel, batch.star_ratings, batch.inputs)
        totals.add(token_logits, onset_logits, batch)

    return totals.metrics()


@torch.no_grad()
def sampled_onset_metrics(
    model: ChartModel, validation: ValidationWindows, window_count: int, temperature: float, device: torch.device,
) -> dict:
    """Samples evenly spread validation windows (prompted with the human past notes) and scores their onsets."""
    model.eval()
    indices = np.linspace(0, len(validation) - 1, min(window_count, len(validation))).astype(int)
    examples = [validation[int(index)] for index in indices]
    starts = [validation.windows[int(index)][1] for index in indices]
    counts = OnsetCounts()

    for batch_start in range(0, len(examples), 32):
        batch_examples = examples[batch_start : batch_start + 32]
        mel = torch.from_numpy(np.stack([example.mel for example in batch_examples])).to(device)
        prompts = [example.tokens[: example.separator_index + 1] for example in batch_examples]
        star_ratings = [example.star_rating for example in batch_examples]
        batch_starts = starts[batch_start : batch_start + 32]
        with torch.autocast(device_type=device.type, dtype=torch.bfloat16):
            notes = chart_windows(model, mel, star_ratings, prompts, batch_starts, temperature, confident_note_frames)
        score_windows(counts, notes, batch_examples, batch_starts)

    return {"onset_f1": counts.f1(), "density_ratio": counts.density_ratio()}


def confident_note_frames(row: int, probabilities: np.ndarray) -> list[int]:
    """Every peak at ONSET_PEAK_THRESHOLD, unshaped for touch, so the score measures the onset head itself."""
    return onset_peak_frames(probabilities, ONSET_PEAK_THRESHOLD)


def score_windows(counts: OnsetCounts, notes_per_window: list, examples: list, starts: list[int]) -> None:
    for notes, example, start in zip(notes_per_window, examples, starts):
        predicted = [note.frame for note in notes]
        reference = [note.frame for note in decode_window(example.tokens, start)]
        counts.add(predicted, reference)

