"""Parser for osu! standard .osu files, keeping what chart conversion needs: hit object
times, positions, hitsounds and the shape of each slider's path.

Format reference: https://osu.ppy.sh/wiki/en/Client/File_formats/osu_%28file_format%29
"""

import math
from dataclasses import dataclass, field
from enum import Enum

PLAYFIELD_WIDTH = 512.0
SLIDER_BASE_VELOCITY = 100.0
CURVE_SAMPLES_PER_SEGMENT = 32

TYPE_BIT_CIRCLE = 1
TYPE_BIT_SLIDER = 2
TYPE_BIT_SPINNER = 8
HITSOUND_FINISH = 4

Point = tuple[float, float]


class OsuObjectKind(Enum):
    CIRCLE = "circle"
    SLIDER = "slider"
    SPINNER = "spinner"


@dataclass(frozen=True)
class TimingPoint:
    time_ms: float
    beat_length: float
    uninherited: bool


@dataclass
class OsuObject:
    kind: OsuObjectKind
    time_ms: float
    end_ms: float
    x: float
    hitsound: int
    # Slider only: the path as a dense polyline, already cut to the slider's length.
    path: list[Point] = field(default_factory=list)
    slides: int = 1

    def x_at(self, progress: float) -> float:
        """Horizontal position at `progress` (0..1) of the whole slider, repeats included."""
        if len(self.path) < 2:
            return self.x

        slide_position = min(progress, 1.0) * self.slides
        slide_index = min(int(slide_position), self.slides - 1)
        along = slide_position - slide_index
        if slide_index % 2 == 1:
            along = 1 - along
        return point_at_fraction(self.path, along)[0]


@dataclass
class OsuBeatmap:
    mode: int
    beatmap_id: int
    version: str
    objects: list[OsuObject]


def parse_osu(text: str) -> OsuBeatmap:
    sections = split_sections(text)
    general = key_values(sections.get("General", []))
    metadata = key_values(sections.get("Metadata", []))
    difficulty = key_values(sections.get("Difficulty", []))
    timing_points = parse_timing_points(sections.get("TimingPoints", []))
    slider_multiplier = float(difficulty.get("SliderMultiplier", "1.4"))

    objects = []
    for line in sections.get("HitObjects", []):
        parsed = parse_object(line.split(","), timing_points, slider_multiplier)
        if parsed is not None:
            objects.append(parsed)

    return OsuBeatmap(
        mode=int(general.get("Mode", "0")),
        beatmap_id=integer_or_zero(metadata.get("BeatmapID")),
        version=metadata.get("Version", ""),
        objects=sorted(objects, key=lambda osu_object: osu_object.time_ms),
    )


def integer_or_zero(text: str | None) -> int:
    if text is None or not text.strip().lstrip("-").isdigit():
        return 0
    return int(text)


def split_sections(text: str) -> dict[str, list[str]]:
    sections: dict[str, list[str]] = {}
    current: list[str] = []

    for raw_line in text.splitlines():
        line = raw_line.strip()
        if line.startswith("[") and line.endswith("]"):
            current = sections.setdefault(line[1:-1], [])
            continue
        if line and not line.startswith("//"):
            current.append(line)

    return sections


def key_values(lines: list[str]) -> dict[str, str]:
    pairs = [line.split(":", 1) for line in lines if ":" in line]
    return {key.strip(): value.strip() for key, value in pairs}


def parse_timing_points(lines: list[str]) -> list[TimingPoint]:
    points = []

    for line in lines:
        fields = line.split(",")
        if len(fields) < 2:
            continue
        # Files older than v6 have no uninherited column; every point there is uninherited.
        uninherited = len(fields) < 7 or fields[6] == "1"
        points.append(TimingPoint(float(fields[0]), float(fields[1]), uninherited))

    return sorted(points, key=lambda point: point.time_ms)


def parse_object(fields: list[str], timing_points: list[TimingPoint], slider_multiplier: float) -> OsuObject | None:
    if len(fields) < 5:
        return None

    x, y, time_ms, type_bits, hitsound = float(fields[0]), float(fields[1]), float(fields[2]), int(fields[3]), int(fields[4])

    if type_bits & TYPE_BIT_CIRCLE:
        return OsuObject(OsuObjectKind.CIRCLE, time_ms, time_ms, x, hitsound)
    if type_bits & TYPE_BIT_SLIDER and len(fields) >= 8:
        return parse_slider(fields, (x, y), time_ms, hitsound, timing_points, slider_multiplier)
    if type_bits & TYPE_BIT_SPINNER and len(fields) >= 6:
        return OsuObject(OsuObjectKind.SPINNER, time_ms, float(fields[5]), PLAYFIELD_WIDTH / 2, hitsound)
    return None


def parse_slider(
    fields: list[str],
    head: Point,
    time_ms: float,
    hitsound: int,
    timing_points: list[TimingPoint],
    slider_multiplier: float,
) -> OsuObject:
    curve_type, *point_texts = fields[5].split("|")
    control_points = [head] + [parse_point(text) for text in point_texts if ":" in text]
    slides = max(1, int(fields[6]))
    length = float(fields[7])

    duration_ms = slider_duration_ms(time_ms, slides, length, timing_points, slider_multiplier)
    path = cut_to_length(curve_polyline(curve_type, control_points), length)
    return OsuObject(OsuObjectKind.SLIDER, time_ms, time_ms + duration_ms, head[0], hitsound, path, slides)


def parse_point(text: str) -> Point:
    x_text, y_text = text.split(":")[:2]
    return float(x_text), float(y_text)


