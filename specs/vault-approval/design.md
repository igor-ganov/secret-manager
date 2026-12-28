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
- "Salt empty" is a salt of no bytes, which for HKDF is the same as 32 zero bytes.
- The check code is the first 4 bytes of HKDF-SHA-256(ikm LK, salt empty, info `bindContext("vault/link-check/v1", vaultId,
  clientId)`), written like a fingerprint: `0A1B 2C3D`.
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

- `askedAt` is in milliseconds since 1970. An unknown field is ignored, except inside `entry`, where it is kept.
- An item of a `read` answer without room is `{ asked, tooLarge: true }`. `asked` is always the name from the ask, also when
  the owner chose an entry with another name.
- `save` carries every field of an entry, so one that the computer did not name is empty (`description`, `group`) or absent
  (`login`, `address`, `expires`). When the vault has an entry with this name already, such a field, and the kind, stay as
  they are in the vault. The value always comes from the ask.
- The answer is bound to the exact bytes of the ask: a server cannot show the owner one request and use the answer for another.
- The phone refuses an ask whose `askedAt` is older than 24 hours or more than 5 minutes ahead, and one whose id it has
  answered. A replayed ask could at worst bring the owner a second question.
- One sealed message has at most 1,900,000 characters, the limit of an entry. A `read` whose answer would be larger is
  answered in part, and the rest is marked `tooLarge: true`.

## 3. Connecting

1. The computer makes a P-256 pair and a client id, stores both as pending, posts `{clientId, label, publicKey}` and shows
   the fingerprint (`fingerprintOf`).
2. The phone shows label and fingerprint; after the finger it derives LK, wraps it for the public key, puts it back and
   shows the check code of LK.
3. The computer unwraps LK, shows the same check code, stores LK, then deletes the private key: it has done its work.

The check code is there because nothing in the wrapped link says who made it. A server that lies could let the phone
confirm the right computer and give the computer a link key of its own; the fingerprints would agree, and it could read
the entries this computer saves and the reasons it gives. Then the two codes differ, and the server cannot search for a
key with the right code, because it never learns the code.

Limit, as when a phone connects: a server that lies could put its own public key in place of the computer's. The
fingerprint on both screens shows it. What it would win is a link that can ask, not one that can read.

## 4. Server

Tables: `vault_clients(vault_id, client_id, label, public_key, wrapped_link, created_at, connected_at)`,
`vault_asks(vault_id, request_id, client_id, ask, answer, created_at, answered_at, closed_at)` and
`vault_push(vault_id, push_id, endpoint, p256dh, auth, updated_at)`. A time that has not come yet is 0.

| Route under `/api/vault` | Who | Body | Answer |
| --- | --- | --- | --- |
| `POST /clients` | computer | `{clientId, label, publicKey}` | `201 {vaultId}`; `409` the id is taken; `429` |
| `GET /clients` | phone | | `{clients: [{clientId, label, publicKey, createdAt, connectedAt}]}` |
| `GET /clients/:id` | computer | | `{vaultId, wrapped}`, `wrapped` is `""` while it waits; `404` refused, ended or disconnected |
| `PUT /clients/:id/link` | phone | `{wrapped}` | `204`; `409` not waiting any more |
| `DELETE /clients/:id` | phone | | `204`; refuses a waiting computer, disconnects a connected one, its asks go too |
| `POST /asks` | computer | `{requestId, clientId, ask}` | `204`; `404` the computer is not connected; `409` the id was used; `429` |
| `GET /asks` | phone | | `{asks: [{requestId, clientId, ask, createdAt}]}`, the open ones, oldest first |
| `PUT /asks/:id/answer` | phone | `{answer}` | `204` once; `409` afterwards and for one that is not open |
| `GET /asks/:id` | computer | | `{state: "waiting"}`, `{state: "answered", answer}` or `{state: "ended"}`; `404` unknown |
| `DELETE /asks/:id` | computer | | `204`: "I have it", or "no longer needed" |
| `GET /push` | phone | | `{publicKey}` of the server's VAPID key; `{}` while there are no notifications |
| `PUT /push` | phone | `{pushId, endpoint, p256dh, auth}` | `204`; `400` for an address of another service; `429` |
| `DELETE /push/:pushId` | phone | | `204` |

