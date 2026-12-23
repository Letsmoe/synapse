export const FRAMES_PER_IMAGE = 4000;

// One hue from the panel's dark to a light blue, quiet to loud.
const QUIET_COLOR = [18, 21, 27];
const MIDDLE_COLOR = [28, 92, 171];
const LOUD_COLOR = [205, 226, 251];
const MIDDLE_LEVEL = 140;

/** The spectrogram as images of FRAMES_PER_IMAGE frames each: browsers limit how wide one may be. */
export async function spectrogramImages(levels: Uint8Array, bandCount: number): Promise<ImageBitmap[]> {
  const bytesPerImage = FRAMES_PER_IMAGE * bandCount;
  const images: Promise<ImageBitmap>[] = [];

  for (let start = 0; start < levels.length; start += bytesPerImage) {
    images.push(createImageBitmap(spectrogramPixels(levels.subarray(start, start + bytesPerImage), bandCount)));
  }

  return Promise.all(images);
}

function spectrogramPixels(levels: Uint8Array, bandCount: number): ImageData {
  const colors = levelColors();
  const frameCount = levels.length / bandCount;
  const image = new ImageData(frameCount, bandCount);
  const pixels = new Uint32Array(image.data.buffer);

  levels.forEach((level, index) => {
    const frame = Math.floor(index / bandCount);
    const row = bandCount - 1 - (index % bandCount);
    pixels[row * frameCount + frame] = colors[level];
  });

  return image;
}

function levelColors(): Uint32Array {
  return Uint32Array.from({ length: 256 }, (_, level) => {
    const [red, green, blue] = levelColor(level);
    return (255 << 24) | (blue << 16) | (green << 8) | red;
  });
}

function levelColor(level: number): number[] {
  if (level < MIDDLE_LEVEL) {
    return blend(QUIET_COLOR, MIDDLE_COLOR, level / MIDDLE_LEVEL);
  }
  return blend(MIDDLE_COLOR, LOUD_COLOR, (level - MIDDLE_LEVEL) / (255 - MIDDLE_LEVEL));
}

function blend(from: number[], to: number[], share: number): number[] {
  return from.map((channel, index) => Math.round(channel + (to[index] - channel) * share));
}
