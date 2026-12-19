/** Synthetic tracks with known hit times and bar lines, used to check the generator. */

export const SAMPLE_RATE = 44100;

export interface SynthOptions {
  bpm: number;
  /** Silent lead-in before the first beat, in seconds. */
  offsetSec: number;
  bars: BarLayer[][];
}

type DrumLayer = "kick" | "snare" | "hats";

/**
 * What plays during one bar of four beats. Chords hold one triad for the whole
 * bar and move to the next one on the bar line, the way harmony usually does.
 */
export type BarLayer = DrumLayer | "chords";

export interface SynthTrack {
  mono: Float32Array;
  hitTimes: number[];
  durationSec: number;
  bpm: number;
  offsetSec: number;
}

export function synthesizeTrack(options: SynthOptions): SynthTrack {
  const beatSec = 60 / options.bpm;
  const durationSec = options.offsetSec + options.bars.length * 4 * beatSec + 2;
  const mono = new Float32Array(Math.round(durationSec * SAMPLE_RATE));
  const hitTimes: number[] = [];

  options.bars.forEach((layers, barIndex) => {
    const barStartSec = options.offsetSec + barIndex * 4 * beatSec;

    renderBar(mono, hitTimes, layers, barIndex, barStartSec, beatSec);
  });

  return { mono, hitTimes, durationSec, bpm: options.bpm, offsetSec: options.offsetSec };
}

function renderBar(
  mono: Float32Array,
  hitTimes: number[],
  layers: BarLayer[],
  barIndex: number,
  barStartSec: number,
  beatSec: number,
): void {
  for (const layer of layers) {
    if (layer === "chords") {
      renderChord(mono, CHORD_PROGRESSION_HZ[barIndex % CHORD_PROGRESSION_HZ.length], barStartSec, 4 * beatSec);
      continue;
    }

    renderLayer(mono, hitTimes, layer, barStartSec, beatSec);
  }
}

function renderLayer(
  mono: Float32Array,
  hitTimes: number[],
  layer: DrumLayer,
  barStartSec: number,
  beatSec: number,
): void {
  for (const beatOffset of beatOffsetsFor(layer)) {
    const timeSec = barStartSec + beatOffset * beatSec;

    renderHit(mono, layer, timeSec);
    hitTimes.push(timeSec);
  }
}

function beatOffsetsFor(layer: DrumLayer): number[] {
  if (layer === "kick") return [0, 1, 2, 3];
  if (layer === "snare") return [1, 3];

  return [0, 0.5, 1, 1.5, 2, 2.5, 3, 3.5];
}

function renderHit(mono: Float32Array, layer: DrumLayer, timeSec: number): void {
  const voice = VOICE_SHAPES[layer];
  const start = Math.round(timeSec * SAMPLE_RATE);
  const length = Math.round(voice.decaySec * 4 * SAMPLE_RATE);

  for (let offset = 0; offset < length; offset++) {
    const index = start + offset;

    if (index >= mono.length) break;

    mono[index] += sampleAt(voice, offset / SAMPLE_RATE, offset);
  }
}

interface VoiceShape {
  carrierHz: number;
  decaySec: number;
  amplitude: number;
  noisy: boolean;
}

const VOICE_SHAPES: Record<DrumLayer, VoiceShape> = {
  kick: { carrierHz: 55, decaySec: 0.12, amplitude: 1, noisy: false },
  snare: { carrierHz: 900, decaySec: 0.08, amplitude: 0.6, noisy: true },
  hats: { carrierHz: 6000, decaySec: 0.02, amplitude: 0.25, noisy: true },
};

function sampleAt(voice: VoiceShape, elapsedSec: number, offset: number): number {
  const envelope = Math.exp(-elapsedSec / voice.decaySec) * voice.amplitude;
  const carrier = Math.sin(2 * Math.PI * voice.carrierHz * elapsedSec);

  if (!voice.noisy) {
    return envelope * carrier;
  }

  return envelope * carrier * pseudoNoise(offset);
}

const CHORD_PROGRESSION_HZ = [
  [220, 277.18, 329.63],
  [196, 246.94, 293.66],
  [174.61, 220, 261.63],
  [164.81, 207.65, 246.94],
];
const CHORD_AMPLITUDE = 0.12;
// Short enough to keep the change on the bar line, long enough not to click.
const CHORD_FADE_SEC = 0.01;

function renderChord(mono: Float32Array, chordHz: number[], startSec: number, lengthSec: number): void {
  const start = Math.round(startSec * SAMPLE_RATE);
  const end = Math.min(mono.length, Math.round((startSec + lengthSec) * SAMPLE_RATE));

  for (let index = start; index < end; index++) {
    mono[index] += chordSample(chordHz, (index - start) / SAMPLE_RATE, (end - index) / SAMPLE_RATE);
  }
}

function chordSample(chordHz: number[], elapsedSec: number, remainingSec: number): number {
  const fade = Math.min(1, elapsedSec / CHORD_FADE_SEC, remainingSec / CHORD_FADE_SEC);
  let total = 0;

  for (const hz of chordHz) {
    total += Math.sin(2 * Math.PI * hz * elapsedSec);
  }

  return CHORD_AMPLITUDE * fade * total;
}

/** Deterministic noise so a failing test reproduces exactly. */
function pseudoNoise(index: number): number {
  const value = Math.sin(index * 12.9898) * 43758.5453;

  return (value - Math.floor(value)) * 2 - 1;
}
