import type { D1Database, D1PreparedStatement } from '../../cloudflare/d1-types.ts';
import type { EntryChange, StoredEntry, StoredKey, StoredVault, StoredVersion, VaultStore } from './vault-store.ts';

export const HISTORY_MS = 90 * 24 * 60 * 60 * 1000;
/* The computer that shows the code waits as long, but it may lose its connection. */
export const PAIRING_MS = 5 * 60 * 1000;
/* A new device asks with its public key and waits for a connected one to answer. */
export const REQUEST_MS = 60 * 60 * 1000;

type Dependencies = { readonly database: D1Database; readonly now: () => number };

/* Every statement of a commit repeats this, so a stale one touches no row. */
const AT_BASE = 'EXISTS (SELECT 1 FROM vaults WHERE vault_id = ?1 AND revision = ?2)';

/* A repeated entry version rolls the whole batch back; to the client that is
   the same as a stale base. Any other failure stays an error. */
const falseOnRepeat = (error: unknown): false => {
  if (error instanceof Error && error.message.includes('UNIQUE constraint failed')) {
    return false;
  }
  throw error;
};

export const createVaultStore = ({ database, now }: Dependencies): VaultStore => {
  const insertKey = (vaultId: string, key: StoredKey): D1PreparedStatement =>
    database
      .prepare(
        `INSERT INTO vault_key_copies (vault_id, key_id, kind, label, wrapped, created_at)
         SELECT ?1, ?2, ?3, ?4, ?5, ?6 WHERE EXISTS (SELECT 1 FROM vaults WHERE vault_id = ?1)
         ON CONFLICT DO NOTHING`,
      )
      .bind(vaultId, key.keyId, key.kind, key.label, key.wrapped, now());

  /* The id comes from the client: the subject keeps a new vault's keys out of
     somebody else's vault with the same id. */
  const insertFirstKey = (vaultId: string, subject: string, key: StoredKey): D1PreparedStatement =>
    database
      .prepare(
        `INSERT INTO vault_key_copies (vault_id, key_id, kind, label, wrapped, created_at)
         SELECT ?1, ?2, ?3, ?4, ?5, ?7 WHERE EXISTS (SELECT 1 FROM vaults WHERE vault_id = ?1 AND subject = ?6)
         ON CONFLICT DO NOTHING`,
      )
      .bind(vaultId, key.keyId, key.kind, key.label, key.wrapped, subject, now());

  const supersede = (vaultId: string, base: number, time: number, entryId: string): D1PreparedStatement =>
    database
      .prepare(
        `UPDATE vault_entries SET superseded_at = ?4
         WHERE vault_id = ?1 AND entry_id = ?3 AND superseded_at = 0 AND ${AT_BASE}`,
      )
      .bind(vaultId, base, entryId, time);

  const insertVersion = (vaultId: string, base: number, time: number, entry: StoredEntry): D1PreparedStatement =>
    database
      .prepare(
        `INSERT INTO vault_entries (vault_id, entry_id, version, body, created_at)
         SELECT ?1, ?3, ?4, ?5, ?6 WHERE ${AT_BASE}`,
      )
      .bind(vaultId, base, entry.entryId, entry.version, entry.body, time);

  const statementsOf =
    (vaultId: string, base: number, time: number) =>
    (change: EntryChange): readonly D1PreparedStatement[] => {
      switch (change.kind) {
        case 'put':
          return [supersede(vaultId, base, time, change.entryId), insertVersion(vaultId, base, time, change)];
        case 'remove':
          return [supersede(vaultId, base, time, change.entryId)];
      }
    };

  return {
    create: async ({ vaultId, subject, manifest, keys }) => {
      const [created] = await database.batch([
        database
          .prepare('INSERT INTO vaults (vault_id, subject, revision, manifest) VALUES (?1, ?2, 0, ?3) ON CONFLICT DO NOTHING')
          .bind(vaultId, subject, manifest),
        ...keys.map((key) => insertFirstKey(vaultId, subject, key)),
      ]);
      return created?.meta.changes === 1;
    },

    find: async (subject) =>
      (await database
        .prepare('SELECT vault_id AS vaultId, revision, manifest FROM vaults WHERE subject = ?1')
        .bind(subject)
        .first<StoredVault>()) ?? undefined,

    commit: async (vaultId, { base, manifest, changes }) => {
      /* One time for the whole write, so that it can be found and taken back as one. */
      const time = now();
      const results = await database
        .batch([
        ...changes.flatMap(statementsOf(vaultId, base, time)),
        /* A revision comes again after a repair by hand (documentation/operations/vault-repair.md). */
        database
          .prepare(
            `INSERT INTO vault_manifests (vault_id, revision, manifest, superseded_at)
             SELECT vault_id, revision, manifest, ?3 FROM vaults WHERE vault_id = ?1 AND revision = ?2
             ON CONFLICT (vault_id, revision) DO UPDATE SET manifest = excluded.manifest, superseded_at = excluded.superseded_at`,
          )
          .bind(vaultId, base, time),
        database
          .prepare('UPDATE vaults SET revision = revision + 1, manifest = ?3 WHERE vault_id = ?1 AND revision = ?2')
          .bind(vaultId, base, manifest),
      ])
        .catch(falseOnRepeat);
      return results !== false && results.at(-1)?.meta.changes === 1;
    },

    listCurrent: async (vaultId) =>
      (
        await database
          .prepare(
            `SELECT entry_id AS entryId, version, body FROM vault_entries
             WHERE vault_id = ?1 AND superseded_at = 0 ORDER BY entry_id`,
          )
          .bind(vaultId)
          .all<StoredEntry>()
      ).results,

    history: async (vaultId, entryId) =>
      (
        await database
          .prepare(
            `SELECT entry_id AS entryId, version, body, created_at AS createdAt FROM vault_entries
             WHERE vault_id = ?1 AND entry_id = ?2 ORDER BY version DESC`,
          )
          .bind(vaultId, entryId)
          .all<StoredVersion>()
      ).results,

    listKeys: async (vaultId) =>
      (
        await database
          .prepare(
            `SELECT key_id AS keyId, kind, label, wrapped FROM vault_key_copies
             WHERE vault_id = ?1 AND removed_at = 0 AND (kind <> 'pairing' OR created_at > ?2)
             AND (kind <> 'request' OR created_at > ?3) ORDER BY key_id`,
          )
          .bind(vaultId, now() - PAIRING_MS, now() - REQUEST_MS)
          .all<StoredKey>()
      ).results,

    addKey: async (vaultId, key) => {
      const [added] = await database.batch([insertKey(vaultId, key)]);
      return added?.meta.changes === 1;
    },

    removeKey: async (vaultId, keyId) => {
      /* A removed copy stays for a while: a stolen sign-in must not lock the owner out for good. */
      const results = await database.batch([
        database
          .prepare("DELETE FROM vault_key_copies WHERE vault_id = ?1 AND key_id = ?2 AND kind IN ('pairing', 'request')")
          .bind(vaultId, keyId),
        database
          .prepare(
            `UPDATE vault_key_copies SET removed_at = ?3
             WHERE vault_id = ?1 AND key_id = ?2 AND removed_at = 0 AND kind NOT IN ('recovery', 'pairing', 'request')
             AND (SELECT COUNT(*) FROM vault_key_copies WHERE vault_id = ?1 AND removed_at = 0 AND kind NOT IN ('pairing', 'request')) > 1`,
          )
          .bind(vaultId, keyId, now()),
      ]);
      return results.some(({ meta }) => meta.changes === 1);
    },

    sweep: async () => {
      await database.batch([
        database.prepare('DELETE FROM vault_entries WHERE superseded_at > 0 AND superseded_at < ?1').bind(now() - HISTORY_MS),
        database.prepare('DELETE FROM vault_manifests WHERE superseded_at < ?1').bind(now() - HISTORY_MS),
        database.prepare('DELETE FROM vault_key_copies WHERE removed_at > 0 AND removed_at < ?1').bind(now() - HISTORY_MS),
        database.prepare("DELETE FROM vault_key_copies WHERE kind = 'pairing' AND created_at <= ?1").bind(now() - PAIRING_MS),
        database.prepare("DELETE FROM vault_key_copies WHERE kind = 'request' AND created_at <= ?1").bind(now() - REQUEST_MS),
      ]);
    },
  };
};
