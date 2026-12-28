import {
  loadLink, loadPendingLink, removeLink, removePendingLink, saveLink, savePendingLink,
  type ComputerLink, type PendingLink, type SeenMeeting,
} from './computer-link.ts';
import type { Keychain } from './keychain.ts';

/* Several programs of one computer may connect or cancel at the same time. So
   each step reads the password store again, under its lock, and does nothing
   to a connection that is not the caller's any more. Nothing in here may ask
   the server: a sign-in is renewed under the same lock. */
type Store = { readonly keychain: Keychain; readonly site: string };

const isSame = (one: SeenMeeting, other: SeenMeeting): boolean =>
  one.vaultId === other.vaultId && one.phoneKey === other.phoneKey && one.phoneNonce === other.phoneNonce;

const withPending = <T>({ keychain, site }: Store, clientId: string, work: (stored: PendingLink) => Promise<T>): Promise<T | 'gone'> =>
  keychain.exclusive(async () => {
    const stored = await loadPendingLink(keychain, site);
    return stored?.clientId === clientId ? work(stored) : 'gone';
  });

export const markSent = (store: Store, clientId: string): Promise<'ok' | 'gone'> =>
  withPending(store, clientId, async (stored) => {
    await savePendingLink(store.keychain, store.site, { ...stored, sent: true });
    return 'ok' as const;
  });

/* The first meeting stays, whoever wrote it down. The answer is what the
   password store really holds: only then may the nonce go out. */
export const keepMeeting = (store: Store, clientId: string, meeting: SeenMeeting): Promise<SeenMeeting | 'gone' | 'dead' | 'not-kept'> =>
  withPending(store, clientId, async (stored) => {
    if (stored.met !== undefined && !isSame(stored.met, meeting)) {
      return 'dead';
    }
    const met = { ...meeting, revealed: meeting.revealed || stored.met?.revealed === true };
    if (stored.met?.revealed === met.revealed) {
      return met;
    }
    await savePendingLink(store.keychain, store.site, { ...stored, sent: true, met });
    const kept = await loadPendingLink(store.keychain, store.site);
    return kept?.clientId === clientId && kept.met !== undefined && isSame(kept.met, met) ? met : 'not-kept';
  });

/* A connection that was cancelled meanwhile does not come back. */
export const keepLink = (store: Store, link: ComputerLink): Promise<'ok' | 'gone' | 'not-kept'> =>
  withPending(store, link.clientId, async () => ((await saveLink(store.keychain, store.site, link)) ? 'ok' : 'not-kept'));

export const dropPending = (store: Store, clientId: string): Promise<'ok' | 'gone'> =>
  withPending(store, clientId, async () => {
    await removePendingLink(store.keychain, store.site);
    return 'ok' as const;
  });

export const dropLink = ({ keychain, site }: Store, clientId: string): Promise<void> =>
  keychain.exclusive(async () => {
    if ((await loadLink(keychain, site))?.clientId === clientId) {
      await removeLink(keychain, site);
    }
  });
