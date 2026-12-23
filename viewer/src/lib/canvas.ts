/** Matches the canvas to its size on screen and clears it; drawing then uses CSS pixels. */
export function prepareCanvas(canvas: HTMLCanvasElement, width: number, height: number): CanvasRenderingContext2D {
  const scale = window.devicePixelRatio;
  canvas.width = Math.round(width * scale);
  canvas.height = Math.round(height * scale);
  const context = canvas.getContext("2d")!;
  context.scale(scale, scale);
  return context;
}

export const COLORS = {
  onBeat: "#3987e5",
  offBeat: "#e66767",
  ink: "#e6e8eb",
  quiet: "#98a0ae",
  line: "#262b36",
  panel: "#12151b",
  confidence: "#98a0ae",
  tap: "#66ccff",
  flick: "#ffcc66",
  hold: "#77ee99",
  chain: "#cc99ff",
};
