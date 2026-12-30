import { bindContext } from './bind-context.ts';
import { exportLinkKey, importLinkKey } from './link-key.ts';

/* The key for requests of the kind `terminal` alone. The phone keeps it apart
   and may use it while the vault is locked, so it opens nothing else (AP-9.2). */
export const deriveTerminalKey = async (linkKey: CryptoKey): Promise<CryptoKey> => {
  const source = await crypto.subtle.importKey('raw', await exportLinkKey(linkKey), 'HKDF', false, ['deriveBits']);
  const how = { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: bindContext('vault/terminal/v1') };
  return importLinkKey(new Uint8Array(await crypto.subtle.deriveBits(how, source, 256)));
};
