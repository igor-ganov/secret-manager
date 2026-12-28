import { API_PATH_PREFIX } from '../http-api/create-api-request-handler.ts';
import { LINK_PATH_PREFIX, type Background } from '../one-time-links/create-link-request-handler.ts';
import { VAULT_API_PATH } from '../vault/api/vault-route.ts';
import { connectPages } from '../vault/console/connect-page.ts';
import { CONSOLE_RETURN_PATH, consoleReturn } from '../vault/console/console-return.ts';

/* `background` carries work past the response (the Worker's waitUntil). */
export type RequestHandler = (request: Request, background?: Background) => Promise<Response>;

export type AppHandlers = {
  readonly api: RequestHandler;
  readonly links: RequestHandler;
  /* Absent until the SSO and the owner are configured. */
  readonly vault?: RequestHandler | undefined;
};

const isVaultPath = (pathname: string): boolean =>
  pathname === VAULT_API_PATH || pathname.startsWith(`${VAULT_API_PATH}/`);

const missing = async (): Promise<Response> => new Response('Not found', { status: 404 });

/* Path-prefix dispatch shared by the worker and the local server; static
   site files are served in front of this by the respective runtime. */
export const createAppRequestHandler =
  ({ api, links, vault = missing }: AppHandlers): RequestHandler =>
  async (request, background) => {
    const { pathname } = new URL(request.url);
    if (pathname === CONSOLE_RETURN_PATH) {
      return consoleReturn(request);
    }
    const page = connectPages.get(pathname);
    if (page !== undefined) {
      return page();
    }
    if (isVaultPath(pathname)) {
      return vault(request, background);
    }
    if (pathname.startsWith(API_PATH_PREFIX)) {
      return api(request);
    }
    if (pathname.startsWith(LINK_PATH_PREFIX)) {
      return links(request, background);
    }
    return missing();
  };
