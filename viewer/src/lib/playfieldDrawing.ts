import { COLORS } from "./canvas";
import { type Chart, type Note, type NotePoint, type Page, pageIndexAt, scanLineY } from "./chart";

const PLAYFIELD_PADDING = 0.07;
const FLASH_SECONDS = 0.15;
const HIT_FADE_SECONDS = 0.25;
const NEXT_PAGE_ALPHA = 0.3;
const HOLD_TAIL_ALPHA = 0.45;
const NOTE_RADIUS_SHARE = 0.035;
const MIN_NOTE_RADIUS = 7;

interface View {
  context: CanvasRenderingContext2D;
  width: number;
  height: number;
  radius: number;
  seconds: number;
  pages: Page[];
}

interface ScreenPoint {
  left: number;
  top: number;
}

/** The game's screen at one moment: this page's notes, the next page's faintly, hit ones fading out. */
export function drawPlayfield(context: CanvasRenderingContext2D, width: number, height: number, chart: Chart, seconds: number): void {
  const radius = Math.max(MIN_NOTE_RADIUS, Math.min(width, height) * NOTE_RADIUS_SHARE);
  const view = { context, width, height, radius, seconds, pages: chart.pages };
  const pageIndex = pageIndexAt(seconds, chart.pages);

  for (const note of chart.notes) {
    if (isVisible(note, pageIndex, seconds)) drawNote(view, note, pageIndex);
  }
  context.globalAlpha = 1;
  drawScanLine(view, scanLineY(seconds, chart.pages[pageIndex]), chart.pages[pageIndex].direction);
}

function isVisible(note: Note, pageIndex: number, seconds: number): boolean {
  if (note.endSeconds < seconds - HIT_FADE_SECONDS) {
    return false;
  }
  return note.points[0].pageIndex <= pageIndex + 1;
}

function noteAlpha(note: Note, pageIndex: number, seconds: number): number {
  if (note.points[0].pageIndex > pageIndex) {
    return NEXT_PAGE_ALPHA;
  }
  if (note.endSeconds < seconds) {
    return Math.max(0, 1 - (seconds - note.endSeconds) / HIT_FADE_SECONDS);
  }
  return 1;
}

function toScreen(view: View, point: { x: number; y: number }): ScreenPoint {
  const usableHeight = view.height * (1 - 2 * PLAYFIELD_PADDING);
  return { left: point.x * view.width, top: view.height * PLAYFIELD_PADDING + point.y * usableHeight };
}

function headColor(view: View, point: NotePoint, color: string): string {
  const sinceHit = view.seconds - point.seconds;
  if (sinceHit >= 0 && sinceHit < FLASH_SECONDS) {
    return "#ffffff";
  }
  return color;
}

function drawNote(view: View, note: Note, pageIndex: number): void {
  const alpha = noteAlpha(note, pageIndex, view.seconds);
  view.context.globalAlpha = alpha;

  if (note.kind === "chain") {
    drawChain(view, note);
    return;
  }
  if (note.kind === "flick") {
    drawFlick(view, note.points[0]);
    return;
  }
  if (note.kind === "hold") {
    drawHoldTail(view, note, alpha);
  }
  drawCircle(view, note.points[0], view.radius, COLORS[note.kind]);
}

function drawCircle(view: View, point: NotePoint, radius: number, color: string): void {
  const { left, top } = toScreen(view, point);
  view.context.fillStyle = headColor(view, point, color);
  view.context.beginPath();
  view.context.arc(left, top, radius, 0, Math.PI * 2);
  view.context.fill();
}

function drawFlick(view: View, point: NotePoint): void {
  const { context, radius } = view;
  const { left, top } = toScreen(view, point);
  context.fillStyle = headColor(view, point, COLORS.flick);
  context.beginPath();
  context.moveTo(left, top - radius);
  context.lineTo(left + radius, top);
  context.lineTo(left, top + radius);
  context.lineTo(left - radius, top);
  context.fill();
  context.font = `${radius * 1.3}px system-ui`;
  context.textAlign = "center";
  context.textBaseline = "middle";
  context.fillText("‹", left - radius * 1.8, top);
  context.fillText("›", left + radius * 1.8, top);
}

/** The tail follows the scan line from the head to the release, up to the page's edge. */
function drawHoldTail(view: View, note: Note, alpha: number): void {
  const [head, release] = note.points;
  const headScreen = toScreen(view, head);
  const releaseScreen = toScreen(view, { x: head.x, y: tailEndY(view, head, release) });
  view.context.globalAlpha = alpha * HOLD_TAIL_ALPHA;
  view.context.fillStyle = COLORS.hold;
  view.context.fillRect(
    headScreen.left - view.radius * 0.45,
    Math.min(headScreen.top, releaseScreen.top),
    view.radius * 0.9,
    Math.abs(releaseScreen.top - headScreen.top),
  );
  view.context.globalAlpha = alpha;
}

function tailEndY(view: View, head: NotePoint, release: NotePoint): number {
  if (release.pageIndex === head.pageIndex) {
    return release.y;
  }
  const page = view.pages[head.pageIndex];
  return scanLineY(page.endSeconds, page);
}

function drawChain(view: View, note: Note): void {
  const { context, radius } = view;
  context.strokeStyle = COLORS.chain;
  context.lineWidth = radius * 0.35;
  context.beginPath();
  note.points.forEach((point, index) => connectChainPoint(view, point, note.points[index - 1]));
  context.stroke();
  note.points.forEach((point, index) => drawCircle(view, point, chainNodeRadius(radius, index), COLORS.chain));
}

/** Nodes on different pages are not joined: the scan line folds back between them. */
function connectChainPoint(view: View, point: NotePoint, previous: NotePoint | undefined): void {
  const { left, top } = toScreen(view, point);
  if (!previous || previous.pageIndex !== point.pageIndex) {
    view.context.moveTo(left, top);
    return;
  }
  view.context.lineTo(left, top);
}

function chainNodeRadius(radius: number, index: number): number {
  if (index === 0) {
    return radius;
  }
  return radius * 0.55;
}

function drawScanLine(view: View, y: number, direction: number): void {
  const { top } = toScreen(view, { x: 0, y });
  view.context.fillStyle = COLORS.ink;
  view.context.fillRect(0, top - 1, view.width, 2);
  view.context.font = `${view.radius}px system-ui`;
  view.context.textAlign = "right";
  view.context.textBaseline = "middle";
  view.context.fillText(directionArrow(direction), view.width - 6, top - view.radius);
}

function directionArrow(direction: number): string {
  if (direction === -1) {
    return "▼";
  }
  return "▲";
}
