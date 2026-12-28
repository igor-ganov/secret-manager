import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../cloudflare/create-sqlite-d1.ts';
import { createWorkerVault } from './create-worker-vault.ts';

const build = async () => {
  const db = new Database(':memory:');
  db.exec(await Bun.file('schema.sql').text());
  return { DB: createSqliteD1(db) };
};
const SSO = { SSO_ISSUER: 'https://sso.test', VAULT_AUDIENCE: 'https://secret.test/api/vault', VAULT_OWNER_SUB: 'owner' };

describe('vault of the Worker', () => {
  test.each(['SSO_ISSUER', 'VAULT_AUDIENCE', 'VAULT_OWNER_SUB'])('is off while %s is missing or empty', async (name) => {
    const env = await build();
    expect(createWorkerVault({ ...env, ...SSO, [name]: '' }, Date.now)).toBeUndefined();
    expect(createWorkerVault({ ...env, ...SSO, [name]: undefined }, Date.now)).toBeUndefined();
  });

  test('is on with all three, and closed without a token', async () => {
    const vault = createWorkerVault({ ...(await build()), ...SSO }, Date.now);
    expect((await vault?.handle(new Request('https://secret.test/api/vault')))?.status).toBe(401);
    await vault?.sweep();
  });

  test('works without the key for notifications, and with an unusable one', async () => {
    for (const VAPID_PRIVATE_KEY of [undefined, '', 'x']) {
      const vault = createWorkerVault({ ...(await build()), ...SSO, VAPID_PRIVATE_KEY }, Date.now);
      expect((await vault?.handle(new Request('https://secret.test/api/vault/asks')))?.status).toBe(401);
    }
  });
});