- All of them stand behind the same owner-only access as the rest of the vault. Ids are 1 to 64 characters of base64url,
  made by the client; everything sealed is base64url. `wrapped`, `ask` and `answer` are the sealed bytes.
- At most 5 open connections, and 20 open asks with 8,000,000 characters together, so that the phone's list stays small
  enough to load. Beyond that `429`. An open connection and an open ask end after 24 hours. At most 10 phones.
- The server never offers one route that answers for the phone: an SSO session without VK can only ask or refuse.
- "Once" is one `UPDATE … WHERE answered_at = 0`, not a read and then a write.
- An answer is dropped with `DELETE`, or 10 minutes after it was given: from then on nobody gets it, and the sweep, which
  runs every 15 minutes, deletes it. The row stays without its texts for 48 hours, so
  that the id cannot be used again and the computer learns `ended`, not that there was never such a request.
- Waiting is polling with a growing pause: 1 to 5 seconds for the first 10 minutes, then up to 30 seconds, which is about
  3,000 requests for a whole day. It survives a broken connection and a sleeping computer.

## 5. Notification

Port `notifyOwner(vaultId)`: "there is something to answer", without any content; the application draws the notification
itself. It is sent for a new ask and for a new computer. Adapter: standard Web Push to the subscription of every phone.

- The phone gets its subscription from Google's servers through the UnifiedPush library with the embedded FCM distributor;
  no Firebase project or service account is needed.
- Payload: the text `vault`, always the same, encrypted by RFC 8291 (`aes128gcm`); `TTL: 3600`, `Urgency: high`.
- The server names itself with a VAPID token (RFC 8292, ES256). Its subject is the vault's https origin. The key is the Worker
  secret `VAPID_PRIVATE_KEY`, a JWK of a private P-256 key, set by the pipeline; `GET /push` derives the public half from it.
- The endpoint comes from a client, so it is accepted only as https on a host of a fixed list (`fcm.googleapis.com`), when
  it is stored and again when it is used, and no redirect is followed.
- Without the key the vault works and the phone shows requests when it is opened. A failed notification never fails the
  ask. A subscription answered with 404 or 410 is deleted.

Rejected: a permanent connection from the phone (battery, killed by the system), a message in Telegram (a second place to
look at; the owner asked for the application), a UnifiedPush distributor of its own (another application to install), the
FCM HTTP v1 API (a Firebase project and a service account to keep).

## 6. Console

`connect`, `ask <name…> --why <text> --out <folder>`, `ask --list --why`, `save <name> … --why`, `answer [<request id>]`,
`withdraw <request id>`, `give-up-key`. `get`, `list` and `set` on a connected computer are the same requests with one entry.
`--as <program>` names who asks. `--no-wait` ends at once. The commands and all exit codes: `documentation/user/cli.md`.

- Kept in the password store, one item each: the link (`vaultId`, `clientId`, LK); a pending connection with its private
  key; for every open request its id, the hash of the sealed ask, its kind and where the values go. Names and reasons are not kept.
- A request is kept before it is sent, and the server is told "I have it" only after the values are in their files, so a
  killed program can be continued by `answer` at any point. An id that is taken means that the first attempt arrived.
- While waiting, a broken connection and a server error are waited through; a sign-in that ended (`401`) is not.
- The link is read back from the password store before the private key is deleted.
- A computer whose link the server does not know any more forgets it and connects anew.
- `give-up-key` refuses while no other device can open the vault. The server keeps the removed copy for 90 days, sealed for
  a key that this computer has deleted. The vault key itself is not changed.

## 7. Testing

- Vectors for LK, ask, answer and the wrapped link, made by the TypeScript and opened by the Kotlin, and back.
- API with `fakeIssuer()`: a stranger, an unconnected client, a second answer, an expired ask, limits.
- End to end: real console against a real Worker with a scripted phone, granting, refusing, granting in part, saving.
- Phone: the real application in an emulator, checked on screenshots in both languages, themes and at 200 % text.
