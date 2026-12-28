import { describe, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { createSqliteD1 } from '../cloudflare/create-sqlite-d1.ts';
import { randomBase64url, toBase64url } from '../crypto/base64url.ts';
import { OPEN_MS } from './approval/approval-messages.ts';
import { createApprovalStore } from './approval/create-approval-store.ts';
import { createPushStore, QUIET_MS } from './push/create-push-store.ts';
import { createDeviceKeyPair, exportDevicePublicKey } from './crypto/device-wrapping.ts';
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

  /* Two asks at once, the second one held back, and no computer that waits. */
  const heldBack = async () => {
    const { DB } = await build();
    const clock = { time: 1_000_000 };
    const now = () => clock.time;
    const pair = await crypto.subtle.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
    const VAPID_PRIVATE_KEY = JSON.stringify(await crypto.subtle.exportKey('jwk', pair.privateKey));
    const sent: string[] = [];
    const vault = createWorkerVault({ DB, ...SSO, VAPID_PRIVATE_KEY }, now, async (url) => { sent.push(url); return new Response(undefined, { status: 201 }); });
    const [approvals, push] = [createApprovalStore({ database: DB, now }), createPushStore({ database: DB, now })];
    const p256dh = toBase64url(await exportDevicePublicKey(await createDeviceKeyPair()));
    await push.save('v1', { pushId: 'p', endpoint: 'https://fcm.googleapis.com/fcm/send/x', p256dh, auth: randomBase64url(16) });
    await approvals.addClient('v1', { clientId: 'c1', label: 'laptop', publicKey: 'cHVi', commit: 'Y29tbWl0' });
    await approvals.meet('v1', 'c1', { phoneKey: 'cGhvbmU', phoneNonce: 'bnA' });
    await approvals.reveal('v1', 'c1', 'bmM');
    await approvals.connect('v1', 'c1', 'link');
    await approvals.addAsk('v1', { requestId: 'r1', clientId: 'c1', ask: 'sealed' });
    expect([await push.mayTell('v1'), await push.mayTell('v1')]).toEqual([true, false]);
    return { vault, sent, clock, approvals };
  };

  test('the scheduled job sends a notification that was held back, once', async () => {
    const { vault, sent, clock } = await heldBack();
    await vault?.sweep();
    expect(sent).toHaveLength(0);
    clock.time += QUIET_MS;
    await vault?.sweep();
    expect(sent).toHaveLength(1);
    clock.time += QUIET_MS;
    await vault?.sweep();
    expect(sent).toHaveLength(1);
  });

  test('but not when everything was answered, taken back or has ended', async () => {
    const answered = await heldBack();
    await answered.approvals.answer('v1', 'r1', 'answer');
    const closed = await heldBack();
    await closed.approvals.closeAsk('v1', 'r1');
    const ended = await heldBack();
    ended.clock.time += OPEN_MS;
    for (const { vault, sent, clock } of [answered, closed, ended]) {
      clock.time += QUIET_MS;
      await vault?.sweep();
      expect(sent).toHaveLength(0);
    }
  });
});
