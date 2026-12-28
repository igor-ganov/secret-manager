import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { connectComputer } from './connect-computer.ts';
import { loadDevices, removeDevice } from './console-device.ts';
import { hasWaitingRecovery } from './create-vault.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

const RECOVERY_WAITS = 'The recovery key of a vault waits on this computer. Finish first: secret vault create --recovery-on-phone --holds-vault-key';
const ALONE = 'No other device can open the vault, so this key has to stay. Connect the phone first.';
const KEPT = 'The server did not remove the key of this computer. Nothing was changed here; try again.';

/* The new way first, and only when it works, the old key (AP-5.2). Can be
   repeated from any point. */
export const giveUpKey = async (context: VaultCommandContext, options: { readonly noWait: boolean }): Promise<Outcome> => {
  const { transport, keychain, site, print } = context;
  const mine = new Set((await loadDevices(keychain, site)).map(({ keyId }) => keyId));
  if (mine.size === 0) {
    print('This computer holds no vault key.');
    return succeeded;
  }
  if (await hasWaitingRecovery(keychain, site)) {
    return failed(RECOVERY_WAITS, EXIT.rejected);
  }
  const keys = (await transport.load())?.keys ?? [];
  if (!keys.some(({ kind, keyId }) => (kind === 'device' || kind === 'passkey') && !mine.has(keyId))) {
    return failed(ALONE, EXIT.rejected);
  }
  const connected = await connectComputer(context, options);
  if (connected.kind !== 'ok') {
    return connected;
  }
  for (const { keyId } of keys.filter((key) => mine.has(key.keyId))) {
    if (!(await transport.removeKey(keyId))) {
      return failed(KEPT, EXIT.rejected);
    }
  }
  await removeDevice(keychain, site);
  print('This computer no longer holds the key of the vault. The key itself is the same as before: a copy that somebody took earlier still opens the vault.');
  return succeeded;
};
