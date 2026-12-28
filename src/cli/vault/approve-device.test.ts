import { expect, test } from 'bun:test';
import { toBase64url, fromBase64url } from '../../features/crypto/base64url.ts';
import { createMemoryTransport } from '../../features/vault/client/create-memory-transport.ts';
import { openRemoteVault } from '../../features/vault/client/open-remote-vault.ts';
import { createDeviceKeyPair, exportDevicePublicKey, unwrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import { createMemoryKeychain } from './keychain.ts';
import { runVaultCommand, type VaultCommandContext } from './run-vault-command.ts';
import { holdingContext, withKeyFlag } from './test-context.ts';

const build = async () => {
  const transport = createMemoryTransport();
  const lines: string[] = [];
  const errors: string[] = [];
  const context: VaultCommandContext = {
    ...holdingContext, transport, site: 'https://secret.test', keychain: createMemoryKeychain(), deviceLabel: 'console', stdoutIsTerminal: false,
    print: (text) => void lines.push(text), printError: (text) => void errors.push(text), writeOut: async () => undefined,
    ask: async () => undefined, askHidden: async () => undefined, readStdin: async () => new TextEncoder().encode('v'),
    readFile: async () => undefined, writeNewFile: async () => true, wait: async () => undefined,
  };
  const run = (...words: string[]) => runVaultCommand(context, withKeyFlag(words));
  await run('create', '--recovery-on-phone');
  const phone = await createDeviceKeyPair();
  await transport.addKey({ keyId: 'phone', kind: 'request', label: 'My phone', wrapped: toBase64url(await exportDevicePublicKey(phone)) });
  lines.length = 0;
  return { transport, lines, phone, run };
};

test('a phone that asked is listed with its fingerprint and opens the vault once approved (V-2.5)', async () => {
  const { transport, lines, phone, run } = await build();
  expect(await run('approve')).toBe(0);
  const [fingerprint = '', label] = lines[0]?.split('\t') ?? [];
  expect(fingerprint).toMatch(/^([0-9A-F]{4} ){4}[0-9A-F]{4}$/);
  expect(label).toBe('My phone');
  expect((await transport.load())?.keys.find(({ keyId }) => keyId === 'phone')?.kind).toBe('request');
  expect(await run('approve', fingerprint)).toBe(0);
  const remote = await transport.load();
  const row = remote?.keys.find(({ keyId }) => keyId === 'phone');
  expect(row).toMatchObject({ kind: 'device', label: 'My phone' });
  const vaultKey = remote && row && (await unwrapForDevice(remote.vaultId, phone, fromBase64url(row.wrapped)));
  expect(remote && vaultKey && (await openRemoteVault(vaultKey, remote, remote.vaultId, 0)).kind).toBe('ok');
});

test('another fingerprint approves nobody, and a damaged request stays out', async () => {
  const { transport, run } = await build();
  expect(await run('approve', '0000 0000')).not.toBe(0);
  await transport.addKey({ keyId: 'bad', kind: 'request', label: 'bad', wrapped: 'dzE' });
  expect(await run('approve')).toBe(0);
  expect((await transport.load())?.keys.filter(({ kind }) => kind === 'device')).toHaveLength(1);
});
