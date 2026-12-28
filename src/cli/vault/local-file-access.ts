import { mkdir, stat, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import type { VaultCommandContext } from './run-vault-command.ts';

const isExisting = (error: unknown): boolean => error instanceof Error && 'code' in error && error.code === 'EEXIST';

/* What is written here may be a password: for the owner of the files only. */
export const localFileAccess: Pick<VaultCommandContext, 'readFile' | 'writeNewFile' | 'makeFolder' | 'resolvePath'> = {
  readFile: async (path) => {
    const file = Bun.file(path);
    return (await file.exists()) ? file.bytes() : undefined;
  },
  writeNewFile: async (path, value) => {
    try {
      await writeFile(path, value, { flag: 'wx', mode: 0o600 });
      return true;
    } catch (error) {
      if (isExisting(error)) {
        return false;
      }
      throw error;
    }
  },
  makeFolder: async (path) => {
    await mkdir(path, { recursive: true, mode: 0o700 }).catch(() => undefined);
    return (await stat(path).catch(() => undefined))?.isDirectory() === true;
  },
  resolvePath: (path) => resolve(path),
};
