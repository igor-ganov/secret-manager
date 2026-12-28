/* The Web Push subscription of one phone; `pushId` is made by the phone. */
export type PushAddress = { readonly pushId: string; readonly endpoint: string; readonly p256dh: string; readonly auth: string };

export type PushStore = {
  /* Whether the phones may be told now. `false`: they were told a moment ago or too often, and it is noted that more came. */
  readonly mayTell: (vaultId: string) => Promise<boolean>;
  /* The same for what was noted; `false` also when there is nothing. */
  readonly mayTellLate: (vaultId: string) => Promise<boolean>;
  readonly list: (vaultId: string) => Promise<readonly PushAddress[]>;
  /* A new address of the same phone replaces the old one. `false`: too many phones. */
  readonly save: (vaultId: string, address: PushAddress) => Promise<boolean>;
  readonly remove: (vaultId: string, pushId: string) => Promise<void>;
  /* Only while the phone has not given another address meanwhile. */
  readonly drop: (vaultId: string, address: PushAddress) => Promise<void>;
};
