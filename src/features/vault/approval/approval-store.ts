export type StoredClient = {
  readonly clientId: string;
  readonly label: string;
  readonly publicKey: string;
  readonly createdAt: number;
  /* 0 while it waits for the owner. */
  readonly connectedAt: number;
};

export type NewClient = Pick<StoredClient, 'clientId' | 'label' | 'publicKey'>;

export type NewAsk = { readonly requestId: string; readonly clientId: string; readonly ask: string };

export type StoredAsk = NewAsk & { readonly createdAt: number };

export type AskState =
  | { readonly state: 'waiting' }
  | { readonly state: 'answered'; readonly answer: string }
  /* Collected, taken back, or too late. */
  | { readonly state: 'ended' };

/* Opaque rows only: links, asks and answers are sealed text. */
export type ApprovalStore = {
  readonly addClient: (vaultId: string, client: NewClient) => Promise<'ok' | 'taken' | 'full'>;
  readonly listClients: (vaultId: string) => Promise<readonly StoredClient[]>;
  /* The wrapped link key, `''` while the computer waits. */
  readonly findLink: (vaultId: string, clientId: string) => Promise<string | undefined>;
  /* Once: `false` for a computer that does not wait. */
  readonly connect: (vaultId: string, clientId: string, wrapped: string) => Promise<boolean>;
  readonly removeClient: (vaultId: string, clientId: string) => Promise<boolean>;
  readonly addAsk: (vaultId: string, ask: NewAsk) => Promise<'ok' | 'not-connected' | 'taken' | 'full'>;
  readonly listOpenAsks: (vaultId: string) => Promise<readonly StoredAsk[]>;
  readonly findAsk: (vaultId: string, requestId: string) => Promise<AskState | undefined>;
  /* Once: `false` for an ask that is not open. */
  readonly answer: (vaultId: string, requestId: string, answer: string) => Promise<boolean>;
  readonly closeAsk: (vaultId: string, requestId: string) => Promise<void>;
  readonly sweep: () => Promise<void>;
};
