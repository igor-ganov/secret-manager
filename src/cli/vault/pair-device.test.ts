import { expect, test } from 'bun:test';
import { randomBase64url, toBase64url, fromBase64url } from '../../features/crypto/base64url.ts';
import { createMemoryTransport } from '../../features/vault/client/create-memory-transport.ts';
import { openRemoteVault } from '../../features/vault/client/open-remote-vault.ts';
import { createDeviceKeyPair, exportDevicePublicKey, wrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import { unwrapVaultKey } from '../../features/vault/crypto/key-wrapping.ts';
import { parsePairingCode, type PairingCode } from '../../features/vault/crypto/pairing-code.ts';
import { parseRecoveryKey } from '../../features/vault/crypto/recovery-key.ts';
import { createMemoryKeychain } from './keychain.ts';
import { runVaultCommand, type VaultCommandContext } from './run-vault-command.ts';
import { holdingContext, withKeyFlag } from './test-context.ts';

const build = async (terminal = true) => {
  const transport = createMemoryTransport();
  const lines: string[] = [];
  const errors: string[] = [];
  const phone: { act: () => Promise<void> } = { act: async () => undefined };
  const waits: number[] = [];
  const context = (stdoutIsTerminal: boolean): VaultCommandContext => ({
    ...holdingContext, transport, site: 'https://secret.test', keychain, deviceLabel: 'console', stdoutIsTerminal,
    print: (text) => void lines.push(text), printError: (text) => void errors.push(text), writeOut: async () => undefined,
    ask: async () => lines.find((line) => parseRecoveryKey(line) !== undefined), askHidden: async () => 'v4lue',
    readStdin: async () => new Uint8Array(), readFile: async () => undefined, writeNewFile: async () => true,
    wait: async (ms) => { waits.push(ms); await phone.act(); },
  });
  const keychain = createMemoryKeychain();
  await runVaultCommand(context(true), withKeyFlag(['create']));
  await runVaultCommand(context(true), ['set', 'mail']);
  lines.length = 0;
  const shown = (): PairingCode | undefined => lines.flatMap((text) => text.split('\n')).map(parsePairingCode).find((code) => code !== undefined);
  return { transport, lines, phone, waits, shown, run: (...words: string[]) => runVaultCommand(context(terminal), withKeyFlag(words)) };
};

const rowsOf = async (transport: Awaited<ReturnType<typeof build>>['transport']) => (await transport.load())?.keys ?? [];

test('a phone that scans the code gets the key, and the code stops working (V-2.5)', async () => {
  const { transport, phone, lines, shown, run } = await build();
  phone.act = async () => {
    phone.act = async () => undefined;
    const code = shown();
    const remote = await transport.load();
    if (code === undefined || remote === undefined) {
      throw new Error('nothing to scan');
    }
    const row = remote.keys.find(({ keyId }) => keyId === code.pairId);
    expect(row?.kind).toBe('pairing');
    const vaultKey = await unwrapVaultKey({ kind: 'pairing', vaultId: code.vaultId, secret: code.secret }, fromBase64url(row?.wrapped ?? ''));
    if (vaultKey === undefined) {
      throw new Error('the code does not open the key');
    }
    const opened = await openRemoteVault(vaultKey, remote, code.vaultId, code.revision);
    expect(opened.kind === 'ok' && opened.entries.map(({ entry }) => entry.name)).toEqual(['mail']);
    const wrapped = await wrapForDevice(code.vaultId, await exportDevicePublicKey(await createDeviceKeyPair()), vaultKey);
    await transport.addKey({ keyId: randomBase64url(12), kind: 'device', label: 'My phone', wrapped: toBase64url(wrapped ?? new Uint8Array()) });
    await transport.removeKey(code.pairId);
  };
  expect(await run('pair')).toBe(0);
  expect(lines.at(-1)).toContain('My phone');
  expect((await rowsOf(transport)).map(({ label }) => label).sort()).toEqual(['My phone', 'console', 'paper']);
});

test('a code nobody scanned is withdrawn', async () => {
  const { transport, waits, run } = await build();
  expect(await run('pair')).not.toBe(0);
  expect(waits.reduce((sum, ms) => sum + ms, 0)).toBeGreaterThanOrEqual(5 * 60_000);
  expect(await rowsOf(transport)).toHaveLength(2);
});

test('a broken connection while waiting still withdraws the code', async () => {
  const { transport, phone, run } = await build();
  phone.act = () => Promise.reject(new Error('offline'));
  expect(await run('pair').catch(() => 'failed')).toBe('failed');
  expect(await rowsOf(transport)).toHaveLength(2);
});

test('the code is never shown where a program could record it', async () => {
  const { transport, shown, run } = await build(false);
  expect(await run('pair')).not.toBe(0);
  expect(shown()).toBeUndefined();
  expect(await rowsOf(transport)).toHaveLength(2);
});

test('devices lists who can open the vault', async () => {
  const { lines, run } = await build();
  expect(await run('devices')).toBe(0);
  expect(lines.map((line) => line.split('\t').slice(0, 2)).sort()).toEqual([['device', 'console'], ['recovery', 'paper']]);
});
