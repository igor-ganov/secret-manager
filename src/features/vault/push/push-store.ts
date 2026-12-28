/* The Web Push subscription of one phone; `pushId` is made by the phone. */
export type PushAddress = { readonly pushId: string; readonly endpoint: string; readonly p256dh: string; readonly auth: string };

export type PushStore = {
  readonly list: (vaultId: string) => Promise<readonly PushAddress[]>;
  /* A new address of the same phone replaces the old one. `false`: too many phones. */
  readonly save: (vaultId: string, address: PushAddress) => Promise<boolean>;
  readonly remove: (vaultId: string, pushId: string) => Promise<void>;
  /* Only while the phone has not given another address meanwhile. */
  readonly drop: (vaultId: string, address: PushAddress) => Promise<void>;
};
