import type { ApprovalTransport } from '../../features/vault/client/approval-transport.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

const unexpected = async (): Promise<never> => {
  throw new Error('no request to the owner expected');
};

const nobodyAsks: ApprovalTransport = {
  requestLink: unexpected,
  findLink: unexpected,
  reveal: unexpected,
  removeClient: unexpected,
  listClients: async () => [],
  sendAsk: unexpected,
  findAsk: unexpected,
  closeAsk: unexpected,
};

/* For tests of a computer that holds the vault key itself. */
export const holdingContext: Pick<VaultCommandContext, 'approvals' | 'computerName' | 'makeFolder' | 'resolvePath' | 'now'> = {
  approvals: nobodyAsks,
  computerName: async () => 'laptop',
  makeFolder: async () => true,
  resolvePath: (path) => path,
  now: Date.now,
};

const HOLDING: ReadonlySet<string> = new Set(['create', 'recover', 'approve', 'pair']);

export const withKeyFlag = (words: readonly string[]): readonly string[] =>
  words.some((word) => HOLDING.has(word)) ? [...words, '--holds-vault-key'] : words;
