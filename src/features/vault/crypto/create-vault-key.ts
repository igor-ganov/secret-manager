export const VAULT_KEY_ALGORITHM = { name: 'AES-GCM', length: 256 } as const;

/* Extractable, because every new device gets its own wrapped copy; the raw
   bytes never leave the client (V-2.5). */
export const createVaultKey = (): Promise<CryptoKey> =>
  crypto.subtle.generateKey(VAULT_KEY_ALGORITHM, true, ['encrypt', 'decrypt']);
