import { fromBase64url, toBase64url } from '../../features/crypto/base64url.ts';
import type { RemoteVault } from '../../features/vault/client/vault-transport.ts';
import { wrapForDevice } from '../../features/vault/crypto/device-wrapping.ts';
import type { StoredKey } from '../../features/vault/store/vault-store.ts';
import { EXIT, failed, succeeded, type Outcome } from '../outcome.ts';
import type { VaultCommandContext } from './run-vault-command.ts';

type Asked = { readonly request: StoredKey; readonly fingerprint: string };

/* The device shows the same one, so that a request put in by the server can be told apart. */
export const fingerprintOf = async (publicKey: Uint8Array<ArrayBuffer>): Promise<string> => {
  const [a, b, c, d] = new Uint8Array(await crypto.subtle.digest('SHA-256', publicKey));
  const hex = [a, b, c, d].map((byte = 0) => byte.toString(16).padStart(2, '0')).join('').toUpperCase();
  return `${hex.slice(0, 4)} ${hex.slice(4)}`;
};

const bytesOf = (text: string): Uint8Array<ArrayBuffer> => {
  try {
    return fromBase64url(text);
  } catch {
    return new Uint8Array();
  }
};

export const requestsOf = ({ keys }: RemoteVault): Promise<readonly Asked[]> =>
  Promise.all(
    keys
      .filter(({ kind }) => kind === 'request')
      .map(async (request) => ({ request, fingerprint: await fingerprintOf(bytesOf(request.wrapped)) })),
  );

const NOBODY = 'No device with this fingerprint is waiting.';
const LOST = 'The device could not be connected. Open the application on it again and repeat.';

/* The answer takes the id of the request: the device looks for its own row. */
export const approveDevice = async (
  { transport, print }: Pick<VaultCommandContext, 'transport' | 'print'>,
  { vaultId, vaultKey, remote }: { readonly vaultId: string; readonly vaultKey: CryptoKey; readonly remote: RemoteVault },
  wanted: string,
): Promise<Outcome> => {
  const found = (await requestsOf(remote)).filter(({ fingerprint }) => fingerprint === wanted.toUpperCase());
  const [asked] = found;
  if (asked === undefined || found.length > 1) {
    return failed(NOBODY, EXIT.rejected);
  }
  const { keyId, label, wrapped } = asked.request;
  const answer = await wrapForDevice(vaultId, bytesOf(wrapped), vaultKey);
  if (answer === undefined || !(await transport.removeKey(keyId))) {
    return failed(LOST, EXIT.rejected);
  }
  if (!(await transport.addKey({ keyId, kind: 'device', label, wrapped: toBase64url(answer) }))) {
    return failed(LOST, EXIT.rejected);
  }
  print(`Connected: ${wanted.toUpperCase()}`);
  return succeeded;
};
