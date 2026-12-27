import { mkdir, open, rm, stat } from 'node:fs/promises';
import { dirname } from 'node:path';
import { randomBase64url } from '../../features/crypto/base64url.ts';

type LockOptions = { readonly waitMs?: number; readonly staleMs?: number };

const RETRY_MS = 25;
const codeOf = (error: unknown): unknown => (error instanceof Error && 'code' in error ? error.code : undefined);
/* Windows answers EPERM or EBUSY while the file is being deleted. */
const TAKEN = new Set<unknown>(['EEXIST', 'EPERM', 'EBUSY', 'EACCES']);

const isStale = async (path: string, staleMs: number): Promise<boolean> => {
  try {
    return Date.now() - (await stat(path)).mtimeMs > staleMs;
  } catch {
    return false;
  }
};

const tryTake = async (path: string, owner: string): Promise<boolean> => {
  try {
    const file = await open(path, 'wx', 0o600);
    await file.writeFile(owner);
    await file.close();
    return true;
  } catch (error) {
    if (TAKEN.has(codeOf(error))) {
      return false;
    }
    throw error;
  }
};

/* `staleMs` is longer than the longest sign-in, so only a dead program's lock
   is taken over. */
export const createFileLock =
  (path: string, { waitMs = 6 * 60 * 1000, staleMs = 10 * 60 * 1000 }: LockOptions = {}) =>
  async <T>(work: () => Promise<T>): Promise<T> => {
    await mkdir(dirname(path), { recursive: true });
    const owner = randomBase64url(12);
    const until = Date.now() + waitMs;
    while (!(await tryTake(path, owner))) {
      if (await isStale(path, staleMs)) {
        await rm(path, { force: true });
      } else if (Date.now() > until) {
        throw new Error('Another run of this program is still signing in to the vault.');
      } else {
        await Bun.sleep(RETRY_MS);
      }
    }
    try {
      return await work();
    } finally {
      if ((await Bun.file(path).text().catch(() => '')) === owner) {
        await rm(path, { force: true });
      }
    }
  };
