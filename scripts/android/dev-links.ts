/* What the identity provider says about a request for a member's link, for the `local` build: made-up people, and a page
   that "makes" the link on a press. `?look=` of the ask chooses what is known: new, made, over, twin, gone. */
type Wish = Readonly<Record<string, unknown>>;

const DAY = 86_400;
const secondsNow = (): number => Math.floor(Date.now() / 1000);
const PATH = /^\/(?:v1\/app\/link-requests\/|link-request$)(.*)$/;

export const createDevLinks = () => {
  const wishes = new Map<string, Wish>();

  const looks: Readonly<Record<string, () => Wish | undefined>> = {
    new: () => ({}),
    made: () => ({ made: { at: secondsNow() - 600, state: 'open' } }),
    over: () => ({ canMake: false, made: { at: secondsNow() - 600, state: 'used' } }),
    twin: () => ({ twin: { joinedAt: secondsNow() - 90 * DAY, email: 'a•••@example.test' } }),
    gone: () => undefined,
  };

  /* Called with the ask of the computer. */
  const leave = (request: string, look: string): void => {
    const known = looks[look]?.();
    if (known !== undefined) {
      wishes.set(request, { computer: 'Laptop', member: 'Anna', app: 'Home library', days: 7, expiresAt: secondsNow() + DAY, canMake: true, ...known });
    }
  };

  const make = (request: string): Response => {
    const wish = wishes.get(request);
    if (wish !== undefined) {
      wishes.set(request, { ...wish, made: { at: secondsNow(), state: 'open' } });
    }
    return new Response('<h1>Made. Close this page.</h1>', { headers: { 'content-type': 'text/html' } });
  };

  const page = (request: string): Response =>
    new Response(`<meta name="viewport" content="width=device-width"><h1>Stand-in for the provider</h1><form method="post"><button>Make the link of ${encodeURIComponent(request)}</button></form>`, {
      headers: { 'content-type': 'text/html' },
    });

  const handle = (request: Request): Response | undefined => {
    const url = new URL(request.url);
    if (!PATH.test(url.pathname)) {
      return undefined;
    }
    if (url.pathname === '/link-request') {
      const id = url.searchParams.get('r') ?? '';
      return request.method === 'POST' ? make(id) : page(id);
    }
    const wish = wishes.get(PATH.exec(url.pathname)?.[1] ?? '');
    return wish === undefined ? Response.json({ code: 'request_not_found' }, { status: 404 }) : Response.json(wish);
  };

  return { leave, handle };
};
