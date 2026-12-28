import { createFileLock } from './create-file-lock.ts';
import { KeychainError, type Keychain } from './keychain.ts';

const SERVICE = 'secret-vault';
/* The Secret Service of Linux answers slowly after a start of the computer, and
   not at all while it waits for somebody to type the keyring's password. */
const PATIENCE_MS = 2 * 60 * 1000;

/* The store's own messages are not passed on: they may name what was asked for. */
export const withPatience = async <T>(work: Promise<T>, patienceMs = PATIENCE_MS): Promise<T> => {
  const late = Promise.withResolvers<never>();
  const timer = setTimeout(() => late.reject(new KeychainError('silent')), patienceMs);
  try {
    return await Promise.race([work, late.promise]);
  } catch (error) {
    throw error instanceof KeychainError ? error : new KeychainError('failed');
  } finally {
    clearTimeout(timer);
  }
};

export const createSystemKeychain = (lockPath: string): Keychain => ({
  get: async (name) => (await withPatience(Bun.secrets.get({ service: SERVICE, name }))) ?? undefined,
  set: (name, value) => withPatience(Bun.secrets.set({ service: SERVICE, name, value })),
  remove: async (name) => {
    await withPatience(Bun.secrets.delete({ service: SERVICE, name }));
  },
  exclusive: createFileLock(lockPath),
});
