import { remoteVault } from '../../features/vault/client/create-http-transport.ts';
import { openRemoteVault, type OpenedEntry } from '../../features/vault/client/open-remote-vault.ts';
import type { RemoteVault } from '../../features/vault/client/vault-transport.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { unlockWithPaper } from './unlock-with-paper.ts';

type Bytes = Uint8Array<ArrayBuffer>;

/* The rows as the server keeps them, sealed, with the paper key's copy only:
   the file opens with the paper and without the server or the SSO (design §6). */
export const encodeExport = (remote: RemoteVault): Bytes =>
  new TextEncoder().encode(JSON.stringify({ ...remote, keys: remote.keys.filter(({ kind }) => kind === 'recovery') }));

const decodeExport = (content: Bytes): RemoteVault | undefined => {
  try {
    return remoteVault.safeParse(JSON.parse(new TextDecoder().decode(content))).data;
  } catch {
    return undefined;
  }
};

export const openExport = async (
  context: Pick<VaultCommandContext, 'askHidden'>,
  content: Bytes,
): Promise<readonly OpenedEntry[] | undefined> => {
  const remote = decodeExport(content);
  const vaultKey = remote === undefined ? undefined : await unlockWithPaper(context, remote);
  const view = remote === undefined || vaultKey === undefined ? undefined : await openRemoteVault(vaultKey, remote, remote.vaultId, 0);
  return view?.kind === 'ok' ? view.entries : undefined;
};
