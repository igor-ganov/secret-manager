import { openRemoteVault } from '../../features/vault/client/open-remote-vault.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { hasDevice, loadDevice, saveDevice, savePendingDevice, unlockWith } from './console-device.ts';
import { makeDevice } from './make-device.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import { unlockWithPaper } from './unlock-with-paper.ts';

export const WRONG_PAPER = 'This recovery key does not open the vault. Check it against the paper.';

/* Connects a computer with the paper key when no connected device is left (V-2.4). */
export const recoverVault = async (context: VaultCommandContext): Promise<Outcome> => {
  const { transport, keychain, site, deviceLabel, print } = context;
  const remote = await transport.load();
  if (remote === undefined) {
    return failed('There is no vault.', EXIT.rejected);
  }
  const known = await loadDevice(keychain, site);
  if (known !== undefined && (await hasDevice(keychain, site)) && (await unlockWith(known, remote)) !== undefined) {
    return failed('This computer is connected already.', EXIT.rejected);
  }
  const vaultKey = await unlockWithPaper(context, remote);
  const { vaultId } = remote;
  const view = vaultKey === undefined ? undefined : await openRemoteVault(vaultKey, remote, vaultId, known?.vaultId === vaultId ? known.seen : 0);
  const mine = vaultKey === undefined || view?.kind !== 'ok' ? undefined : await makeDevice(vaultId, vaultKey, deviceLabel);
  if (view?.kind === 'rolled-back') {
    return failed('Refused: the server shows an older state than this computer has already seen.', EXIT.rejected);
  }
  if (view?.kind !== 'ok' || mine === undefined) {
    return failed(WRONG_PAPER, EXIT.auth);
  }
  const device = { ...mine.device, seen: view.manifest.revision };
  await savePendingDevice(keychain, site, device);
  if (!(await transport.addKey(mine.row))) {
    return failed('The server did not take the key of this computer. Try again.', EXIT.rejected);
  }
  await saveDevice(keychain, site, device);
  print('This computer can open the vault again.');
  return succeeded;
};
