import { errorResponse, forbidden, jsonResponse, noContent, notFound, unauthorized } from '../../http-api/json-response.ts';
import { matchPath } from '../../http-api/match-path.ts';
import type { Background } from '../../one-time-links/create-link-request-handler.ts';
import type { VaultAccess } from '../access/vault-access.ts';
import type { VaultStore } from '../store/vault-store.ts';
import { addKeyRequest, commitRequest, createVaultRequest } from './vault-requests.ts';
import { VAULT_API_PATH, withBody, type VaultRoute } from './vault-route.ts';

const STALE = 'The vault has changed since; load it again.';

type Dependencies = {
  readonly store: VaultStore;
  readonly access: VaultAccess;
  /* Routes of other parts of the vault, behind the same access. */
  readonly more?: readonly VaultRoute[];
};

const routesOf = (store: VaultStore): readonly VaultRoute[] => [
  {
    method: 'GET',
    pattern: VAULT_API_PATH,
    handle: async ({ vaultId, revision, manifest }) => {
      const [keys, entries] = await Promise.all([store.listKeys(vaultId), store.listCurrent(vaultId)]);
      return jsonResponse({ vaultId, revision, manifest, keys, entries });
    },
  },
  {
    method: 'POST',
    pattern: `${VAULT_API_PATH}/commits`,
    handle: ({ vaultId }, request) =>
      withBody(request, commitRequest, async (commit) =>
        (await store.commit(vaultId, commit)) ? noContent() : errorResponse(409, STALE),
      ),
  },
  {
    method: 'GET',
    pattern: `${VAULT_API_PATH}/entries/:entryId/history`,
    handle: async ({ vaultId }, _request, params) =>
      jsonResponse({ versions: await store.history(vaultId, params['entryId'] ?? '') }),
  },
  {
    method: 'POST',
    pattern: `${VAULT_API_PATH}/keys`,
    handle: ({ vaultId }, request) =>
      withBody(request, addKeyRequest, async (key) =>
        (await store.addKey(vaultId, key)) ? noContent() : errorResponse(409, 'There is a key with this id already.'),
      ),
  },
  {
    method: 'DELETE',
    pattern: `${VAULT_API_PATH}/keys/:keyId`,
    handle: async ({ vaultId }, _request, params) =>
      (await store.removeKey(vaultId, params['keyId'] ?? ''))
        ? noContent()
        : errorResponse(409, 'No such key, or it has to stay.'),
  },
];

export const createVaultApi = ({ store, access, more = [] }: Dependencies) => {
  const routes = [...routesOf(store), ...more];

  const serve = async (subject: string, request: Request, background: Background): Promise<Response> => {
    const { pathname } = new URL(request.url);
    if (request.method === 'POST' && pathname === VAULT_API_PATH) {
      return withBody(request, createVaultRequest, async (vault) =>
        (await store.create({ ...vault, subject })) ? jsonResponse({}, 201) : errorResponse(409, 'There is a vault already.'),
      );
    }
    const vault = await store.find(subject);
    if (vault === undefined) {
      return notFound('There is no vault yet.');
    }
    const [match] = routes.flatMap((route) => {
      const params = route.method === request.method ? matchPath(route.pattern, pathname) : undefined;
      return params === undefined ? [] : [{ route, params }];
    });
    return match === undefined ? notFound() : match.route.handle(vault, request, match.params, background);
  };

  return async (request: Request, background: Background = () => undefined): Promise<Response> => {
    const decision = await access(request);
    switch (decision.kind) {
      case 'unauthenticated':
        return unauthorized();
      case 'forbidden':
        return forbidden('This vault is not for this account.');
      case 'unavailable':
        return errorResponse(503, 'Sign-in cannot be checked now, try again later.');
      case 'granted':
        return serve(decision.subject, request, background);
    }
  };
};
