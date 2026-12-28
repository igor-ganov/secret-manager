export type StoredClient = {
  readonly clientId: string;
  readonly label: string;
  readonly publicKey: string;
  /* Made with the secret of the computer's link, which the server never sees. */
  readonly proof: string;
  readonly createdAt: number;
  /* 0 while it waits for the owner. */
  readonly connectedAt: number;
};

export type NewClient = Pick<StoredClient, 'clientId' | 'label' | 'publicKey' | 'proof'>;

export type NewAsk = { readonly requestId: string; readonly clientId: string; readonly ask: string };

export type StoredAsk = NewAsk & { readonly createdAt: number };

export type AskState =
  | { readonly state: 'waiting' }
  | { readonly state: 'answered'; readonly answer: string }
  /* Collected, taken back, or too late. */
  | { readonly state: 'ended' };

/* Opaque rows only: links, asks and answers are sealed text. */
export type ApprovalStore = {
  /* `named`: a connected computer has this name. */
  readonly addClient: (vaultId: string, client: NewClient) => Promise<'ok' | 'taken' | 'named' | 'full'>;
  readonly listClients: (vaultId: string) => Promise<readonly StoredClient[]>;
  /* The wrapped link key, `''` while the computer waits. */
  readonly findLink: (vaultId: string, clientId: string) => Promise<string | undefined>;
  /* Once: afterwards the computer does not wait any more. */
  readonly connect: (vaultId: string, clientId: string, wrapped: string) => Promise<'ok' | 'not-waiting' | 'named' | 'full'>;
  readonly removeClient: (vaultId: string, clientId: string) => Promise<boolean>;
  readonly addAsk: (vaultId: string, ask: NewAsk) => Promise<'ok' | 'not-connected' | 'taken' | 'full'>;
  /* Oldest first. The largest are left out while all together are too large for one answer. */
  readonly listOpenAsks: (vaultId: string) => Promise<readonly StoredAsk[]>;
  readonly vaultsWithOpenAsks: () => Promise<readonly string[]>;
  readonly findAsk: (vaultId: string, requestId: string) => Promise<AskState | undefined>;
  /* Once: afterwards the ask is not open any more. */
  readonly answer: (vaultId: string, requestId: string, answer: string) => Promise<'ok' | 'not-open' | 'full'>;
  readonly closeAsk: (vaultId: string, requestId: string) => Promise<void>;
  readonly sweep: () => Promise<void>;
};
