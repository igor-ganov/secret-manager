# Vault — design

Covers stage 1 of [requirements.md](requirements.md) in full (V-1 … V-6) and fixes what later stages build on.

## 1. Shape

One domain module, `src/features/vault/`, with no knowledge of Cloudflare, the SSO or a particular company:

| Part | What it does | Runs where |
| --- | --- | --- |
| `vault/crypto` | keys, wrapping, sealing and opening entries (WebCrypto only) | clients |
| `vault/client` | list, search, save, history, sync, rollback check | clients |
| `vault/store` | port: opaque rows by vault, entry and version | server |
| `vault/access` | port: request → subject, or a refusal | server |

The personal Worker supplies D1 and the SSO verifier; a company installation supplies its own storage and its own
sign-in (V-9.1). Both run the same module, so a fix is made once.

Rejected: moving to an existing password manager. The owner asked for his own `secret` to become one.

## 2. Keys (V-2)

```
vault key VK (random, 256 bit, made on the first device, never sent)
  ├─ wrapped by a passkey      KEK = HKDF(PRF output, "vault/passkey/v1")
  ├─ wrapped by a device key   ECDH P-256 → HKDF, "vault/device/v1"   (console utility, phone)
  └─ wrapped by the recovery key   KEK = HKDF(256-bit recovery key, "vault/recovery/v1")
```

- The server stores only the wrapped copies and a label for each. Removing a device removes its copy and rotates VK.
- The console utility keeps its private key in the operating system's store (Windows DPAPI, Linux Secret Service), so it
  has to be paired again on another computer; the phone uses the Android Keystore.
- The usual way to add a phone takes no steps on it beyond the sign-in: it leaves its public key as a `request` row, and a
  connected device answers with VK wrapped for that key (`secret vault approve`). The SSO alone still opens nothing. A
  hostile server could put in a request of its own, so both sides show the fingerprint of the key.
- By a code, for a phone with no connected device to answer in time, in one step: it makes a random 256-bit secret, stores VK
  wrapped by it (`"vault/pairing/v1"`) as a key row, and shows `<site>/pair#v1.<vault>.<row>.<secret>.<revision>` as a QR
  code and as text. The new device scans it, signs in, unwraps VK, adds its own copy and removes the row; the first device
  removes it when it stops waiting, and the server never returns it after 5 minutes. Opening the vault this way takes both the screen and the owner's sign-in, and the
  server cannot add a device by itself. Comparing a short code was rejected: a scan already proves which device is meant,
  and the owner wants no extra steps.
- The vault passkey is separate from the SSO passkey: WebAuthn binds a passkey to its site, so the SSO's passkey cannot
  give the vault a key. Cost: one more fingerprint touch after sign-in (accepted with Q1).

### Entries

- Sealed with AES-256-GCM, a fresh 96-bit random IV per version. The sealed body is the JSON of all fields, name,
  description and group included (V-2.1). Search therefore runs on the client.
- Additional data: `vault/entry/v1 | vaultId | entryId | version` (V-2.2).
- The server sees: ids, versions, times and sizes. Bodies are padded to 256-byte steps so that a size says less.

### Rollback (V-2.2)

The vault has a revision that grows with every change and a sealed manifest `{revision, entryId → version}`. A client
remembers the highest revision it has seen and refuses anything lower. A brand-new device cannot detect a rollback; the
pairing device passes it the current revision.

### Recovery (V-2.4)

The recovery key may also wait inside the new vault as an entry (`create --recovery-on-phone`), to be read on the phone
and written on paper from there; it opens nothing that a reader of the vault has not opened already.

The recovery key is shown once as grouped base32 for printing. The client asks for it to be typed back before the first
import. It must not be stored in this vault or on a device that opens it. Losing every device and this key means losing the data.

### What this does not protect from

- A hacked server could send altered page code to the browser and read what is typed there. The console utility and the
  phone application do not load code from the server and are the safer clients.
- A program running as the owner on an unlocked computer can read what the owner can read.
- A one-time link made from an entry gives its server the plain value until the link is opened or expires, as today.

## 3. Access (V-1)

- New SSO client `secret`, resource `https://secret.undeadliner.com/api/vault`, `members: owner-only`. Added in the
  personal-sso repository's reviewed configuration (SSO-1.18).
- The Worker verifies tokens with `@igor-ganov/sso-client/server` and compares `sub` with the configured owner; without that setting there is no vault. The older
  session lookup is not used on `/api/vault/*` at all (V-1.4), rather than being filtered.
- The site gets the custom domain `secret.undeadliner.com`. The old `workers.dev` address keeps one-time links alive.
- Console utility: it starts code + PKCE itself with the redirect `https://secret.undeadliner.com/auth/console`; that
  page hands the code to the waiting utility on `127.0.0.1`, as the older console login does. The verifier never leaves
  the utility, so the code alone is worth nothing. A loopback redirect was rejected: the SSO registers `https` only.

## 4. Storage

`vaults(vault_id, subject, revision, manifest)`, `vault_keys(vault_id, key_id, kind, label, wrapped)`,
`vault_entries(vault_id, entry_id, version, body, created_at, superseded_at)`,
`vault_manifests(vault_id, revision, manifest, superseded_at)` for replaced manifests. A write names the revision it was based on; a
stale one gets `409`, so two devices cannot overwrite each other silently. A daily job removes versions older than
90 days, never the current one (V-3.3). No route reads the replaced manifests: they are for repairing the index by hand after
a hostile write, see [vault-repair.md](../../documentation/operations/vault-repair.md).

## 5. Import (V-5)

The plan is a file outside every repository: source path, name, group, description and vault per line, no values. The
utility reads each file as bytes, seals it, sends it, fetches it back, opens it and compares SHA-256. Sources are opened
read-only. The report has names and results only.

## 6. Circular lock-out (V-8.3)

The vault opens through the SSO, so the keys that restore the SSO must stay reachable without either: by the recovery
key, plus an encrypted export of the vault that the recovery key opens offline (`secret vault export` / `open-export`).

## 7. Testing

- Unit: vectors for sealing, wrapping with each kind of key, tampering with every bound field, rollback refusal.
- Integration: the API with `fakeIssuer()`: owner, stranger, older sessions, expired token, stale revision.
- Browser: `@igor-ganov/e2e-toolkit` with a virtual authenticator that supports PRF, checked at phone width.
