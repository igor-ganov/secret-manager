import type { D1Database, D1PreparedStatement } from '../../cloudflare/d1-types.ts';
import { OPEN_MS } from './approval-messages.ts';
import { nameKeyOf } from './name-key.ts';
import type { ApprovalStore, AskState, LinkState, StoredAsk, StoredClient } from './approval-store.ts';

/* AP-4.2. */
export const ANSWER_MS = 10 * 60 * 1000;
/* The id of an ask outlives the phone's own limit for its age, so a copy of an
   old ask finds its id taken for as long as the phone would look at it. */
export const ASK_ID_MS = 2 * OPEN_MS;
export const MAX_WAITING_CLIENTS = 5;
export const MAX_CONNECTED = 20;
/* For each computer, so that one cannot keep the others from asking. */
export const MAX_ASKS = 20;
/* Characters of asks and answers of one computer, and of what the phone loads in one answer. */
export const MAX_TEXT = 8_000_000;

type Dependencies = { readonly database: D1Database; readonly now: () => number };

type AskRow = { readonly answer: string; readonly createdAt: number; readonly answeredAt: number; readonly closedAt: number };

const IS_CONNECTED = 'EXISTS (SELECT 1 FROM vault_computers WHERE vault_id = ?1 AND client_id = ?2 AND connected_at > 0)';
const IS_WAITING = 'connected_at = 0';
const IS_OPEN = 'answered_at = 0 AND closed_at = 0';
const nameInUse = (nameKey: string): string =>
  `EXISTS (SELECT 1 FROM vault_computers AS other WHERE other.vault_id = ?1 AND other.connected_at > 0 AND other.name_key = ${nameKey})`;

