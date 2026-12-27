import { fromBase64url } from '../../features/crypto/base64url.ts';
import type { RemoteVault } from '../../features/vault/client/vault-transport.ts';
import { unwrapVaultKey } from '../../features/vault/crypto/key-wrapping.ts';
import { parseRecoveryKey } from '../../features/vault/crypto/recovery-key.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

/* `undefined` for a mistyped key and for the key of another vault. */
export const unlockWithPaper = async (
  { askHidden }: Pick<VaultCommandContext, 'askHidden'>,
  { vaultId, keys }: Pick<RemoteVault, 'vaultId' | 'keys'>,
): Promise<CryptoKey | undefined> => {
  const secret = parseRecoveryKey((await askHidden('Recovery key from the paper: ')) ?? '');
  const copy = keys.find(({ kind }) => kind === 'recovery');
  return secret === undefined || copy === undefined
    ? undefined
    : unwrapVaultKey({ kind: 'recovery', vaultId, secret }, fromBase64url(copy.wrapped));
};
