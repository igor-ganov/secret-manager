import { writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import type { ConsoleIo } from '../io/console-io.ts';
import { createSystemKeychain } from './create-system-keychain.ts';
import type { VaultRunContext } from './run-vault.ts';

const DEFAULT_SITE = 'https://secret.undeadliner.com';
const DEFAULT_ISSUER = 'https://auth.undeadliner.com';

type Options = {
  readonly io: ConsoleIo;
  readonly configPath: string;
  readonly deviceLabel: string;
  readonly env: Readonly<Record<string, string | undefined>>;
  readonly openBrowser: (url: string) => Promise<boolean>;
};

const isExisting = (error: unknown): boolean => error instanceof Error && 'code' in error && error.code === 'EEXIST';

export const createVaultRunContext = ({ io, configPath, deviceLabel, env, openBrowser }: Options): VaultRunContext => ({
  site: env['SECRET_VAULT_SITE'] ?? DEFAULT_SITE,
  issuer: env['SECRET_VAULT_ISSUER'] ?? DEFAULT_ISSUER,
  keychain: createSystemKeychain(join(dirname(configPath), 'vault.lock')),
  deviceLabel,
  stdoutIsTerminal: process.stdout.isTTY === true,
  openBrowser,
  print: io.print,
  printError: io.printError,
  writeOut: async (value) => {
    await Bun.write(Bun.stdout, value);
    if (process.stdout.isTTY) {
      io.print('');
    }
  },
  wait: Bun.sleep,
  ask: (prompt) => io.ask(prompt),
  askHidden: io.askHidden,
  readStdin: () => Bun.stdin.bytes(),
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
});
