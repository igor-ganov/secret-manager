import type { D1Database, D1PreparedStatement } from '../../cloudflare/d1-types.ts';
import type { ApprovalStore, AskState, StoredAsk, StoredClient } from './approval-store.ts';

const HOUR = 60 * 60 * 1000;
/* A computer that wants to connect, and an ask (AP-2.4). */
export const OPEN_MS = 24 * HOUR;
/* AP-4.2. */
export const ANSWER_MS = 10 * 60 * 1000;
/* The id of an ask outlives the phone's own limit for its age, so a copy of an
   old ask finds its id taken for as long as the phone would look at it. */
export const ASK_ID_MS = 2 * OPEN_MS;
export const MAX_WAITING_CLIENTS = 5;
export const MAX_OPEN_ASKS = 20;
/* Of all open asks together: the phone loads them in one answer. */
export const MAX_OPEN_TEXT = 8_000_000;

type Dependencies = { readonly database: D1Database; readonly now: () => number };

type AskRow = { readonly answer: string; readonly createdAt: number; readonly answeredAt: number; readonly closedAt: number };

const IS_CONNECTED = 'EXISTS (SELECT 1 FROM vault_clients WHERE vault_id = ?1 AND client_id = ?2 AND connected_at > 0)';
const IS_OPEN = 'answered_at = 0 AND closed_at = 0';

export const createApprovalStore = ({ database, now }: Dependencies): ApprovalStore => {
  const change = async (...statements: readonly D1PreparedStatement[]): Promise<boolean> =>
    (await database.batch(statements)).at(-1)?.meta.changes === 1;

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
    addClient: async (vaultId, { clientId, label, publicKey }) => {
      const added = await change(
        database
          .prepare(
            `INSERT INTO vault_clients (vault_id, client_id, label, public_key, created_at)
             SELECT ?1, ?2, ?3, ?4, ?5
             WHERE (SELECT COUNT(*) FROM vault_clients WHERE vault_id = ?1 AND connected_at = 0 AND created_at > ?6) < ?7
             ON CONFLICT DO NOTHING`,
          )
          .bind(vaultId, clientId, label, publicKey, now(), now() - OPEN_MS, MAX_WAITING_CLIENTS),
      );
      if (added) {
        return 'ok';
      }
      const known = database.prepare('SELECT 1 FROM vault_clients WHERE vault_id = ?1 AND client_id = ?2').bind(vaultId, clientId);
      return (await exists(known)) ? 'taken' : 'full';
    },

    listClients: async (vaultId) =>
      (
        await database
          .prepare(
            `SELECT client_id AS clientId, label, public_key AS publicKey, created_at AS createdAt, connected_at AS connectedAt
             FROM vault_clients WHERE vault_id = ?1 AND (connected_at > 0 OR created_at > ?2) ORDER BY created_at, client_id`,
          )
          .bind(vaultId, now() - OPEN_MS)
          .all<StoredClient>()
      ).results,

    findLink: async (vaultId, clientId) =>
      (
        await database
          .prepare(
            `SELECT wrapped_link AS wrapped FROM vault_clients
             WHERE vault_id = ?1 AND client_id = ?2 AND (connected_at > 0 OR created_at > ?3)`,
          )
          .bind(vaultId, clientId, now() - OPEN_MS)
          .first<{ readonly wrapped: string }>()
      )?.wrapped,

    connect: (vaultId, clientId, wrapped) =>
      change(
        database
          .prepare(
            `UPDATE vault_clients SET wrapped_link = ?3, connected_at = ?4
             WHERE vault_id = ?1 AND client_id = ?2 AND connected_at = 0 AND created_at > ?5`,
          )
          .bind(vaultId, clientId, wrapped, now(), now() - OPEN_MS),
      ),

    removeClient: (vaultId, clientId) =>
      change(
        database.prepare('DELETE FROM vault_asks WHERE vault_id = ?1 AND client_id = ?2').bind(vaultId, clientId),
        database.prepare('DELETE FROM vault_clients WHERE vault_id = ?1 AND client_id = ?2').bind(vaultId, clientId),
      ),

    addAsk: async (vaultId, { requestId, clientId, ask }) => {
      const added = await change(
        database
          .prepare(
            `INSERT INTO vault_asks (vault_id, client_id, request_id, ask, created_at)
             SELECT ?1, ?2, ?3, ?4, ?5 WHERE ${IS_CONNECTED}
             AND (SELECT COUNT(*) < ?7 AND COALESCE(SUM(LENGTH(ask)), 0) + LENGTH(?4) <= ?8 FROM vault_asks
                  WHERE vault_id = ?1 AND ${IS_OPEN} AND created_at > ?6)
             ON CONFLICT DO NOTHING`,
          )
          .bind(vaultId, clientId, requestId, ask, now(), now() - OPEN_MS, MAX_OPEN_ASKS, MAX_OPEN_TEXT),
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
            `SELECT request_id AS requestId, client_id AS clientId, ask, created_at AS createdAt FROM vault_asks
             WHERE vault_id = ?1 AND ${IS_OPEN} AND created_at > ?2 ORDER BY created_at, request_id`,
          )
          .bind(vaultId, now() - OPEN_MS)
          .all<StoredAsk>()
      ).results,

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
    answer: (vaultId, requestId, answer) =>
      change(
        database
          .prepare(
            `UPDATE vault_asks SET answer = ?3, answered_at = ?4, ask = ''
             WHERE vault_id = ?1 AND request_id = ?2 AND ${IS_OPEN} AND created_at > ?5`,
          )
          .bind(vaultId, requestId, answer, now(), now() - OPEN_MS),
      ),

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
        database.prepare('DELETE FROM vault_clients WHERE connected_at = 0 AND created_at <= ?1').bind(now() - OPEN_MS),
      ]);
    },
  };
};
