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
import { commitTo, CONNECT_NONCE_BYTES, connectCodeOf, shownCode, transcriptOf } from '../../features/vault/crypto/connect-code.ts';
import { createDeviceKeyPair, exportDevicePublicKey } from '../../features/vault/crypto/device-wrapping.ts';
import { deriveLinkKey } from '../../features/vault/crypto/link-key.ts';
import { deriveTerminalKey } from '../../features/vault/crypto/terminal-key.ts';
import { wrapMetLink } from '../../features/vault/crypto/met-link.ts';

const client = z.object({
  clientId: z.string(), label: z.string(), publicKey: z.string(), commit: z.string(), phoneKey: z.string(), phoneNonce: z.string(), nonce: z.string(),
  createdAt: z.number(), seenAt: z.number(), connectedAt: z.number(),
});
const clients = z.object({ now: z.number(), clients: z.array(client) });
const asks = z.object({ asks: z.array(z.object({ requestId: z.string(), clientId: z.string(), ask: z.string(), kind: z.literal('terminal').optional() })) });

export type OpenRequest = { readonly requestId: string; readonly clientId: string; readonly sealed: string; readonly kind?: 'terminal' | undefined; readonly ask: Ask };

type SignInAsk = Extract<Ask, { action: 'sign-in' }>;

type Options = {
  readonly url: string;
  readonly accessToken: () => Promise<string>;
  /* The owner at the identity provider: a one-time code for this challenge and these services. */
  readonly signIn?: (ask: SignInAsk) => Promise<string>;
};

/* The owner's phone for tests: the vault key and the same HTTP API, without a
   screen. Every call of `connectStep`, `confirm` and `answer…` stands for a finger. */
export const createScriptedPhone = async ({ url, accessToken, signIn = async ({ codeChallenge }) => `code for ${codeChallenge}` }: Options) => {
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

  const keyFor = async ({ clientId, kind }: Pick<OpenRequest, 'clientId' | 'kind'>): Promise<CryptoKey> =>
    kind === 'terminal' ? deriveTerminalKey(await linkKeyOf(clientId)) : linkKeyOf(clientId);

  /* Each key opens its own kind only, and the text must be of that kind. */
  const read = async (request: Pick<OpenRequest, 'requestId' | 'clientId' | 'sealed' | 'kind'>): Promise<Ask | undefined> => {
    const { requestId, clientId, sealed, kind } = request;
    const opened = await openAsk(await keyFor(request), { vaultId, clientId, requestId }, fromBase64url(sealed));
    const ask = opened === undefined ? undefined : decodeAsk(opened);
    return (ask?.action === 'terminal') === (kind === 'terminal') ? ask : undefined;
  };

  /* Every open ask, also one that does not open (`ask: undefined`). */
  const openRequests = async () => {
    const found = asks.parse(await (await call('GET', '/asks', [200])).json()).asks;
    return Promise.all(
      found.map(async ({ requestId, clientId, ask: sealed, kind }) => {
        const request = { requestId, clientId, sealed, kind };
        return { ...request, ask: await read(request) };
      }),
    );
  };

  const sealFor = async ({ requestId, clientId, sealed, kind }: Pick<OpenRequest, 'requestId' | 'clientId' | 'sealed' | 'kind'>, answer: Answer): Promise<string> =>
    toBase64url(await sealAnswer(await keyFor({ clientId, kind }), { vaultId, clientId, requestId }, fromBase64url(sealed), encodeAnswer(answer)));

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
      case 'sign-in':
        return { kind: 'signed-in', code: await signIn(ask) };
      case 'member-link':
        return { kind: 'link-made' };
      case 'terminal':
        return { kind: 'terminal', account: 'account-1', device: 'device-2', key: 'd'.repeat(64) };
    }
  };

  /* What the owner sees is the row as it was when the request was opened. */
  const openComputer = async (clientId: string) => {
    const pair = await createDeviceKeyPair();
    const meeting = { phoneKey: toBase64url(await exportDevicePublicKey(pair)), phoneNonce: randomBase64url(CONNECT_NONCE_BYTES) };
    const { label, publicKey, commit } = (await listClients()).find((one) => one.clientId === clientId) ?? { label: '', publicKey: '', commit: '' };
    const { status } = await call('PUT', `/clients/${clientId}/meeting`, [204, 409], meeting);
    const claim = { clientId, label, publicKey };
    const agreed = async () => {
      const nonce = (await listClients()).find((one) => one.clientId === clientId)?.nonce ?? '';
      if (nonce === '') {
        return undefined;
      }
      return (await commitTo(claim, nonce)) === commit ? transcriptOf({ vaultId, ...claim, ...meeting, nonce }) : 'wrong';
    };
    return {
      state: status === 204 ? ('met' as const) : ('too late' as const),
      meeting,
      code: async (): Promise<string | undefined> => {
        const transcript = await agreed();
        return typeof transcript === 'object' ? shownCode(connectCodeOf(transcript)) : transcript;
      },
      confirm: async (): Promise<'connected' | 'too late' | 'no code'> => {
        const transcript = await agreed();
        if (typeof transcript !== 'object') {
          return 'no code';
        }
        const linkKey = await deriveLinkKey(rawKey, { vaultId, clientId, label });
        const wrapped = await wrapMetLink({ vaultId, clientId, transcript }, pair, fromBase64url(publicKey), linkKey);
        const put = await call('PUT', `/clients/${clientId}/link`, [204, 409], { wrapped: toBase64url(wrapped ?? new Uint8Array()) });
        return put.status === 204 ? 'connected' : 'too late';
      },
    };
  };
  let screen: ({ readonly clientId: string } & Awaited<ReturnType<typeof openComputer>>) | undefined;

  return {
    vaultId,
    rawKey,
    entries,
    put,
    openRequests,
    read,
    call,
    sealFor,
    send,

    createVault: () =>
      vault.create([
        { keyId: randomBase64url(12), kind: 'recovery', label: 'paper', wrapped: 'cGFwZXI' },
        { keyId: 'phone', kind: 'device', label: 'My phone', wrapped: 'cGhvbmU' },
      ]),

    waitingComputers: async () => (await listClients()).filter(({ connectedAt }) => connectedAt === 0),

    openComputer,

    /* The screen of one request: opens it, looks for the code, and confirms when `isSame` says so. One step for each call. */
    connectStep: async (isSame: (code: string) => boolean): Promise<string> => {
      const [first] = (await listClients()).filter(({ connectedAt }) => connectedAt === 0);
      if (first === undefined) {
        return 'nobody waits';
      }
      if (screen?.clientId !== first.clientId) {
        screen = { clientId: first.clientId, ...(await openComputer(first.clientId)) };
        return screen.state;
      }
      const code = await screen.code();
      return code !== undefined && code !== 'wrong' && isSame(code) ? screen.confirm() : (code ?? 'no code yet');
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
