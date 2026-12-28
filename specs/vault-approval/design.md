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
- LK reaches the computer once, sealed for its P-256 public key with the one-time secret S of §3 mixed in: as in
  `device-wrapping.ts`, but the wrapping secret is SHA-256(agreed secret || S), and the context, both the HKDF info and the
  additional data, is `bindContext("vault/link/v1", vaultId, clientId)`. The computer keeps LK, its client id and the vault
  id in the system's password store.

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

- `askedAt` is in milliseconds since 1970. An unknown field is ignored; only in the `entry` of a `save` ask it makes the
  whole ask invalid, as the phone could not show it to the owner. In an answer it is kept.
- At most 100 characters of `program`, 500 of `reason`, and 50 `names` of 200 characters each; the name of a `save` entry has
  200 too, counted in UTF-16 units. An
  ask beyond that is invalid.
- Both sides show a text from the other without its control and formatting characters and what is not drawn
  (`\p{Cc}`, `\p{Cf}`, `\p{Zl}`, `\p{Zp}`, `\p{Default_Ignorable_Code_Point}`).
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

1. The computer makes a P-256 pair, a client id and S, 32 random bytes, and keeps all three as pending.
2. It posts `{clientId, label, publicKey, proof}`. The proof is HMAC-SHA-256 with the key HKDF-SHA-256(ikm S, salt empty,
   info `bindContext("vault/connect/v1", clientId)`, 32 bytes) over `bindContext("vault/connect-request/v1", clientId, label,
   publicKey)`, the public key in base64url.
3. It shows a link, as a QR code and as text: `https://secret.undeadliner.com/connect#v1.<clientId>.<S in base64url>`. An
   assistant may pass it on to the owner.
4. The phone gets the link, by opening it or by its scanner, loads the row of this client id and refuses it unless the
   proof is right. It shows the name; after the finger it derives LK, wraps it as in §1 and puts it back.
5. The computer opens the wrapping with its private key and S. If it does not open, somebody else has put it there: nothing
   is kept, the console says so and ends with 1. Otherwise it keeps LK and deletes S and the private key.

- S never passes through the server. The server and the holder of a sign-in therefore can neither change what the phone
  shows (the proof fails) nor give the computer a link key of their own (the wrapping does not open). There is nothing to
  compare on two screens.
- S works for one connection: for 24 hours, and only until the computer has its link. The row takes one link only.
- The phone may list the computers that wait, but cannot confirm one without its link.
- A name that a connected computer has already is refused, so that no request can come under a familiar name. Names are
  compared by a key made in JavaScript: NFKC, lower case. A name holds no invisible characters and no spaces but single ones
  between words.
- When the wrapping does not open, the link was refused, or a day has passed, the computer forgets its pending connection and
  removes its row.

What is left: S protects only as long as nobody else has it. Somebody with S and either a sign-in of the owner or the server
can put a row with a public key of their own and a right proof under the same client id. The owner sees the expected name
and confirms, the attacker gets the real link key, wraps it again for the computer, and from then on reads the asks and the
answers. Neither the phone nor the computer notices. So:

- The link goes to the owner only, and the owner confirms only a connection that was started just now and by them.
- `/connect` runs no script and does not read S, but a hostile server can deliver another page, and it also controls
  `/.well-known/assetlinks.json`, on which Android bases its decision to open the application. The claim is therefore no
  protection against the server. If the link opens in a browser, S may be known: the page and the console say not to confirm,
  but to drop the connection (`connect --cancel`) and to start again.
- Scanning the code inside the application never hands S to a browser and is the safest way.

The page and the claim are answered by the Worker, the page with `default-src 'none'`. The claim names the package
`com.undeadliner.secret` and the SHA-256 of the certificate that signs the released application.

## 4. Server

Tables: `vault_clients(vault_id, client_id, label, name_key, public_key, proof, wrapped_link, created_at, connected_at)`,
`vault_asks(vault_id, request_id, client_id, ask, answer, created_at, answered_at, closed_at)` and
`vault_push(vault_id, push_id, endpoint, p256dh, auth, updated_at)`, `vault_push_sent(vault_id, told_at)`, `vault_push_held(vault_id)`, and
`vault_manifests(vault_id, revision, manifest, superseded_at)` for replaced manifests. A time that has not come yet is 0.

