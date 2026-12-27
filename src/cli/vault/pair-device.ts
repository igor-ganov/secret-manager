import { toBase64url } from '../../features/crypto/base64url.ts';
import type { StoredKey } from '../../features/vault/store/vault-store.ts';
import type { VaultTransport } from '../../features/vault/client/vault-transport.ts';
import { wrapVaultKey } from '../../features/vault/crypto/key-wrapping.ts';
import { createPairingCode, formatPairingCode } from '../../features/vault/crypto/pairing-code.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import { renderQr } from './render-qr.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

const STEP_MS = 2000;
const STEPS = 150;

const NOT_A_TERMINAL = 'Run this yourself in a terminal window: it shows a code that opens the vault, which no program may record.';
const NOBODY = 'Nobody scanned the code in 5 minutes; it no longer works. Run the command again.';

type Unlocked = { readonly vaultId: string; readonly vaultKey: CryptoKey; readonly keys: readonly StoredKey[]; readonly revision: number };

/* The new device removes the code's row itself, as its last step. */
const newDevice = async (
  { transport, wait }: Pick<VaultCommandContext, 'transport' | 'wait'>,
  pairId: string,
  known: ReadonlySet<string>,
  left: number,
): Promise<string | undefined> => {
  if (left === 0) {
    return undefined;
  }
  await wait(STEP_MS);
  const keys = (await transport.load())?.keys ?? [];
  const added = keys.find(({ keyId, kind }) => kind === 'device' && keyId !== pairId && !known.has(keyId));
  return added !== undefined && !keys.some(({ keyId }) => keyId === pairId)
    ? added.label
    : newDevice({ transport, wait }, pairId, known, left - 1);
};

const withdraw = async (transport: VaultTransport, pairId: string): Promise<void> => {
  await transport.removeKey(pairId);
};

/* Needs both the code from this screen and the owner's sign-in (V-2.5). */
export const pairDevice = async (context: VaultCommandContext, { vaultId, vaultKey, keys, revision }: Unlocked): Promise<Outcome> => {
  const { transport, site, stdoutIsTerminal, print } = context;
  if (!stdoutIsTerminal) {
    return failed(NOT_A_TERMINAL, EXIT.usage);
  }
  const code = createPairingCode(vaultId, revision);
  const wrapped = toBase64url(await wrapVaultKey({ kind: 'pairing', vaultId, secret: code.secret }, vaultKey));
  if (!(await transport.addKey({ keyId: code.pairId, kind: 'device', label: 'pairing code', wrapped }))) {
    return failed('The code could not be made. Try again.', EXIT.rejected);
  }
  try {
    const shown = formatPairingCode(site, code);
    print(renderQr(shown));
    print(`Scan this in the phone application, or paste the text there:\n${shown}\nIt works once and for 5 minutes. Do not send it to anybody.`);
    const label = await newDevice(context, code.pairId, new Set(keys.map(({ keyId }) => keyId)), STEPS);
    if (label === undefined) {
      return failed(NOBODY, EXIT.rejected);
    }
    print(`Connected: ${label}`);
    return succeeded;
  } finally {
    await withdraw(transport, code.pairId);
  }
};