export const createApprovalStore = ({ database, now }: Dependencies): ApprovalStore => {
  const change = async (...statements: readonly D1PreparedStatement[]): Promise<boolean> =>
    (await database.batch(statements)).at(-1)?.meta.changes === 1;

  const kindOf = (kind: string | null): Pick<StoredAsk, 'kind'> => (kind === 'terminal' ? { kind } : {});

  const exists = async (statement: D1PreparedStatement): Promise<boolean> => (await statement.first()) !== null;

  const isConnected = (vaultId: string, clientId: string): Promise<boolean> =>
    exists(database.prepare(`SELECT 1 WHERE ${IS_CONNECTED}`).bind(vaultId, clientId));

  const stateOf = ({ answer, createdAt, answeredAt, closedAt }: AskRow): AskState => {
    if (closedAt > 0) {
      return { state: 'ended' };
    }
    if (answeredAt > 0) {
      return answeredAt > now() - ANSWER_MS && answer !== '' ? { state: 'answered', answer } : { state: 'ended' };
    }
    return { state: createdAt > now() - OPEN_MS ? 'waiting' : 'ended' };
  };

  return {
    addClient: async (vaultId, { clientId, label, publicKey, commit }) => {
      const added = await change(
        database
          .prepare(
            `INSERT INTO vault_computers (vault_id, client_id, label, public_key, created_at, seen_at, commitment, name_key)
             SELECT ?1, ?2, ?3, ?4, ?5, ?5, ?8, ?9
             WHERE NOT ${nameInUse('?9')}
             AND (SELECT COUNT(*) FROM vault_computers WHERE vault_id = ?1 AND connected_at = 0 AND created_at > ?6) < ?7
             ON CONFLICT DO NOTHING`,
          )
          .bind(vaultId, clientId, label, publicKey, now(), now() - OPEN_MS, MAX_WAITING_CLIENTS, commit, nameKeyOf(label)),
      );
      if (added) {
        return 'ok';
      }
      /* The id first: an attempt whose answer got lost is repeated. */
      const known = database.prepare('SELECT 1 FROM vault_computers WHERE vault_id = ?1 AND client_id = ?2').bind(vaultId, clientId);
      if (await exists(known)) {
        return 'taken';
      }
      return (await exists(database.prepare(`SELECT 1 WHERE ${nameInUse('?2')}`).bind(vaultId, nameKeyOf(label)))) ? 'named' : 'full';
    },

    listClients: async (vaultId) =>
      (
        await database
          .prepare(
            `SELECT client_id AS clientId, label, public_key AS publicKey, commitment AS "commit",
                    phone_key AS phoneKey, phone_nonce AS phoneNonce, nonce,
                    created_at AS createdAt, seen_at AS seenAt, connected_at AS connectedAt
             FROM vault_computers WHERE vault_id = ?1 AND (connected_at > 0 OR created_at > ?2) ORDER BY created_at, client_id`,
          )
          .bind(vaultId, now() - OPEN_MS)
          .all<StoredClient>()
      ).results,

    lookForLink: async (vaultId, clientId) => {
      await change(
        database
          .prepare('UPDATE vault_computers SET seen_at = ?3 WHERE vault_id = ?1 AND client_id = ?2 AND connected_at = 0')
          .bind(vaultId, clientId, now()),
      );
      return (
        (await database
          .prepare(
            `SELECT phone_key AS phoneKey, phone_nonce AS phoneNonce, wrapped_link AS wrapped FROM vault_computers
             WHERE vault_id = ?1 AND client_id = ?2 AND (connected_at > 0 OR created_at > ?3)`,
          )
          .bind(vaultId, clientId, now() - OPEN_MS)
          .first<LinkState>()) ?? undefined
      );
    },

    meet: (vaultId, clientId, { phoneKey, phoneNonce }) =>
      change(
        database
          .prepare(
            `UPDATE vault_computers SET phone_key = ?3, phone_nonce = ?4
             WHERE vault_id = ?1 AND client_id = ?2 AND ${IS_WAITING} AND created_at > ?5
             AND (nonce = '' OR phone_key = ?3 AND phone_nonce = ?4)`,
          )
          .bind(vaultId, clientId, phoneKey, phoneNonce, now() - OPEN_MS),
      ),

    reveal: (vaultId, clientId, nonce) =>
      change(
        database
          .prepare(
            `UPDATE vault_computers SET nonce = ?3
             WHERE vault_id = ?1 AND client_id = ?2 AND ${IS_WAITING} AND created_at > ?4
             AND phone_key <> '' AND (nonce = '' OR nonce = ?3)`,
          )
          .bind(vaultId, clientId, nonce, now() - OPEN_MS),
      ),

    connect: async (vaultId, clientId, wrapped) => {
      const connected = await change(
        database
          .prepare(
            `UPDATE vault_computers SET wrapped_link = ?3, connected_at = ?4
             WHERE vault_id = ?1 AND client_id = ?2 AND ${IS_WAITING} AND nonce <> '' AND created_at > ?5
             AND NOT ${nameInUse('vault_computers.name_key')}
             AND (SELECT COUNT(*) FROM vault_computers WHERE vault_id = ?1 AND connected_at > 0) < ?6`,
          )
          .bind(vaultId, clientId, wrapped, now(), now() - OPEN_MS, MAX_CONNECTED),
      );
      if (connected) {
        return 'ok';
      }
      const waiting = await database
        .prepare(
          `SELECT ${nameInUse('vault_computers.name_key')} AS named FROM vault_computers
           WHERE vault_id = ?1 AND client_id = ?2 AND ${IS_WAITING} AND nonce <> '' AND created_at > ?3`,
        )
        .bind(vaultId, clientId, now() - OPEN_MS)
        .first<{ readonly named: number }>();
      return waiting === null ? 'not-waiting' : waiting.named > 0 ? 'named' : 'full';
    },

    removeClient: (vaultId, clientId) =>
      change(
        database.prepare(`DELETE FROM vault_ask_kinds WHERE vault_id = ?1 AND request_id IN (SELECT request_id FROM vault_asks WHERE vault_id = ?1 AND client_id = ?2)`).bind(vaultId, clientId),
        database.prepare('DELETE FROM vault_asks WHERE vault_id = ?1 AND client_id = ?2').bind(vaultId, clientId),
        database.prepare('DELETE FROM vault_computers WHERE vault_id = ?1 AND client_id = ?2').bind(vaultId, clientId),
      ),

    /* A closed ask counts for a while longer, or one computer could write
       without an end by asking and taking back. */
    addAsk: async (vaultId, { requestId, clientId, ask, kind }) => {
      /* Before the ask, as an id that is taken keeps the kind it has. Without an ask the sweep removes it. */
      const keepKind = database
        .prepare(
          `INSERT INTO vault_ask_kinds (vault_id, request_id, kind)
           SELECT ?1, ?2, ?3 WHERE ?3 <> '' AND NOT EXISTS (SELECT 1 FROM vault_asks WHERE vault_id = ?1 AND request_id = ?2)
           ON CONFLICT DO NOTHING`,
        )
        .bind(vaultId, requestId, kind ?? '');
      const added = await change(
        keepKind,
        database
          .prepare(
            `INSERT INTO vault_asks (vault_id, client_id, request_id, ask, created_at)
             SELECT ?1, ?2, ?3, ?4, ?5 WHERE ${IS_CONNECTED}
             AND (SELECT COALESCE(SUM(closed_at = 0 OR closed_at > ?6), 0) < ?7
                         AND COALESCE(SUM(LENGTH(ask) + LENGTH(answer)), 0) + LENGTH(?4) <= ?8
                  FROM vault_asks WHERE vault_id = ?1 AND client_id = ?2)
             ON CONFLICT DO NOTHING`,
          )
          .bind(vaultId, clientId, requestId, ask, now(), now() - ANSWER_MS, MAX_ASKS, MAX_TEXT),
      );
      if (added) {
        return 'ok';
      }
      if (!(await isConnected(vaultId, clientId))) {
        return 'not-connected';
      }
      const known = database.prepare('SELECT 1 FROM vault_asks WHERE vault_id = ?1 AND request_id = ?2').bind(vaultId, requestId);
      return (await exists(known)) ? 'taken' : 'full';
    },

    listOpenAsks: async (vaultId) =>
      (
        await database
          .prepare(
            `SELECT requestId, clientId, ask, createdAt, kind FROM (
               SELECT (SELECT kind FROM vault_ask_kinds AS kinds WHERE kinds.vault_id = ?1 AND kinds.request_id = vault_asks.request_id) AS kind,
                      request_id AS requestId, client_id AS clientId, ask, created_at AS createdAt,
                      SUM(LENGTH(ask)) OVER (ORDER BY LENGTH(ask), created_at, request_id) AS size
               FROM vault_asks WHERE vault_id = ?1 AND ${IS_OPEN} AND created_at > ?2)
             WHERE size <= ?3 ORDER BY createdAt, requestId`,
          )
          .bind(vaultId, now() - OPEN_MS, MAX_TEXT)
          .all<Omit<StoredAsk, 'kind'> & { readonly kind: string | null }>()
      ).results.map(({ kind, ...open }) => ({ ...open, ...kindOf(kind) })),

    openNews: async (vaultId) => {
      const row = await database
        .prepare(
          `SELECT COUNT(*) AS open, COUNT(kinds.kind) AS terminals FROM vault_asks
           LEFT JOIN vault_ask_kinds AS kinds ON kinds.vault_id = vault_asks.vault_id AND kinds.request_id = vault_asks.request_id
           WHERE vault_asks.vault_id = ?1 AND ${IS_OPEN} AND created_at > ?2`,
        )
        .bind(vaultId, now() - OPEN_MS)
        .first<{ readonly open: number; readonly terminals: number }>();
      if (row === null || row.open === 0) {
        return undefined;
      }
      return row.open === row.terminals ? 'terminal' : 'ask';
    },

    vaultsWithOpenAsks: async () =>
      (
        await database
          .prepare(`SELECT DISTINCT vault_id AS vaultId FROM vault_asks WHERE ${IS_OPEN} AND created_at > ?1`)
          .bind(now() - OPEN_MS)
          .all<{ readonly vaultId: string }>()
      ).results.map(({ vaultId }) => vaultId),

    findAsk: async (vaultId, requestId) => {
      const row = await database
        .prepare(
          `SELECT answer, created_at AS createdAt, answered_at AS answeredAt, closed_at AS closedAt FROM vault_asks
           WHERE vault_id = ?1 AND request_id = ?2`,
        )
        .bind(vaultId, requestId)
        .first<AskRow>();
      return row === null ? undefined : stateOf(row);
    },

    /* The ask itself is not needed any more: the computer kept its hash. */
    answer: async (vaultId, requestId, answer) => {
      const answered = await change(
        database
          .prepare(
            `UPDATE vault_asks SET answer = ?3, answered_at = ?4, ask = ''
             WHERE vault_id = ?1 AND request_id = ?2 AND ${IS_OPEN} AND created_at > ?5
             AND (SELECT SUM(LENGTH(other.ask) + LENGTH(other.answer)) FROM vault_asks AS other
                  WHERE other.vault_id = ?1 AND other.client_id = vault_asks.client_id) - LENGTH(ask) + LENGTH(?3) <= ?6`,
          )
          .bind(vaultId, requestId, answer, now(), now() - OPEN_MS, MAX_TEXT),
      );
      if (answered) {
        return 'ok';
      }
      const open = database
        .prepare(`SELECT 1 FROM vault_asks WHERE vault_id = ?1 AND request_id = ?2 AND ${IS_OPEN} AND created_at > ?3`)
        .bind(vaultId, requestId, now() - OPEN_MS);
      return (await exists(open)) ? 'full' : 'not-open';
    },

    closeAsk: async (vaultId, requestId) => {
      await change(
        database
          .prepare(
            `UPDATE vault_asks SET ask = '', answer = '', closed_at = ?3
             WHERE vault_id = ?1 AND request_id = ?2 AND closed_at = 0`,
          )
          .bind(vaultId, requestId, now()),
      );
    },

    sweep: async () => {
      await database.batch([
        database
          .prepare(
            `UPDATE vault_asks SET ask = '', answer = '', closed_at = ?1
             WHERE closed_at = 0 AND (created_at <= ?2 AND answered_at = 0 OR answered_at > 0 AND answered_at <= ?3)`,
          )
          .bind(now(), now() - OPEN_MS, now() - ANSWER_MS),
        database.prepare('DELETE FROM vault_asks WHERE created_at <= ?1').bind(now() - ASK_ID_MS),
        database.prepare('DELETE FROM vault_ask_kinds WHERE NOT EXISTS (SELECT 1 FROM vault_asks WHERE vault_asks.vault_id = vault_ask_kinds.vault_id AND vault_asks.request_id = vault_ask_kinds.request_id)'),
        database.prepare('DELETE FROM vault_computers WHERE connected_at = 0 AND created_at <= ?1').bind(now() - OPEN_MS),
      ]);
    },
  };
};