| Route under `/api/vault` | Who | Body | Answer |
| --- | --- | --- | --- |
| `POST /clients` | computer | `{clientId, label, publicKey, proof}` | `201 {vaultId}`; `409` the id is taken; `422` a connected computer has this name; `429` |
| `GET /clients` | phone | | `{clients: [{clientId, label, publicKey, proof, createdAt, connectedAt}]}` |
| `GET /clients/:id` | computer | | `{vaultId, wrapped}`, `wrapped` is `""` while it waits; `404` refused, ended or disconnected |
| `PUT /clients/:id/link` | phone | `{wrapped}` | `204`; `409` not waiting any more; `422` its name was given to another one; `429` too many computers |
| `DELETE /clients/:id` | both | | `204`; refuses a waiting computer, disconnects a connected one, its asks go too |
| `POST /asks` | computer | `{requestId, clientId, ask}` | `204`; `404` the computer is not connected; `409` the id was used; `429` |
| `GET /asks` | phone | | `{asks: [{requestId, clientId, ask, createdAt}]}`, the open ones, oldest first; together at most 8,000,000 characters, the largest are left out first |
| `PUT /asks/:id/answer` | phone | `{answer}` | `204` once; `409` afterwards and for one that is not open; `429` no room for this answer now |
| `GET /asks/:id` | computer | | `{state: "waiting"}`, `{state: "answered", answer}` or `{state: "ended"}`; `404` unknown |
| `DELETE /asks/:id` | computer | | `204`: "I have it", or "no longer needed" |
| `GET /push` | phone | | `{publicKey}` of the server's VAPID key; `{}` while there are no notifications |
| `PUT /push` | phone | `{pushId, endpoint, p256dh, auth}` | `204`; `400` for an address of another service; `429` |
| `DELETE /push/:pushId` | phone | | `204` |

- All of them stand behind the same owner-only access as the rest of the vault. Ids are 1 to 64 characters of base64url,
  made by the client; everything sealed is base64url. `wrapped`, `ask` and `answer` are the sealed bytes.
- At most 5 open connections and 20 connected computers. Beyond that `429`. An open connection and an open ask end after 24
  hours. At most 10 phones.
- For each computer at most 20 requests: one counts while it is open or its answer waits, and for 10 minutes after it was
  closed, so that nobody writes without an end by asking and taking back. And at most 8,000,000 characters of asks and
  answers; a text counts until it is deleted, by the computer that collects it or by the sweep.
- No route answers for the phone, and without VK nobody can read an entry or make an answer that opens. A sign-in alone
  can still disturb: it can mark waiting or made-up computers as connected with bytes that open nowhere, and so use up the
  20 places and names, take requests back, disconnect computers, use up the one answer of a
  request with bytes that do not open, and, as before, remove keys and overwrite the vault's rows. Earlier versions of
  entries and manifests stay for 90 days for that case.
- Known limit: every client of the vault gets the same access token from the SSO, so a computer's sign-in reaches the
  phone's routes too. Narrower scopes for computers need a change of the SSO.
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
- At most one notification in 30 seconds and 20 in any hour for a vault. One that is held back is noted, and sent when there is room again: as
  soon as a computer looks whether its still open request or connection was answered, or else by the scheduled job, which
  runs every 15 minutes, while an ask is open. So a request sent with `--no-wait` is announced too.

Rejected: a permanent connection from the phone (battery, killed by the system), a message in Telegram (a second place to
look at; the owner asked for the application), a UnifiedPush distributor of its own (another application to install), the
FCM HTTP v1 API (a Firebase project and a service account to keep).

## 6. Console

`connect [--cancel]`, `ask <name…> --why <text> --out <folder>`, `ask --list --why`, `save <name> … --why`, `answer [<request id>]`,
`withdraw <request id>`, `give-up-key`. `get`, `list` and `set` on a connected computer are the same requests with one entry.
`--as <program>` names who asks. `--no-wait` ends at once. The commands and all exit codes: `documentation/user/cli.md`.

- Kept in the password store, one item each: the link (`vaultId`, `clientId`, LK); a pending connection with its private
  key and S; for every open request its id, the hash of the sealed ask, its kind and where the values go. Names and reasons are not kept.
- A request is kept before it is sent, and the server is told "I have it" only after the values are in their files, so a
  killed program can be continued by `answer` at any point. An id that is taken means that the first attempt arrived.
- While waiting, a broken connection and a server error are waited through; a sign-in that ended (`401`) is not.
- The link is read back from the password store before the private key and S are deleted.
- A computer whose link the server does not know any more forgets it and connects anew.
- `give-up-key` refuses while no other device can open the vault. It also removes a key of which this computer does not know
  whether the server took it; the warning on every use counts such a key too. The server keeps the removed copy for 90 days, sealed for
  a key that this computer has deleted. The vault key itself is not changed,
  so a copy of it that was taken earlier stays valid.

## 7. Testing

- Vectors for LK, ask, answer, the link, its proof and the wrapped link, made by the TypeScript and opened by the Kotlin, and back.
- API with `fakeIssuer()`: a stranger, an unconnected client, a second answer, an expired ask, limits.
- End to end: real console against a real Worker with a scripted phone, granting, refusing, granting in part, saving; a link put in by
  somebody with the sign-in, a swapped public key, a proof used again, a link used twice.
- Phone: the real application in an emulator, checked on screenshots in both languages, themes and at 200 % text.
