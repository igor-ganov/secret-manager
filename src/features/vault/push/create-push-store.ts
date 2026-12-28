import type { D1Database } from '../../cloudflare/d1-types.ts';
import type { PushAddress, PushStore } from './push-store.ts';

export const MAX_PHONES = 10;
/* Of one vault, whoever asks: the phone lists everything that waits anyway. */
export const QUIET_MS = 30_000;
const HOUR = 60 * 60 * 1000;
export const MAX_PER_HOUR = 20;

type Dependencies = { readonly database: D1Database; readonly now: () => number };

export const createPushStore = ({ database, now }: Dependencies): PushStore => {
  /* `only`: one more condition. Whoever writes the row may tell. */
  const claim = async (vaultId: string, only: string): Promise<boolean> => {
    const time = now();
    const [, told] = await database.batch([
      database.prepare('DELETE FROM vault_push_sent WHERE vault_id = ?1 AND told_at <= ?2').bind(vaultId, time - HOUR),
      database
        .prepare(
          `INSERT INTO vault_push_sent (vault_id, told_at) SELECT ?1, ?2
           WHERE (SELECT COUNT(*) FROM vault_push_sent WHERE vault_id = ?1) < ?4
           AND NOT EXISTS (SELECT 1 FROM vault_push_sent WHERE vault_id = ?1 AND told_at > ?3) AND ${only}`,
        )
        .bind(vaultId, time, time - QUIET_MS, MAX_PER_HOUR),
    ]);
    if (told?.meta.changes !== 1) {
      return false;
    }
    /* Before the phones are told: what comes until then is in the list they load. */
    await database.prepare('DELETE FROM vault_push_held WHERE vault_id = ?1').bind(vaultId).run();
    return true;
  };

  return {
    mayTell: async (vaultId) => {
      if (await claim(vaultId, 'TRUE')) {
        return true;
      }
      await database.prepare('INSERT INTO vault_push_held (vault_id) VALUES (?1) ON CONFLICT DO NOTHING').bind(vaultId).run();
      return false;
    },

    mayTellLate: (vaultId) => claim(vaultId, 'EXISTS (SELECT 1 FROM vault_push_held WHERE vault_id = ?1)'),

    list: async (vaultId) =>
      (
        await database
          .prepare('SELECT push_id AS pushId, endpoint, p256dh, auth FROM vault_push WHERE vault_id = ?1 ORDER BY push_id')
          .bind(vaultId)
          .all<PushAddress>()
      ).results,

    save: async (vaultId, { pushId, endpoint, p256dh, auth }) => {
      const [saved] = await database.batch([
        database
          .prepare(
            `INSERT INTO vault_push (vault_id, push_id, endpoint, p256dh, auth, updated_at)
             SELECT ?1, ?2, ?3, ?4, ?5, ?6
             WHERE (SELECT COUNT(*) FROM vault_push WHERE vault_id = ?1 AND push_id <> ?2) < ?7
             ON CONFLICT (vault_id, push_id) DO UPDATE SET
               endpoint = excluded.endpoint, p256dh = excluded.p256dh, auth = excluded.auth, updated_at = excluded.updated_at`,
          )
          .bind(vaultId, pushId, endpoint, p256dh, auth, now(), MAX_PHONES),
      ]);
      return saved?.meta.changes === 1;
    },

    remove: async (vaultId, pushId) => {
      await database.prepare('DELETE FROM vault_push WHERE vault_id = ?1 AND push_id = ?2').bind(vaultId, pushId).run();
    },

    drop: async (vaultId, { pushId, endpoint }) => {
      await database
        .prepare('DELETE FROM vault_push WHERE vault_id = ?1 AND push_id = ?2 AND endpoint = ?3')
        .bind(vaultId, pushId, endpoint)
        .run();
    },
  };
};
