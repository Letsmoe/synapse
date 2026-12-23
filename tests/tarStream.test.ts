import { describe, expect, test } from "bun:test";
import { readTarEntries } from "../scraper/osu/tarStream";

const BLOCK_SIZE = 512;

function tarHeader(name: string, size: number, typeflag: string): Uint8Array {
  const header = new Uint8Array(BLOCK_SIZE);
  header.set(new TextEncoder().encode(name));
  header.set(new TextEncoder().encode(`${size.toString(8).padStart(11, "0")}\0`), 124);
  header[156] = typeflag.charCodeAt(0);
  return header;
}

function tarFile(name: string, content: string): Uint8Array {
  const bytes = new TextEncoder().encode(content);
  const body = new Uint8Array(Math.ceil(bytes.length / BLOCK_SIZE) * BLOCK_SIZE);
  body.set(bytes);
  return Uint8Array.from([...tarHeader(name, bytes.length, "0"), ...body]);
}

function tarArchive(parts: Uint8Array[]): Uint8Array {
  const endMarker = new Uint8Array(BLOCK_SIZE * 2);
  return Uint8Array.from([...parts.flatMap((part) => [...part]), ...endMarker]);
}

function streamInChunks(bytes: Uint8Array, chunkSize: number): ReadableStream<Uint8Array> {
  let offset = 0;
  return new ReadableStream({
    pull(controller) {
      if (offset >= bytes.length) {
        controller.close();
        return;
      }
      controller.enqueue(bytes.slice(offset, offset + chunkSize));
      offset += chunkSize;
    },
  });
}

async function collect(stream: ReadableStream<Uint8Array>): Promise<Array<[string, string]>> {
  const entries: Array<[string, string]> = [];
  for await (const entry of readTarEntries(stream)) entries.push([entry.name, new TextDecoder().decode(entry.content)]);
  return entries;
}

describe("readTarEntries", () => {
  const archive = tarArchive([
    tarHeader("dump/", 0, "5"),
    tarFile("dump/1.osu", "first"),
    tarFile("dump/2.osu", "x".repeat(1300)),
    tarFile("dump/3.osu", ""),
  ]);

  test("yields regular files only, whatever the chunk size", async () => {
    for (const chunkSize of [7, 512, 1000, archive.length]) {
      const entries = await collect(streamInChunks(archive, chunkSize));

      expect(entries.map(([name]) => name)).toEqual(["dump/1.osu", "dump/2.osu", "dump/3.osu"]);
      expect(entries[0][1]).toBe("first");
      expect(entries[1][1]).toBe("x".repeat(1300));
      expect(entries[2][1]).toBe("");
    }
  });

  test("reports a truncated archive instead of returning partial entries silently", async () => {
    const truncated = archive.slice(0, BLOCK_SIZE * 2 + 100);

    await expect(collect(streamInChunks(truncated, 300))).rejects.toThrow();
  });
});
