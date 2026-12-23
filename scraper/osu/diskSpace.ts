import { statfs } from "node:fs/promises";
import { dirname } from "node:path";

export const BYTES_PER_GIGABYTE = 1024 ** 3;

// Free space of the filesystem that holds `path`, or would hold it if it does not exist yet.
export async function freeBytesAt(path: string): Promise<number> {
  const stats = await statfs(path).catch(() => undefined);
  if (stats !== undefined) return stats.bavail * stats.bsize;

  const parent = dirname(path);
  if (parent === path) throw new Error(`cannot read the free space for ${path}`);

  return freeBytesAt(parent);
}
