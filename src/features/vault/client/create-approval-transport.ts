import { z } from 'zod';
import type { ApprovalTransport } from './approval-transport.ts';
import { createHttpCaller, type HttpCallerOptions } from './create-http-caller.ts';

const TIMEOUT_MS = 60_000;

const link = z.object({ vaultId: z.string(), phoneKey: z.string(), phoneNonce: z.string(), wrapped: z.string() });
const clients = z.object({
  clients: z.array(z.object({ clientId: z.string(), label: z.string(), connectedAt: z.number() })),
});
const askState = z.discriminatedUnion('state', [
  z.object({ state: z.literal('waiting') }),
  z.object({ state: z.literal('answered'), answer: z.string() }),
  z.object({ state: z.literal('ended') }),
]);

const pathOf = (list: string, id: string): string => `/${list}/${encodeURIComponent(id)}`;

export const createApprovalTransport = (options: HttpCallerOptions): ApprovalTransport => {
  const call = createHttpCaller({ timeoutMs: TIMEOUT_MS, ...options });
  return {
    requestLink: async (client) => {
      const { status } = await call('POST', '/clients', [201, 409, 422, 429], client);
      return status === 201 ? 'ok' : status === 409 ? 'taken' : status === 422 ? 'named' : 'full';
    },
    findLink: async (clientId) => {
      const response = await call('GET', pathOf('clients', clientId), [200, 404]);
      return response.status === 404 ? undefined : link.parse(await response.json());
    },
    reveal: async (clientId, nonce) => {
      await call('PUT', `${pathOf('clients', clientId)}/nonce`, [204, 409], { nonce });
    },
    removeClient: async (clientId) => {
      await call('DELETE', pathOf('clients', clientId), [204, 404]);
    },
    listClients: async () => clients.parse(await (await call('GET', '/clients', [200])).json()).clients,
    sendAsk: async (ask) => {
      const { status } = await call('POST', '/asks', [204, 404, 409, 429], ask);
      return status === 204 ? 'ok' : status === 404 ? 'not-connected' : status === 409 ? 'taken' : 'full';
    },
    findAsk: async (requestId) => {
      const response = await call('GET', pathOf('asks', requestId), [200, 404]);
      return response.status === 404 ? undefined : askState.parse(await response.json());
    },
    closeAsk: async (requestId) => {
      await call('DELETE', pathOf('asks', requestId), [204, 404]);
    },
  };
};
