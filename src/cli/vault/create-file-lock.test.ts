import { afterEach, describe, expect, test } from 'bun:test';
import { mkdtemp, rm, utimes, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createFileLock } from './create-file-lock.ts';

const folders: string[] = [];
const lockPath = async () => {
  const folder = await mkdtemp(join(tmpdir(), 'vault-lock-'));
  folders.push(folder);
  return join(folder, 'deep', 'vault.lock');
};
afterEach(async () => {
  await Promise.all(folders.splice(0).map((folder) => rm(folder, { recursive: true, force: true })));
});

describe('lock between programs', () => {
  test('one at a time, and released after a failure', async () => {
    const path = await lockPath();
    const inside = { now: 0, most: 0 };
    const work = async (fails: boolean) => {
      inside.now += 1;
      inside.most = Math.max(inside.most, inside.now);
      await Bun.sleep(5);
      inside.now -= 1;
      if (fails) {
        throw new Error('failed inside');
      }
    };
    /* A lock per call, as separate programs have. */
    const results = await Promise.allSettled([false, true, false, true, false].map((fails) => createFileLock(path)(() => work(fails))));
    expect(results.map(({ status }) => status)).toEqual(['fulfilled', 'rejected', 'fulfilled', 'rejected', 'fulfilled']);
    expect(inside.most).toBe(1);
  });

  test('a lock left by a program that died is taken over, a fresh one is not', async () => {
    const path = await lockPath();
    await createFileLock(path)(async () => undefined);
    await writeFile(path, '');
    await expect(createFileLock(path, { waitMs: 60 })(async () => 'in')).rejects.toThrow('Another');
    const longAgo = new Date(Date.now() - 60 * 60 * 1000);
    await utimes(path, longAgo, longAgo);
    expect(await createFileLock(path, { waitMs: 60 })(async () => 'in')).toBe('in');
  });
});
