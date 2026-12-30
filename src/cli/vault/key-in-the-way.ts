import type { Answer } from '../../features/vault/approval/approval-messages.ts';
import { EXIT, failed, type Outcome } from '../outcome.ts';
import type { VaultCommandContext } from './run-vault-command.ts';
import type { SentAsk } from './sent-asks.ts';
import { tableRow } from './table-row.ts';
import { withRetries } from './wait-for-owner.ts';

const NO_VAULT = failed('The server shows no vault, so the answer was not taken. Ask again.', EXIT.rejected);

const heldBy = (labels: readonly string[]): Outcome =>
  failed(`${tableRow([`More than one device holds the vault key: ${labels.join(', ')}`])}. Any of them could have written this answer, so it was not taken. Disconnect the others on the phone, then ask again.`, EXIT.rejected);

/* Whoever holds the vault key can write an answer in the phone's place, and this computer would trust the owner named in it (AP-9.12).
   One that trusts an owner already compares him itself. `undefined`: nothing is in the way. */
export const keyInTheWay = async (context: VaultCommandContext, ask: SentAsk, answer: Answer): Promise<Outcome | undefined> => {
  if (answer.kind !== 'terminal' || ask.isPinned === true) {
    return undefined;
  }
  const remote = await withRetries(context, () => context.transport.load());
  const holders = remote?.keys.filter(({ kind }) => kind === 'device') ?? [];
  if (remote === undefined) {
    return NO_VAULT;
  }
  return holders.length > 1 ? heldBy(holders.map(({ label }) => label)) : undefined;
};
