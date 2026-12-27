export type SignInListener = {
  readonly port: number;
  /* The query the browser came back with. */
  readonly answer: Promise<URLSearchParams>;
  readonly close: () => void;
};

const PAGE = `<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Vault</title></head>
<body><main><h1>Back to the console</h1><p>You can close this window.</p></main></body></html>`;

/* Listens on this computer only, on a random port, for one sign-in. */
export const createSignInListener = (): SignInListener => {
  const { promise, resolve } = Promise.withResolvers<URLSearchParams>();
  const server = Bun.serve({
    hostname: '127.0.0.1',
    port: 0,
    fetch: (request) => {
      const { pathname, searchParams } = new URL(request.url);
      if (pathname !== '/callback' || !searchParams.has('state')) {
        return new Response('Not found', { status: 404 });
      }
      resolve(searchParams);
      return new Response(PAGE, { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' } });
    },
  });
  return { port: server.port ?? 0, answer: promise, close: () => void server.stop() };
};
