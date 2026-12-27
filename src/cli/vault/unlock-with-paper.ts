import { fromBase64url } from '../../features/crypto/base64url.ts';
import type { RemoteVault } from '../../features/vault/client/vault-transport.ts';
import { unwrapVaultKey } from '../../features/vault/crypto/key-wrapping.ts';
import { parseRecoveryKey } from '../../features/vault/crypto/recovery-key.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

const openCopy = async (vaultId: string, secret: Uint8Array<ArrayBuffer>, wrapped: string): Promise<CryptoKey | undefined> => {
  try {
    return await unwrapVaultKey({ kind: 'recovery', vaultId, secret }, fromBase64url(wrapped));
  } catch {
    return undefined;
  }
};

/* Every copy is tried: a false one from the server must not hide the real one.
   `undefined` for a mistyped key and for the key of another vault. */
export const unlockWithPaper = async (
  { askHidden }: Pick<VaultCommandContext, 'askHidden'>,
  { vaultId, keys }: Pick<RemoteVault, 'vaultId' | 'keys'>,
): Promise<CryptoKey | undefined> => {
  const secret = parseRecoveryKey((await askHidden('Recovery key from the paper: ')) ?? '');
  if (secret === undefined) {
    return undefined;
  }
  const copies = keys.filter(({ kind }) => kind === 'recovery');
  return (await Promise.all(copies.map(({ wrapped }) => openCopy(vaultId, secret, wrapped)))).find((key) => key !== undefined);
};
