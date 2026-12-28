import { randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { createVaultClient } from '../../features/vault/client/create-vault-client.ts';
import { createSeenRevision } from '../../features/vault/client/seen-revision.ts';
import { createVaultKey } from '../../features/vault/crypto/create-vault-key.ts';
import { wrapVaultKey } from '../../features/vault/crypto/key-wrapping.ts';
import { createRecoveryKey, formatRecoveryKey, parseRecoveryKey } from '../../features/vault/crypto/recovery-key.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { hasDevice, loadDevice, newKeyId, saveDevice, savePendingDevice, unlockWith } from './console-device.ts';
import { makeDevice } from './make-device.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

const NOT_A_TERMINAL = 'Run this yourself in a terminal window: it shows the recovery key, which no program may record.';
const WRITE_DOWN = 'Recovery key. Write it on paper now; it is shown only once and opens everything:';
const DIFFERENT = 'That is not the key shown above. No vault was made; run the command again.';

const HAS_KEY = 'This computer already holds the key of a vault, so no new one was made. If the server shows no vault, something is wrong with it or with the sign-in.';

type RecoveryKey = ReturnType<typeof createRecoveryKey>;

const refusalToCreate = async ({ transport, keychain, site }: VaultCommandContext): Promise<Outcome | undefined> => {
  if (await hasDevice(keychain, site)) {
    return failed(HAS_KEY, EXIT.rejected);
  }
  return (await transport.load()) === undefined ? undefined : failed('There is a vault already.', EXIT.rejected);
};

const makeVault = async ({ transport, keychain, site, deviceLabel }: VaultCommandContext, recovery: RecoveryKey): Promise<Outcome> => {
  const vaultId = randomBase64url(18);
  const vaultKey = await createVaultKey();
  const mine = await makeDevice(vaultId, vaultKey, deviceLabel);
  if (mine === undefined) {
    return failed('This computer could not make its key.', EXIT.rejected);
  }
  const forPaper = await wrapVaultKey({ kind: 'recovery', vaultId, secret: recovery }, vaultKey);
  /* This computer's key first: a vault nobody can open would be worse. */
  await savePendingDevice(keychain, site, mine.device);
  const made = await createVaultClient({ transport, vaultKey, vaultId, seen: createSeenRevision() }).create([
    { keyId: newKeyId(), kind: 'recovery', label: 'paper', wrapped: toBase64url(forPaper) },
    mine.row,
  ]);
  if (!made) {
    return failed('There is a vault already.', EXIT.rejected);
  }
  await saveDevice(keychain, site, mine.device);
  return succeeded;
};

/* The vault is made only after the paper copy has proved right (V-2.4). */
export const createVault = async (context: VaultCommandContext): Promise<Outcome> => {
  const { stdoutIsTerminal, print, ask } = context;
  if (!stdoutIsTerminal) {
    return failed(NOT_A_TERMINAL, EXIT.usage);
  }
  const refusal = await refusalToCreate(context);
  if (refusal !== undefined) {
    return refusal;
  }
  const recovery = createRecoveryKey();
  print(WRITE_DOWN);
  print(formatRecoveryKey(recovery));
  const typed = parseRecoveryKey((await ask('Type it back from the paper: ')) ?? '');
  if (typed === undefined || toBase64url(typed) !== toBase64url(recovery)) {
    return failed(DIFFERENT, EXIT.rejected);
  }
  const made = await makeVault(context, recovery);
  if (made.kind === 'ok') {
    print('The vault is ready, and this computer can open it.');
  }
  return made;
};

const waitingOf = (site: string): string => `recovery ${site}`;

export const hasWaitingRecovery = async (keychain: VaultCommandContext['keychain'], site: string): Promise<boolean> =>
  (await keychain.get(waitingOf(site))) !== undefined;

/* Also when the server made the vault and only its answer got lost. */
const holdsThisVault = async ({ transport, keychain, site }: VaultCommandContext): Promise<boolean> => {
  if (await hasDevice(keychain, site)) {
    return true;
  }
  const [device, remote] = [await loadDevice(keychain, site), await transport.load()];
  return device !== undefined && remote !== undefined && (await unlockWith(device, remote)) !== undefined;
};

/* The key is shown nowhere here: it waits as an entry, to be read on the phone
   and written on paper from there. Inside the vault it opens nothing that its
   reader has not opened already. `save` keeps the entry and reads it back; until
   then the key also stays in the password store, so a repeat can finish. */
export const createVaultForPhone = async (
  context: VaultCommandContext,
  save: (recoveryKey: string) => Promise<Outcome>,
): Promise<Outcome> => {
  const { keychain, site, print } = context;
  const waiting = await keychain.get(waitingOf(site));
  const half = waiting !== undefined && (await holdsThisVault(context));
  const refusal = half ? undefined : await refusalToCreate(context);
  if (refusal !== undefined) {
    return refusal;
  }
  const recovery = createRecoveryKey();
  const shown = half ? waiting : formatRecoveryKey(recovery);
  if (!half) {
    await keychain.set(waitingOf(site), shown);
    const made = await makeVault(context, recovery);
    if (made.kind !== 'ok') {
      return made;
    }
  }
  const saved = await save(shown);
  if (saved.kind === 'ok') {
    await keychain.remove(waitingOf(site));
    print('The vault is ready. Connect the phone, open "Recovery key" there and write it on paper.');
  }
  return saved;
};
