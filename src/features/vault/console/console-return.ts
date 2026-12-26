export const CONSOLE_RETURN_PATH = '/auth/console';

/* `<port>.<state>`, a port a program may open without special rights. */
const STATE = /^([1-9]\d{3,4})\.[\w-]+$/;
const FORWARDED = ['code', 'error', 'state', 'iss'] as const;

const portOf = (state: string): number | undefined => {
  const port = Number(STATE.exec(state)?.[1]);
  return port >= 1024 && port <= 65535 ? port : undefined;
};

/* The SSO knows only https addresses, the console listens on this computer.
   This hands the answer over. The host is fixed, and the code is useless
   without the verifier, which never leaves the console. */
export const consoleReturn = (request: Request): Response => {
  const query = new URL(request.url).searchParams;
  const port = portOf(query.get('state') ?? '');
  if (port === undefined) {
    return new Response('This page only finishes a console sign-in.', { status: 400 });
  }
  const answer = new URLSearchParams(FORWARDED.flatMap((name) => query.getAll(name).slice(0, 1).map((value) => [name, value])));
  return new Response(undefined, {
    status: 302,
    headers: {
      location: `http://127.0.0.1:${port}/callback?${answer.toString()}`,
      'cache-control': 'no-store',
      'referrer-policy': 'no-referrer',
    },
  });
};
