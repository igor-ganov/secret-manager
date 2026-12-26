import { randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { createVaultClient } from '../../features/vault/client/create-vault-client.ts';
import { createSeenRevision } from '../../features/vault/client/seen-revision.ts';
import { createVaultKey } from '../../features/vault/crypto/create-vault-key.ts';
import { createPortableKeyPair, exportDevicePublicKey, wrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import { wrapVaultKey } from '../../features/vault/crypto/key-wrapping.ts';
import { createRecoveryKey, formatRecoveryKey, parseRecoveryKey } from '../../features/vault/crypto/recovery-key.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { newKeyId, saveDevice } from './console-device.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

const NOT_A_TERMINAL = 'Run this yourself in a terminal window: it shows the recovery key, which no program may record.';
const WRITE_DOWN = 'Recovery key. Write it on paper now; it is shown only once and opens everything:';
const DIFFERENT = 'That is not the key shown above. No vault was made; run the command again.';

/* The vault is made only after the paper copy has proved right (V-2.4). */
export const createVault = async (context: VaultCommandContext): Promise<Outcome> => {
  const { transport, keychain, site, deviceLabel, stdoutIsTerminal, print, ask } = context;
  if (!stdoutIsTerminal) {
    return failed(NOT_A_TERMINAL, EXIT.usage);
  }
  if ((await transport.load()) !== undefined) {
    return failed('There is a vault already.', EXIT.rejected);
  }
  const recovery = createRecoveryKey();
  print(WRITE_DOWN);
  print(formatRecoveryKey(recovery));
  const typed = parseRecoveryKey((await ask('Type it back from the paper: ')) ?? '');
  if (typed === undefined || toBase64url(typed) !== toBase64url(recovery)) {
    return failed(DIFFERENT, EXIT.rejected);
  }
  const vaultId = randomBase64url(18);
  const vaultKey = await createVaultKey();
  const pair = await createPortableKeyPair();
  const keyId = newKeyId();
  const forDevice = await wrapForDevice(vaultId, await exportDevicePublicKey(pair), vaultKey);
  if (forDevice === undefined) {
    return failed('This computer could not make its key.', EXIT.rejected);
  }
  const forPaper = await wrapVaultKey({ kind: 'recovery', vaultId, secret: recovery }, vaultKey);
  /* This computer's key first: a vault nobody can open would be worse. */
  await saveDevice(keychain, site, { vaultId, keyId, pair, seen: 0 });
  const made = await createVaultClient({ transport, vaultKey, vaultId, seen: createSeenRevision() }).create([
    { keyId: newKeyId(), kind: 'recovery', label: 'paper', wrapped: toBase64url(forPaper) },
    { keyId, kind: 'device', label: deviceLabel, wrapped: toBase64url(forDevice) },
  ]);
  if (!made) {
    return failed('There is a vault already.', EXIT.rejected);
  }
  print('The vault is ready, and this computer can open it.');
  return succeeded;
};
