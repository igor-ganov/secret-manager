import { createFileLock } from './create-file-lock.ts';
import type { Keychain } from './keychain.ts';

const SERVICE = 'secret-vault';

export const createSystemKeychain = (lockPath: string): Keychain => ({
  get: async (name) => (await Bun.secrets.get({ service: SERVICE, name })) ?? undefined,
  set: (name, value) => Bun.secrets.set({ service: SERVICE, name, value }),
  remove: async (name) => {
    await Bun.secrets.delete({ service: SERVICE, name });
  },
  exclusive: createFileLock(lockPath),
});
