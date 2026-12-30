import type { Ask } from '../../features/vault/approval/approval-messages.ts';
import { deriveTerminalKey } from '../../features/vault/crypto/terminal-key.ts';

/* The key an ask and its answer are sealed with (AP-9.2). */
export const askKeyOf = async (linkKey: CryptoKey, action: Ask['action']): Promise<CryptoKey> =>
  action === 'terminal' ? deriveTerminalKey(linkKey) : linkKey;
