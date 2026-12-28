import { CONNECT_PATH } from '../crypto/connect-link.ts';

export const APP_CLAIM_PATH = '/.well-known/assetlinks.json';

/* The certificate that signs the released application; it is public. */
const RELEASE_CERTIFICATE = 'BB:0C:B2:0A:E6:DF:2E:AD:B4:33:17:1A:A7:F8:27:B2:58:5C:2F:4F:F2:E3:EB:D8:13:D3:D2:01:D9:C4:C9:8A';

/* Tells Android that links to this site belong to the application. */
const CLAIM = [
  {
    relation: ['delegate_permission/common.handle_all_urls'],
    target: { namespace: 'android_app', package_name: 'com.undeadliner.secret', sha256_cert_fingerprints: [RELEASE_CERTIFICATE] },
  },
];

/* No script, no style and nothing loaded: the address holds a secret behind
   `#`, and nothing here may read it. */
const PAGE = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>Connect a computer</title>
</head>
<body>
<main>
<h1>Connect a computer</h1>
<p>This link belongs in the Secret application on the phone of the owner, not in a browser.</p>
<p>Do not confirm this computer. Run <code>secret vault connect --cancel</code> on it, connect it again, and scan the new code inside the application.</p>
</main>
</body>
</html>
`;

const connectPage = (): Response =>
  new Response(PAGE, {
    headers: {
      'content-type': 'text/html; charset=utf-8',
      'content-security-policy': "default-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
      'referrer-policy': 'no-referrer',
      'x-content-type-options': 'nosniff',
      'x-robots-tag': 'noindex, nofollow',
      'cache-control': 'no-store',
    },
  });

export const connectPages: ReadonlyMap<string, () => Response> = new Map([
  [CONNECT_PATH, connectPage],
  [APP_CLAIM_PATH, () => Response.json(CLAIM)],
]);
