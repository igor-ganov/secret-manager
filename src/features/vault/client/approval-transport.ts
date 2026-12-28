import type { AskState, LinkState, NewAsk, NewClient, StoredClient } from '../approval/approval-store.ts';

/* The server as a computer without the vault key sees it. */
export type ApprovalTransport = {
  readonly requestLink: (client: NewClient) => Promise<'ok' | 'taken' | 'named' | 'full'>;
  /* `undefined` when the computer was refused, disconnected, or waited too long. */
  readonly findLink: (clientId: string) => Promise<(LinkState & { readonly vaultId: string }) | undefined>;
  /* The computer's nonce; nothing is said about one that comes too late. */
  readonly reveal: (clientId: string, nonce: string) => Promise<void>;
  readonly removeClient: (clientId: string) => Promise<void>;
  readonly listClients: () => Promise<readonly Pick<StoredClient, 'clientId' | 'label' | 'connectedAt'>[]>;
  readonly sendAsk: (ask: NewAsk) => Promise<'ok' | 'not-connected' | 'taken' | 'full'>;
  readonly findAsk: (requestId: string) => Promise<AskState | undefined>;
  readonly closeAsk: (requestId: string) => Promise<void>;
};
