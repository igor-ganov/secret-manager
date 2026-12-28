import { z } from 'zod';
import { fromBase64url, randomBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import { decodeAsk, encodeAnswer, type Answer, type Ask } from '../../features/vault/approval/approval-messages.ts';
import { createHttpCaller } from '../../features/vault/client/create-http-caller.ts';
import { createHttpTransport } from '../../features/vault/client/create-http-transport.ts';
import { createVaultClient } from '../../features/vault/client/create-vault-client.ts';
import { createSeenRevision } from '../../features/vault/client/seen-revision.ts';
import type { VaultEntry } from '../../features/vault/client/vault-entry.ts';
import { openAsk, sealAnswer } from '../../features/vault/crypto/approval-sealing.ts';
import { createVaultKey } from '../../features/vault/crypto/create-vault-key.ts';
import { wrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import { fingerprintOf } from '../../features/vault/crypto/fingerprint.ts';
import { deriveLinkKey, linkCheckOf } from '../../features/vault/crypto/link-key.ts';

const clients = z.object({ clients: z.array(z.object({ clientId: z.string(), label: z.string(), publicKey: z.string(), connectedAt: z.number() })) });
const asks = z.object({ asks: z.array(z.object({ requestId: z.string(), clientId: z.string(), ask: z.string() })) });

export type OpenRequest = { readonly requestId: string; readonly clientId: string; readonly sealed: string; readonly ask: Ask };

type Options = { readonly url: string; readonly accessToken: () => Promise<string> };

/* The owner's phone for tests: the vault key and the same HTTP API, without a
   screen. Every call of `confirm…` and `answer…` stands for a finger. */
export const createScriptedPhone = async ({ url, accessToken }: Options) => {
  const vaultKey = await createVaultKey();
  const rawKey = new Uint8Array(await crypto.subtle.exportKey('raw', vaultKey));
  const vaultId = randomBase64url(18);
  const server = { url, accessToken, fetch: (address: string, init: RequestInit) => fetch(address, init) };
  const call = createHttpCaller(server);
  const vault = createVaultClient({ transport: createHttpTransport(server), vaultKey, vaultId, seen: createSeenRevision() });

  const listClients = async () => clients.parse(await (await call('GET', '/clients', [200])).json()).clients;

  const linkKeyOf = async (clientId: string): Promise<CryptoKey> => {
    const label = (await listClients()).find((client) => client.clientId === clientId)?.label ?? '';
    return deriveLinkKey(rawKey, { vaultId, clientId, label });
  };

  const entries = async (): Promise<readonly VaultEntry[]> => {
    const view = await vault.open();
    return view.kind === 'ok' ? view.entries.map(({ entry }) => entry) : [];
  };

  const put = (entry: VaultEntry) =>
    vault.update((known) => {
      const existing = known.find((one) => one.entry.name === entry.name);
      const { description, group } = entry;
      const kept = existing && { ...existing.entry, ...entry, kind: existing.entry.kind, description: description || existing.entry.description, group: group || existing.entry.group };
      return [{ kind: 'put', entryId: existing?.entryId ?? randomBase64url(12), entry: kept ?? entry }];
    });

  /* Every open ask, also one that does not open (`ask: undefined`). */
  const openRequests = async () => {
    const found = asks.parse(await (await call('GET', '/asks', [200])).json()).asks;
    return Promise.all(
      found.map(async ({ requestId, clientId, ask }) => {
        const opened = await openAsk(await linkKeyOf(clientId), { vaultId, clientId, requestId }, fromBase64url(ask));
        return { requestId, clientId, sealed: ask, ask: opened === undefined ? undefined : decodeAsk(opened) };
      }),
    );
  };

  const sealFor = async ({ requestId, clientId, sealed }: Pick<OpenRequest, 'requestId' | 'clientId' | 'sealed'>, answer: Answer): Promise<string> =>
    toBase64url(await sealAnswer(await linkKeyOf(clientId), { vaultId, clientId, requestId }, fromBase64url(sealed), encodeAnswer(answer)));

  const send = async (requestId: string, answer: string): Promise<number> =>
    (await call('PUT', `/asks/${requestId}/answer`, [204, 409], { answer })).status;

  /* What the owner grants: every name, or only the ones `allows` says yes to. */
  const answerTo = async (ask: Ask, allows: (name: string) => boolean): Promise<Answer> => {
    const known = await entries();
    switch (ask.action) {
      case 'read':
        return {
          kind: 'read',
          items: ask.names.map((asked) => {
            const entry = known.find(({ name }) => name === asked);
            return entry !== undefined && allows(asked) ? { asked, entry } : { asked, refused: true };
          }),
        };
      case 'list':
        return { kind: 'list', items: known.map(({ name, group, description, kind }) => ({ name, group, description, kind })) };
      case 'save':
        await put(ask.entry);
        return { kind: 'saved', name: ask.entry.name };
    }
  };

  return {
    vaultId,
    rawKey,
    entries,
    put,
    openRequests,
    call,
    sealFor,
    send,

    createVault: () =>
      vault.create([
        { keyId: randomBase64url(12), kind: 'recovery', label: 'paper', wrapped: 'cGFwZXI' },
        { keyId: 'phone', kind: 'device', label: 'My phone', wrapped: 'cGhvbmU' },
      ]),

    waitingComputers: async () =>
      Promise.all(
        (await listClients())
          .filter(({ connectedAt }) => connectedAt === 0)
          .map(async ({ clientId, label, publicKey }) => ({ clientId, label, fingerprint: await fingerprintOf(fromBase64url(publicKey)) })),
      ),

    /* The check codes the phone shows afterwards. */
    confirmComputers: async (): Promise<readonly string[]> => {
      const waiting = (await listClients()).filter(({ connectedAt }) => connectedAt === 0);
      return Promise.all(
        waiting.map(async ({ clientId, label, publicKey }) => {
          const linkKey = await deriveLinkKey(rawKey, { vaultId, clientId, label });
          const wrapped = await wrapForDevice(vaultId, fromBase64url(publicKey), linkKey, 'link');
          await call('PUT', `/clients/${clientId}/link`, [204], { wrapped: toBase64url(wrapped ?? new Uint8Array()) });
          return linkCheckOf(linkKey, { vaultId, clientId });
        }),
      );
    },

    disconnect: async (clientId: string) => void (await call('DELETE', `/clients/${clientId}`, [204])),
    computers: listClients,

    /* The requests it answered, as the owner saw them. */
    grant: async (allows: (name: string) => boolean = () => true): Promise<readonly Ask[]> => {
      const answered: Ask[] = [];
      for (const { ask, ...request } of await openRequests()) {
        if (ask !== undefined) {
          await send(request.requestId, await sealFor(request, await answerTo(ask, allows)));
          answered.push(ask);
        }
      }
      return answered;
    },

    refuse: async (): Promise<void> => {
      for (const request of await openRequests()) {
        await send(request.requestId, await sealFor(request, { kind: 'refused' }));
      }
    },
  };
};
