/* The operating system's password store: Credential Manager on Windows,
   Secret Service on Linux, Keychain on macOS. */
export type Keychain = {
  readonly get: (name: string) => Promise<string | undefined>;
  readonly set: (name: string, value: string) => Promise<void>;
  readonly remove: (name: string) => Promise<void>;
  /* One program at a time: a refresh token may be presented only once. */
  readonly exclusive: <T>(work: () => Promise<T>) => Promise<T>;
};

const REASONS = {
  silent: "The system's password store does not answer. Is the keyring unlocked?",
  failed: "The system's password store cannot be used now. Is a keyring running and unlocked?",
} as const;

export class KeychainError extends Error {
  constructor(reason: keyof typeof REASONS) {
    super(REASONS[reason]);
    this.name = 'KeychainError';
  }
}

export const createMemoryKeychain = (): Keychain => {
  const values = new Map<string, string>();
  let last: Promise<unknown> = Promise.resolve();
  return {
    get: async (name) => values.get(name),
    set: async (name, value) => {
      values.set(name, value);
    },
    remove: async (name) => {
      values.delete(name);
    },
    exclusive: (work) => {
      const mine = last.then(work, work);
      last = mine.catch(() => undefined);
      return mine;
    },
  };
};
