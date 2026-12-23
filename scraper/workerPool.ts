// Processes items from one shared async iterator with a fixed number of workers until
// `target` items succeeded or the iterator runs out. A worker reserves its slot before
// it waits for the next item, so fast items cannot push the pool past the target.

export interface WorkerPoolOptions<Item> {
  items: AsyncIterator<Item>;
  concurrency: number;
  target: number;
  process: (item: Item) => Promise<boolean>;
}

interface PoolState {
  succeeded: number;
  reserved: number;
}

export async function runWorkerPool<Item>(options: WorkerPoolOptions<Item>): Promise<void> {
  const state: PoolState = { succeeded: 0, reserved: 0 };
  const workers = Array.from({ length: options.concurrency }, () => runWorker(options, state));

  await Promise.all(workers);
}

// Async generators queue concurrent next() calls, so each item goes to exactly one worker.
async function runWorker<Item>(options: WorkerPoolOptions<Item>, state: PoolState): Promise<void> {
  while (state.succeeded + state.reserved < options.target) {
    state.reserved += 1;
    const next = await options.items.next();
    const succeeded = !next.done && (await options.process(next.value));
    state.reserved -= 1;

    if (next.done) return;
    if (succeeded) state.succeeded += 1;
  }
}
