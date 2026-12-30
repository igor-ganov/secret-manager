export type NewClient = {
  readonly clientId: string;
  readonly label: string;
  readonly publicKey: string;
  /* Fixes the computer's nonce before the phone has said anything. */
  readonly commit: string;
};

export type PhoneMeeting = { readonly phoneKey: string; readonly phoneNonce: string };

/* `''` and 0 for what has not come yet. */
export type StoredClient = NewClient &
  PhoneMeeting & {
    readonly nonce: string;
    readonly createdAt: number;
    /* When the computer looked last, while it waits. */
    readonly seenAt: number;
    readonly connectedAt: number;
  };

export type LinkState = PhoneMeeting & { readonly wrapped: string };

export type NewAsk = {
  readonly requestId: string;
  readonly clientId: string;
  readonly ask: string;
  /* The one kind the server knows of, as the phone opens it with another key (AP-9.2). */
  readonly kind?: 'terminal';
};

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
  /* For the computer itself: this is its look. */
  readonly lookForLink: (vaultId: string, clientId: string) => Promise<LinkState | undefined>;
  /* `false` once the nonce is there, unless it is the same meeting again. */
  readonly meet: (vaultId: string, clientId: string, meeting: PhoneMeeting) => Promise<boolean>;
  /* Once, and only after a meeting; `true` also for the same nonce again. */
  readonly reveal: (vaultId: string, clientId: string, nonce: string) => Promise<boolean>;
  /* Once, and only after the nonce: afterwards the computer does not wait any more. */
  readonly connect: (vaultId: string, clientId: string, wrapped: string) => Promise<'ok' | 'not-waiting' | 'named' | 'full'>;
  readonly removeClient: (vaultId: string, clientId: string) => Promise<boolean>;
  readonly addAsk: (vaultId: string, ask: NewAsk) => Promise<'ok' | 'not-connected' | 'taken' | 'full'>;
  /* Oldest first. The largest are left out while all together are too large for one answer. */
  readonly listOpenAsks: (vaultId: string) => Promise<readonly StoredAsk[]>;
  /* What the phone may be told about them; `undefined` when there are none. */
  readonly openNews: (vaultId: string) => Promise<'ask' | 'terminal' | undefined>;
  readonly vaultsWithOpenAsks: () => Promise<readonly string[]>;
  readonly findAsk: (vaultId: string, requestId: string) => Promise<AskState | undefined>;
  /* Once: afterwards the ask is not open any more. */
  readonly answer: (vaultId: string, requestId: string, answer: string) => Promise<'ok' | 'not-open' | 'full'>;
  readonly closeAsk: (vaultId: string, requestId: string) => Promise<void>;
  readonly sweep: () => Promise<void>;
};
