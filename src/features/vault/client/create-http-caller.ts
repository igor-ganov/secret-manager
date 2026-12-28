type Dependencies = {
  readonly url: string;
  readonly accessToken: () => Promise<string>;
  readonly fetch: (url: string, init: RequestInit) => Promise<Response>;
  /* Without it a request may hang on a connection that a sleeping computer lost. */
  readonly timeoutMs?: number;
};

export class VaultHttpError extends Error {
  readonly status: number;
  constructor(status: number) {
    super(`The vault server answered ${status}.`);
    this.name = 'VaultHttpError';
    this.status = status;
  }
}

/* The statuses a caller handles are answers; any other one is an error. */
export const createHttpCaller =
  ({ url, accessToken, fetch, timeoutMs }: Dependencies) =>
  async (method: string, path: string, expected: readonly number[], body?: unknown): Promise<Response> => {
    const response = await fetch(`${url}${path}`, {
      method,
      headers: { authorization: `Bearer ${await accessToken()}`, 'content-type': 'application/json' },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
      ...(timeoutMs === undefined ? {} : { signal: AbortSignal.timeout(timeoutMs) }),
    });
    if (!expected.includes(response.status)) {
      throw new VaultHttpError(response.status);
    }
    return response;
  };

export type HttpCallerOptions = Dependencies;
