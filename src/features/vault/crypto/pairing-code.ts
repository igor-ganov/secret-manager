import { fromBase64url, randomBase64url, toBase64url } from '../../crypto/base64url.ts';

const SECRET_BYTES = 32;
/* v1.<vault>.<key row>.<secret>.<revision>; base64url has no dots. */
const SHOWN = /^https:\/\/[^/#?\s]+\/pair#v1\.([\w-]+)\.([\w-]+)\.([\w-]{43})\.(\d{1,15})$/;

/* Shown by a device that is already connected, scanned by a new one. */
export type PairingCode = {
  readonly vaultId: string;
  /* The row with the vault key wrapped by `secret`. */
  readonly pairId: string;
  readonly secret: Uint8Array<ArrayBuffer>;
  /* A new device cannot notice a rollback by itself (design §2). */
  readonly revision: number;
};

export const createPairingCode = (vaultId: string, revision: number): PairingCode => ({
  vaultId,
  pairId: randomBase64url(12),
  secret: crypto.getRandomValues(new Uint8Array(SECRET_BYTES)),
  revision,
});

/* The secret stands behind `#`: opened by mistake in a browser, it stays there. */
export const formatPairingCode = (site: string, { vaultId, pairId, secret, revision }: PairingCode): string =>
  `${site}/pair#v1.${vaultId}.${pairId}.${toBase64url(secret)}.${revision}`;

export const parsePairingCode = (text: string): PairingCode | undefined => {
  const [, vaultId, pairId, secret, revision] = SHOWN.exec(text.trim()) ?? [];
  return vaultId === undefined || pairId === undefined || secret === undefined || revision === undefined
    ? undefined
    : { vaultId, pairId, secret: fromBase64url(secret), revision: Number(revision) };
};