def slider_duration_ms(time_ms: float, slides: int, length: float, timing_points: list[TimingPoint], slider_multiplier: float) -> float:
    beat_length_ms, slider_velocity = active_timing(time_ms, timing_points)
    pixels_per_beat = slider_multiplier * SLIDER_BASE_VELOCITY * slider_velocity
    return length / pixels_per_beat * beat_length_ms * slides


def active_timing(time_ms: float, timing_points: list[TimingPoint]) -> tuple[float, float]:
    """Beat length and slider velocity at `time_ms`; inherited points store velocity as -100 / multiplier."""
    uninherited_points = [point for point in timing_points if point.uninherited and point.beat_length > 0]
    beat_length_ms = 500.0
    slider_velocity = 1.0
    if uninherited_points:
        beat_length_ms = uninherited_points[0].beat_length

    for point in (point for point in timing_points if point.time_ms <= time_ms):
        if point.uninherited and point.beat_length > 0:
            beat_length_ms, slider_velocity = point.beat_length, 1.0
        elif not point.uninherited and point.beat_length < 0:
            slider_velocity = -100.0 / point.beat_length

    return beat_length_ms, slider_velocity


# ── Curves ───────────────────────────────────────────────────────────────────


def curve_polyline(curve_type: str, control_points: list[Point]) -> list[Point]:
    if len(control_points) < 2:
        return control_points
    if curve_type == "P" and len(control_points) == 3:
        return circular_arc(control_points)
    if curve_type == "B":
        return bezier_chain(control_points)
    return control_points


def bezier_chain(control_points: list[Point]) -> list[Point]:
    """osu! bezier sliders are several curves joined where a control point repeats."""
    polyline: list[Point] = []

    for segment in split_at_repeats(control_points):
        polyline += [bezier_point(segment, step / CURVE_SAMPLES_PER_SEGMENT) for step in range(CURVE_SAMPLES_PER_SEGMENT + 1)]

    return polyline


def split_at_repeats(control_points: list[Point]) -> list[list[Point]]:
    segments = [[control_points[0]]]

    for point in control_points[1:]:
        if point == segments[-1][-1]:
            segments.append([point])
            continue
        segments[-1].append(point)

    return [segment for segment in segments if len(segment) > 1]


def bezier_point(points: list[Point], t: float) -> Point:
    """de Casteljau's algorithm."""
    current = list(points)

    while len(current) > 1:
        current = [lerp_point(first, second, t) for first, second in zip(current, current[1:])]

    return current[0]


def circular_arc(control_points: list[Point]) -> list[Point]:
    """The arc through three points; collinear points are a straight line."""
    (ax, ay), (bx, by), (cx, cy) = control_points
    determinant = 2 * (ax * (by - cy) + bx * (cy - ay) + cx * (ay - by))
    if abs(determinant) < 1e-6:
        return control_points

    center = circumcenter(control_points, determinant)
    radius = math.dist(center, control_points[0])
    start_angle, end_angle = arc_angles(control_points, center, determinant)
    steps = CURVE_SAMPLES_PER_SEGMENT * 2
    angles = [start_angle + (end_angle - start_angle) * step / steps for step in range(steps + 1)]
    return [(center[0] + radius * math.cos(angle), center[1] + radius * math.sin(angle)) for angle in angles]


def circumcenter(points: list[Point], determinant: float) -> Point:
    (ax, ay), (bx, by), (cx, cy) = points
    a_square, b_square, c_square = ax * ax + ay * ay, bx * bx + by * by, cx * cx + cy * cy
    center_x = (a_square * (by - cy) + b_square * (cy - ay) + c_square * (ay - by)) / determinant
    center_y = (a_square * (cx - bx) + b_square * (ax - cx) + c_square * (bx - ax)) / determinant
    return center_x, center_y


def arc_angles(points: list[Point], center: Point, determinant: float) -> tuple[float, float]:
    """Start and end angle, unwrapped so the arc runs through the middle point."""
    start_angle = math.atan2(points[0][1] - center[1], points[0][0] - center[0])
    end_angle = math.atan2(points[2][1] - center[1], points[2][0] - center[0])

    if determinant > 0:
        while end_angle < start_angle:
            end_angle += 2 * math.pi
        return start_angle, end_angle

    while end_angle > start_angle:
        end_angle -= 2 * math.pi
    return start_angle, end_angle


# ── Polylines ────────────────────────────────────────────────────────────────


def lerp_point(first: Point, second: Point, t: float) -> Point:
    return first[0] + (second[0] - first[0]) * t, first[1] + (second[1] - first[1]) * t


def cut_to_length(polyline: list[Point], length: float) -> list[Point]:
    """The polyline cut, or its last segment extended, so it is exactly `length` long."""
    if len(polyline) < 2 or length <= 0:
        return polyline

    cut = [polyline[0]]
    travelled = 0.0
    for first, second in zip(polyline, polyline[1:]):
        segment_length = math.dist(first, second)
        if travelled + segment_length >= length:
            return cut + [lerp_point(first, second, (length - travelled) / max(segment_length, 1e-9))]
        travelled += segment_length
        cut.append(second)

    return cut[:-1] + [extend(cut[-2], cut[-1], length - travelled)]


def extend(first: Point, second: Point, extra: float) -> Point:
    segment_length = max(math.dist(first, second), 1e-9)
    return lerp_point(first, second, 1 + extra / segment_length)


def point_at_fraction(polyline: list[Point], fraction: float) -> Point:
    lengths = [math.dist(first, second) for first, second in zip(polyline, polyline[1:])]
    remaining = fraction * sum(lengths)

    for (first, second), segment_length in zip(zip(polyline, polyline[1:]), lengths):
        if remaining <= segment_length:
            return lerp_point(first, second, remaining / max(segment_length, 1e-9))
        remaining -= segment_length

    return polyline[-1]
