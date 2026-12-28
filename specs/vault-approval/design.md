# Vault: a computer asks, the owner's finger answers — design

Covers [requirements.md](requirements.md).

## 1. Keys

```
VK (phone only)
  └─ LK = HKDF-SHA-256(ikm VK, salt empty, info bindContext("vault/link/v1", vaultId, clientId, label), 32 bytes)
```

- The phone derives the link key LK again whenever it needs it; there is no list of keys to keep or to lose. The label is
  part of it, so a server that renames a computer only makes its requests unreadable.
- VK is made of random bytes. The TypeScript keeps VK as a `CryptoKey` for AES-GCM, so the reference derivation takes raw
  bytes and is used by tests and vectors; the phone has the bytes.
- LK reaches the computer once, sealed for its P-256 public key as in `device-wrapping.ts`, under the context kind `link`.
  The computer keeps LK, its client id and the vault id in the system's password store.

## 2. Messages

All are JSON, UTF-8, padded as entries are, sealed with AES-256-GCM (`encryptBytes`).

| Message | Key | Additional data |
| --- | --- | --- |
| ask | LK | `bindContext("vault/ask/v1", vaultId, clientId, requestId)` |
| answer | LK | `bindContext("vault/answer/v1", vaultId, clientId, requestId, SHA-256(sealed ask) as base64url)` |

```
ask    = { program, reason, askedAt, action: "read",  names: [string, …] }
       | { program, reason, askedAt, action: "list" }
       | { program, reason, askedAt, action: "save",  entry: <entry fields as in vault-entry.ts> }
answer = { kind: "refused" }
       | { kind: "read",  items: [{ asked, entry } | { asked, refused: true }, …] }
       | { kind: "list",  items: [{ name, group, description, kind }, …] }
       | { kind: "saved", name }
```

- The answer is bound to the exact bytes of the ask: a server cannot show the owner one request and use the answer for another.
- The phone refuses an ask whose `askedAt` is older than 24 hours or more than 5 minutes ahead, and one whose id it has
  answered. A replayed ask could at worst bring the owner a second question.
- One sealed message has at most 1,900,000 characters, the limit of an entry. A `read` whose answer would be larger is
  answered in part, and the rest is marked `tooLarge: true`.

## 3. Connecting

1. The computer makes a P-256 pair and a client id, stores both as pending, posts `{clientId, label, publicKey}` and shows
   the fingerprint (`fingerprintOf`).
2. The phone shows label and fingerprint; after the finger it derives LK, wraps it for the public key and puts it back.
3. The computer unwraps LK, stores it, then deletes the private key: it has done its work.

Limit, as when a phone connects: a server that lies could put its own public key in place of the computer's. The
fingerprint on both screens shows it. What it would win is a link that can ask, not one that can read.

## 4. Server

Tables: `vault_clients(vault_id, client_id, label, public_key, wrapped_link, created_at, connected_at, removed_at)` and
`vault_asks(vault_id, request_id, client_id, ask, answer, created_at, answered_at)`, and `vault_push(vault_id, token, updated_at)`.

| Route under `/api/vault` | Who | What |
| --- | --- | --- |
| `POST /clients` | computer | ask to connect; an open one ends after 24 hours |
| `GET /clients`, `DELETE /clients/:id` | phone | list, disconnect (its open asks go too) |
| `PUT /clients/:id/link` | phone | the wrapped LK, once |
| `GET /clients/:id` | computer | wait for the link |
| `POST /asks` | computer | a sealed ask; only for a connected client |
| `GET /asks` | phone | open asks |
| `PUT /asks/:id/answer` | phone | once; `409` afterwards |
| `GET /asks/:id`, `DELETE /asks/:id` | computer | the answer; "I have it", or "no longer needed" |
| `PUT /push`, `DELETE /push` | phone | the address for notifications |

- All of them stand behind the same owner-only access as the rest of the vault. At most 20 open asks and 5 open
  connections: beyond that `429`.
- The server never offers one route that answers for the phone: an SSO session without VK can only ask or refuse.
- Waiting is polling with a growing pause, 1 to 5 seconds; it survives a broken connection and a sleeping computer.

## 5. Notification

Port `notifyOwner(vaultId)`: "there is something to answer", without any content. Adapter: Firebase Cloud Messaging, HTTP
v1, a high priority data message; the application draws the notification itself. The credentials are a service account
that may only send messages, a Worker secret set by the pipeline. Without it the vault works and the phone shows requests
when it is opened. A failed notification never fails the ask. An address that FCM calls unregistered is deleted.

Rejected: a permanent connection from the phone (battery, killed by the system), a message in Telegram (a second place to
look at; the owner asked for the application), UnifiedPush (another application to install).

## 6. Console

`secret vault connect`, `ask <name…> --why <text> [--out <folder>] [--no-wait]`, `ask --list --why`, `answer <request id>`,
`save <name> … --why`. `get`, `list` and `set` on a connected computer are the same requests with one entry. `--as <program>`
names who asks. Exit codes tell apart: granted, refused, still waiting.

## 7. Testing

- Vectors for LK, ask, answer and the wrapped link, made by the TypeScript and opened by the Kotlin, and back.
- API with `fakeIssuer()`: a stranger, an unconnected client, a second answer, an expired ask, limits.
- End to end: real console against a real Worker with a scripted phone, granting, refusing, granting in part, saving.
- Phone: the real application in an emulator, checked on screenshots in both languages, themes and at 200 % text.
