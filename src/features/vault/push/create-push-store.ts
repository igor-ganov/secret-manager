import type { D1Database } from '../../cloudflare/d1-types.ts';
import type { PushAddress, PushStore } from './push-store.ts';

export const MAX_PHONES = 10;

type Dependencies = { readonly database: D1Database; readonly now: () => number };

export const createPushStore = ({ database, now }: Dependencies): PushStore => ({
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
});
