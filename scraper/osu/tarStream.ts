// Streaming reader for uncompressed tar archives, so a multi-gigabyte dump is never
// unpacked to disk or held in memory. Only regular files are yielded.

const BLOCK_SIZE = 512;
const NAME_OFFSET = 0;
const NAME_LENGTH = 100;
const SIZE_OFFSET = 124;
const SIZE_LENGTH = 12;
const TYPE_OFFSET = 156;
const PREFIX_OFFSET = 345;
const PREFIX_LENGTH = 155;
const TYPE_REGULAR_FILE = "0".charCodeAt(0);
const TYPE_REGULAR_FILE_LEGACY = 0;

export interface TarEntry {
  name: string;
  content: Uint8Array;
}

export async function* readTarEntries(stream: ReadableStream<Uint8Array>): AsyncGenerator<TarEntry> {
  const reader = new ChunkReader(stream);

  while (true) {
    const header = await reader.take(BLOCK_SIZE);
    if (header === null || isEndOfArchive(header)) {
      await reader.drain();
      return;
    }

    const size = readOctal(header, SIZE_OFFSET, SIZE_LENGTH);
    const paddedSize = Math.ceil(size / BLOCK_SIZE) * BLOCK_SIZE;
    const body = await reader.take(paddedSize);
    if (body === null) throw new Error("tar archive ends in the middle of an entry");

    if (isRegularFile(header)) yield { name: entryName(header), content: body.subarray(0, size) };
  }
}

class ChunkReader {
  private readonly reader: ReadableStreamDefaultReader<Uint8Array>;
  private chunks: Uint8Array[] = [];
  private bufferedBytes = 0;

  constructor(stream: ReadableStream<Uint8Array>) {
    this.reader = stream.getReader();
  }

  // Returns null when the stream ended cleanly before any requested byte.
  async take(byteCount: number): Promise<Uint8Array | null> {
    while (this.bufferedBytes < byteCount) {
      const next = await this.reader.read();
      if (next.done) return this.endOfStream(byteCount);

      this.chunks.push(next.value);
      this.bufferedBytes += next.value.length;
    }

    return this.removeBytes(byteCount);
  }

  // Lets the producer finish writing the archive's trailing padding.
  async drain(): Promise<void> {
    let next = await this.reader.read();
    while (!next.done) next = await this.reader.read();
  }

  private endOfStream(byteCount: number): null {
    if (this.bufferedBytes === 0) return null;

    throw new Error("tar archive is truncated");
  }

  private removeBytes(byteCount: number): Uint8Array {
    const firstChunk = this.chunks[0];
    if (firstChunk !== undefined && firstChunk.length >= byteCount) return this.removeFromFirstChunk(firstChunk, byteCount);

    const joined = new Uint8Array(this.bufferedBytes);
    let offset = 0;
    for (const chunk of this.chunks) {
      joined.set(chunk, offset);
      offset += chunk.length;
    }

    this.chunks = [joined.subarray(byteCount)];
    this.bufferedBytes -= byteCount;
    return joined.subarray(0, byteCount);
  }

  private removeFromFirstChunk(firstChunk: Uint8Array, byteCount: number): Uint8Array {
    this.chunks[0] = firstChunk.subarray(byteCount);
    this.bufferedBytes -= byteCount;
    return firstChunk.subarray(0, byteCount);
  }
}

function isEndOfArchive(header: Uint8Array): boolean {
  return header.every((byte) => byte === 0);
}

function isRegularFile(header: Uint8Array): boolean {
  const type = header[TYPE_OFFSET];

  return type === TYPE_REGULAR_FILE || type === TYPE_REGULAR_FILE_LEGACY;
}

function entryName(header: Uint8Array): string {
  const name = readText(header, NAME_OFFSET, NAME_LENGTH);
  const prefix = readText(header, PREFIX_OFFSET, PREFIX_LENGTH);
  if (prefix === "") return name;

  return `${prefix}/${name}`;
}

function readText(header: Uint8Array, offset: number, length: number): string {
  const field = header.subarray(offset, offset + length);
  const terminator = field.indexOf(0);
  if (terminator < 0) return new TextDecoder().decode(field);

  return new TextDecoder().decode(field.subarray(0, terminator));
}

function readOctal(header: Uint8Array, offset: number, length: number): number {
  return parseInt(readText(header, offset, length).trim(), 8);
}
