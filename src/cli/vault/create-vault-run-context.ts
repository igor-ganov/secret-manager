import { hostname } from 'node:os';
import { dirname, join } from 'node:path';
import type { ConsoleIo } from '../io/console-io.ts';
import { computerNameOf } from './computer-name.ts';
import { createSystemKeychain } from './create-system-keychain.ts';
import { localFileAccess } from './local-file-access.ts';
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

export const createVaultRunContext = ({ io, configPath, deviceLabel, env, openBrowser }: Options): VaultRunContext => ({
  site: env['SECRET_VAULT_SITE'] ?? DEFAULT_SITE,
  issuer: env['SECRET_VAULT_ISSUER'] ?? DEFAULT_ISSUER,
  keychain: createSystemKeychain(join(dirname(configPath), 'vault.lock')),
  deviceLabel,
  computerName: () => computerNameOf({ read: (path) => Bun.file(path).text(), hostname: hostname() }),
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
  now: Date.now,
  ask: (prompt) => io.ask(prompt),
  askHidden: io.askHidden,
  readStdin: () => Bun.stdin.bytes(),
  ...localFileAccess,
});
