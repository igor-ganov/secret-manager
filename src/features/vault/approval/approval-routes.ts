import { errorResponse, jsonResponse, noContent, notFound } from '../../http-api/json-response.ts';
import { VAULT_API_PATH, withBody, type VaultRoute } from '../api/vault-route.ts';
import type { PushStore } from '../push/push-store.ts';
import { answerRequest, askRequest, connectRequest, linkRequest, pushRequest } from './approval-requests.ts';
import type { ApprovalStore } from './approval-store.ts';

/* "There is something to answer", and nothing else. Never fails. */
export type NotifyOwner = (vaultId: string) => Promise<void>;

type Dependencies = {
  readonly store: ApprovalStore;
  readonly push: PushStore;
  /* The server's public key for notifications; absent when there are none. */
  readonly pushKey?: string | undefined;
  readonly notifyOwner: NotifyOwner;
};

const FULL = 'Too many are waiting already. Answer or withdraw some first.';
const ID_USED = 'This id was used already.';
const NO_CLIENT = 'There is no such computer.';

/* Everything here is reached with the sign-in alone, so nothing here answers
   for the owner: a link and an answer are only taken from the phone, sealed. */
export const createApprovalRoutes = ({ store, push, pushKey, notifyOwner }: Dependencies): readonly VaultRoute[] => {
  const clients = `${VAULT_API_PATH}/clients`;
  const asks = `${VAULT_API_PATH}/asks`;
  const addresses = `${VAULT_API_PATH}/push`;
  return [
    {
      method: 'POST',
      pattern: clients,
      handle: ({ vaultId }, request, _params, background) =>
        withBody(request, connectRequest, async (client) => {
          const outcome = await store.addClient(vaultId, client);
          if (outcome !== 'ok') {
            return outcome === 'taken' ? errorResponse(409, ID_USED) : errorResponse(429, FULL);
          }
          background(notifyOwner(vaultId));
          return jsonResponse({ vaultId }, 201);
        }),
    },
    {
      method: 'GET',
      pattern: clients,
      handle: async ({ vaultId }) => jsonResponse({ clients: await store.listClients(vaultId) }),
    },
    {
      method: 'GET',
      pattern: `${clients}/:clientId`,
      handle: async ({ vaultId }, _request, params) => {
        const wrapped = await store.findLink(vaultId, params['clientId'] ?? '');
        return wrapped === undefined ? notFound(NO_CLIENT) : jsonResponse({ vaultId, wrapped });
      },
    },
    {
      method: 'PUT',
      pattern: `${clients}/:clientId/link`,
      handle: ({ vaultId }, request, params) =>
        withBody(request, linkRequest, async ({ wrapped }) =>
          (await store.connect(vaultId, params['clientId'] ?? '', wrapped))
            ? noContent()
            : errorResponse(409, 'This computer does not wait any more.'),
        ),
    },
    {
      method: 'DELETE',
      pattern: `${clients}/:clientId`,
      handle: async ({ vaultId }, _request, params) =>
        (await store.removeClient(vaultId, params['clientId'] ?? '')) ? noContent() : notFound(NO_CLIENT),
    },
    {
      method: 'POST',
      pattern: asks,
      handle: ({ vaultId }, request, _params, background) =>
        withBody(request, askRequest, async (ask) => {
          switch (await store.addAsk(vaultId, ask)) {
            case 'ok':
              background(notifyOwner(vaultId));
              return noContent();
            case 'not-connected':
              return notFound('This computer is not connected.');
            case 'taken':
              return errorResponse(409, ID_USED);
            case 'full':
              return errorResponse(429, FULL);
          }
        }),
    },
    {
      method: 'GET',
      pattern: asks,
      handle: async ({ vaultId }) => jsonResponse({ asks: await store.listOpenAsks(vaultId) }),
    },
    {
      method: 'GET',
      pattern: `${asks}/:requestId`,
      handle: async ({ vaultId }, _request, params) => {
        const state = await store.findAsk(vaultId, params['requestId'] ?? '');
        return state === undefined ? notFound('There is no such request.') : jsonResponse(state);
      },
    },
    {
      method: 'PUT',
      pattern: `${asks}/:requestId/answer`,
      handle: ({ vaultId }, request, params) =>
        withBody(request, answerRequest, async ({ answer }) =>
          (await store.answer(vaultId, params['requestId'] ?? '', answer))
            ? noContent()
            : errorResponse(409, 'This request is not open any more.'),
        ),
    },
    {
      method: 'DELETE',
      pattern: `${asks}/:requestId`,
      handle: async ({ vaultId }, _request, params) => {
        await store.closeAsk(vaultId, params['requestId'] ?? '');
        return noContent();
      },
    },
    {
      method: 'GET',
      pattern: addresses,
      handle: async () => jsonResponse(pushKey === undefined ? {} : { publicKey: pushKey }),
    },
    {
      method: 'PUT',
      pattern: addresses,
      handle: ({ vaultId }, request) =>
        withBody(request, pushRequest, async (address) =>
          (await push.save(vaultId, address)) ? noContent() : errorResponse(429, 'Too many phones have an address already.'),
        ),
    },
    {
      method: 'DELETE',
      pattern: `${addresses}/:pushId`,
      handle: async ({ vaultId }, _request, params) => {
        await push.remove(vaultId, params['pushId'] ?? '');
        return noContent();
      },
    },
  ];
};
