import { createVaultRunContext } from '../vault/create-vault-run-context.ts';
import { createIo } from './create-io.ts';

/* A program of its own: only a real process has the real standard input. */
const { readStdin } = createVaultRunContext({ io: createIo(), configPath: 'unused/config', deviceLabel: 'test', env: {}, openBrowser: async () => false });
await Bun.sleep(100);
await Bun.write(Bun.stdout, String((await readStdin()).byteLength));
