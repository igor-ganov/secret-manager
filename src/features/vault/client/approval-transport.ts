import type { AskState, NewAsk, NewClient, StoredClient } from '../approval/approval-store.ts';

/* The server as a computer without the vault key sees it. */
export type ApprovalTransport = {
  readonly requestLink: (client: NewClient) => Promise<'ok' | 'taken' | 'named' | 'full'>;
  /* `wrapped` is `''` while the owner has not answered; `undefined` when the
     computer was refused, disconnected, or waited too long. */
  readonly findLink: (clientId: string) => Promise<{ readonly vaultId: string; readonly wrapped: string } | undefined>;
  readonly removeClient: (clientId: string) => Promise<void>;
  readonly listClients: () => Promise<readonly StoredClient[]>;
  readonly sendAsk: (ask: NewAsk) => Promise<'ok' | 'not-connected' | 'taken' | 'full'>;
  readonly findAsk: (requestId: string) => Promise<AskState | undefined>;
  readonly closeAsk: (requestId: string) => Promise<void>;
};
