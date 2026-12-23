"""Constants shared by data preparation, the model, generation and ONNX export.

Changing any of these invalidates prepared data and trained checkpoints, and the phone
runtime must use the same values.
"""

# Audio features: 24 kHz mono, log-mel frames at 100 Hz. 24 kHz keeps hi-hats and cymbals
# (up to 12 kHz) and, unlike 22.05 kHz, divides into a whole-sample hop at 100 Hz.
SAMPLE_RATE = 24_000
HOP_LENGTH = 240
FFT_SIZE = 1024
MEL_BANDS = 80
FRAMES_PER_SECOND = SAMPLE_RATE // HOP_LENGTH

# Note times are mel frame indices (10 ms steps), not beat positions: the beat tracker the
# phone has is too unreliable to build note timing on.
# The model charts one window at a time and sees the previous window's notes as context.
WINDOW_FRAMES = 8 * FRAMES_PER_SECOND

# The encoder also hears a margin of audio before and after the window, and halves its
# frame rate with a strided convolution.
MARGIN_FRAMES = 1 * FRAMES_PER_SECOND
ENCODER_INPUT_FRAMES = WINDOW_FRAMES + 2 * MARGIN_FRAMES
ENCODER_STRIDE = 2

# Note attributes.
X_BINS = 16
DURATION_STEP_FRAMES = 5
MAX_DURATION_STEPS = 80
DIFFICULTY_BUCKETS = 10

MAX_SEQUENCE_TOKENS = 1024

# Game chart format (app/shared/src/commonMain/kotlin/com/letsmoe/synapse/chart/Chart.kt, generator/src/chart).
CHART_TIME_BASE = 480
CHART_BEATS_PER_PAGE = 4
FALLBACK_BPM = 120.0

# Training objective.
# Time targets are spread over neighbouring frames (Gaussian, in frames), so a note placed
# 10 ms off still earns most of the credit instead of counting as wrong as one 3 s off.
TIME_TARGET_SIGMA_FRAMES = 1.5
TIME_TARGET_RADIUS_FRAMES = 4
# x positions in osu! follow cursor flow, which the audio barely predicts.
X_LOSS_WEIGHT = 0.3
# The onset head predicts, per mel frame, whether a note starts there.
ONSET_LOSS_WEIGHT = 1.0
ONSET_POSITIVE_WEIGHT = 5.0

# The encoder hears the star rating scaled to 0..1 by this ceiling.
MAX_STAR_RATING = 10.0

# Generation: notes start at the onset head's peaks that reach the threshold, at least the gap
# apart; the decoder then only chooses each note's type, x and duration.
ONSET_PEAK_THRESHOLD = 0.75
ONSET_PEAK_MIN_GAP_FRAMES = 5
# Charts are made playable by touch window by window, against the human note rate at the star
# rating: osu! charts stream notes ~100 ms apart and pause for 15 s, which fingers cannot follow.
# A window keeps at most MAX_NOTE_RATE_SHARE of that rate, strongest peaks first; one sparser than
# MIN_NOTE_RATE_SHARE is topped up with weaker peaks down to ONSET_PEAK_FLOOR, so silence stays
# empty; and no two notes start closer than NOTE_SPACING_SHARE / rate seconds.
ONSET_PEAK_FLOOR = 0.5
MIN_NOTE_RATE_SHARE = 0.5
MAX_NOTE_RATE_SHARE = 1.5
NOTE_SPACING_SHARE = 0.5
# Median notes per second of the prepared osu! charts by star rating, as (stars, notes per second).
HUMAN_NOTE_RATES = (
    (0.75, 0.36), (1.25, 0.69), (1.75, 1.03), (2.25, 1.57), (2.75, 1.95), (3.25, 2.40), (3.75, 2.71), (4.25, 3.08),
    (4.75, 3.45), (5.25, 3.74), (5.75, 4.12), (6.25, 4.44), (6.75, 4.78), (7.25, 5.05), (7.75, 5.36),
)
