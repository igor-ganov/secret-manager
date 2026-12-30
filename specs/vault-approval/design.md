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
- LK reaches the computer once, wrapped with the pair Pp that the phone showed at the meeting of §3. The agreed secret is that
  of `device-wrapping.ts`, SHA-256(ECDH || Pp || Pc); the wrapping secret is SHA-256(agreed secret || T) with the transcript T
  of §3; the context, both the HKDF info and the additional data, is `bindContext("vault/link/v1", vaultId, clientId)`. What is
  sent is the wrapped key alone, without Pp in front. The computer keeps LK, its client id and the vault id in the system's
  password store.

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
       | { program, reason, askedAt, action: "sign-in", codeChallenge, resources: [string, …], permissions: [string, …],
           hours, request: string, machine?: string }
       | { program, reason, askedAt, action: "member-link", request: string }
       | { program, reason, askedAt, action: "terminal", computer: string, key: hex, login: hex, pinned?: hex }
answer = { kind: "refused" }
       | { kind: "read",  items: [{ asked, entry } | { asked, refused: true }, …] }
       | { kind: "list",  items: [{ name, group, description, kind }, …] }
       | { kind: "saved", name }
       | { kind: "signed-in", code }
       | { kind: "link-made" }
```

- `askedAt` is in milliseconds since 1970. An unknown field is ignored; only in the `entry` of a `save` ask it makes the
  whole ask invalid, as the phone could not show it to the owner. In an answer it is kept.
- At most 100 characters of `program`, 500 of `reason`, and 50 `names` of 200 characters each; the name of a `save` entry has
  200 too, counted in UTF-16 units. An
  ask beyond that is invalid.
- `codeChallenge` is 43 characters of base64url, the SHA-256 of the program's verifier (RFC 7636). `resources` are 1 to 20
  different addresses (RFC 8707) of at most 200 characters: `https`, a host in lower case, an optional path without a slash at
  its end; no user, port, query or fragment. Both sides use the same expression (`service-address.ts`). `code` has 1 to 2,000 characters.
  With a permission `resources` may be empty. `permissions` are 0 to 10 different names (`[a-z]+(\.[a-z]+)*`, 50 characters). `hours` is a
  whole number from 1 to 168. `request` is the id the program gave its request at the provider (22 characters of base64url). `machine` (43 characters of
  base64url, the SHA-256 of the computer's own credential there) is present only the first time (AP-6.10).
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

The owner opens the notification, compares six digits with the screen of the computer, and puts the finger down.

1. The computer makes a P-256 pair Pc, a client id and a nonce Nc of 32 random bytes, and posts
   `{clientId, label, publicKey, commit}` with
   `commit = SHA-256(bindContext("vault/connect-commit/v1", clientId, label, publicKey, Nc))`.
2. When the owner opens the request, the phone makes a one-time pair Pp and a nonce Np of 32 random bytes and puts the
   meeting `{phoneKey, phoneNonce}`.
3. The waiting computer sees the meeting, writes it down, and only then puts `{nonce: Nc}`. It prints the code.
4. The phone sees Nc, checks the commitment against the row it showed, computes the code and shows it. The owner compares,
   puts the finger down, and the phone wraps LK (§1) and puts the link.
5. The computer opens the link with the Pp and the transcript of its code, keeps LK and forgets Pc's private half and Nc.

```
T    = SHA-256(bindContext("vault/connect-code/v1", vaultId, clientId, label, publicKey, phoneKey, phoneNonce, Nc))
code = the first 6 bytes of T as a big-endian number, modulo 1,000,000, six digits, shown as "123 456"
```

- Keys, nonces and hashes are base64url, and go into the contexts as exactly the text that was sent.
- Why the code can be short: whoever stands in between has to show each side a key of their own, and gets a different
  transcript on each side. They would have to find values that give the same six digits. But the phone sees Nc only after
  Pp and Np are fixed, and the computer has fixed Nc by the commitment before it sees Np. So there is nothing to search
  through, only one guess in a million for each opening of the screen.
- **At most 3 openings without a nonce.** Somebody in between learns the phone's code as soon as Np is there, and may hold Nc back
  when his code does not fit, hoping for another opening. So every opening is a guess. The phone counts them for each
  request, keeps the count over a restart, and after 3 openings to which no nonce came it refuses the request
  (`DELETE /clients/:id`) and says so. The computer then has to ask anew.
- **One meeting for one opening of the screen.** The phone never makes a new Pp or Np by itself; a repeated attempt sends the
  same values. Otherwise a server could answer with errors until a code fits. A new opening may replace a meeting as long
  as Nc has not been put; afterwards only a new request of the computer helps.
- The computer puts Nc for one meeting only, also when `connect` runs twice at once: the meeting is written under the lock of the
  password store, never replaced, and read back before Nc goes out. If it is later shown another one, somebody stands in between, or the phone was
  opened a second time at that very moment: the request is dead, the console says so, removes it and ends with 1.
- A wrong commitment on the phone means the same: it shows no code and offers only to refuse.
- `seenAt` is the time the computer looked last. The phone compares it with `now` of the same answer and says after 30 seconds
  that the computer is not answering.
- A name that a connected computer has already is refused, so that no request can come under a familiar name. Names are
  compared by a key made in JavaScript: NFKC, lower case. A name holds no invisible characters and no spaces but single ones
  between words.
- When the link does not open, the request was refused, or a day has passed, the computer forgets its pending connection and
  removes its row.

What is left: the code protects the side where the owner looks, the phone. It keeps LK from everybody but the computer that
shows the same code. It does not protect the computer from somebody with a sign-in of the owner, or the server, who answers it in
place of the phone: the computer shows a code that no phone shows, and is given a link key of the attacker, who can then read
what it asks and saves, but nothing of the vault. He can also answer in the owner's place: give false values, or say "saved"
to an entry that never reached the vault, while the console reports success. The console therefore prints the code before it keeps the link, and an
assistant passes it on to the owner. If the phone shows no such code, `connect --cancel` drops the
connection, here and on the server, also when a link was kept already. The phone keeps the client ids and keys of the computers that
it confirmed itself, and marks every other connected one as never confirmed here. This ends when
computers get tokens of their own (§4).

## 4. Server

Tables: `vault_computers(vault_id, client_id, label, name_key, public_key, commitment, phone_key, phone_nonce, nonce,
wrapped_link, created_at, seen_at, connected_at)` (`vault_clients` of version 0.2.0 stays unused),
`vault_asks(vault_id, request_id, client_id, ask, answer, created_at, answered_at, closed_at)` and
`vault_push(vault_id, push_id, endpoint, p256dh, auth, updated_at)`, `vault_push_sent(vault_id, told_at)`, `vault_push_held(vault_id)`, and
`vault_manifests(vault_id, revision, manifest, superseded_at)` for replaced manifests. A time that has not come yet is 0.

| Route under `/api/vault` | Who | Body | Answer |
| --- | --- | --- | --- |
| `POST /clients` | computer | `{clientId, label, publicKey, commit}` | `201 {vaultId}`; `409` the id is taken; `422` a connected computer has this name; `429` |
| `GET /clients` | phone | | `{now, clients: [{clientId, label, publicKey, commit, phoneKey, phoneNonce, nonce, createdAt, seenAt, connectedAt}]}`; `""` and 0 for what has not come yet |
| `GET /clients/:id` | computer only: it counts as its look | | `{vaultId, phoneKey, phoneNonce, wrapped}`, `""` for what has not come yet; `404` refused, ended or disconnected |
| `PUT /clients/:id/meeting` | phone | `{phoneKey, phoneNonce}` | `204`, also for the same values again; `409` the nonce was put already, or not waiting any more |
| `PUT /clients/:id/nonce` | computer | `{nonce}` | `204`, also for the same one again; `409` no meeting yet, another nonce, or not waiting any more |
| `PUT /clients/:id/link` | phone | `{wrapped}` | `204`; `409` the nonce was not put yet, or not waiting any more; `422` its name was given to another one; `429` too many computers |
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
- Payload: one of two constant words, so that the application can word the notification: `ask` for a request, `connect` for a
  computer that wants to be connected. Nothing else goes in. For one that was held back it is `ask` if any ask is open. The
  application treats an unknown word as `ask`. Encrypted by RFC 8291 (`aes128gcm`); `TTL: 3600`, `Urgency: high`.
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

`connect [--name <name>] [--cancel]`, `ask <name…> --why <text> --out <folder>`, `ask --list --why`, `save <name> … --why`, `answer [<request id>]`,
`withdraw <request id>`, `give-up-key`. `get`, `list` and `set` on a connected computer are the same requests with one entry.
`--as <program>` names who asks. `--no-wait` ends at once. The commands and all exit codes: `documentation/user/cli.md`.

- Kept in the password store, one item each: the link (`vaultId`, `clientId`, LK); a pending connection with its private
  key, Nc and the meeting it answered; for every open request its id, the hash of the sealed ask, its kind and where the values go. Names and reasons are not kept.
- `sign-in <service…> --challenge <S256> --why <text> (--out <file> | --stdout)` asks for a one-time code (§8).
- A request is kept before it is sent, and the server is told "I have it" only after the values are in their files, so a
  killed program can be continued by `answer` at any point. An id that is taken means that the first attempt arrived.
- While waiting, a broken connection and a server error are waited through; a sign-in that ended (`401`) is not.
- The link is read back from the password store before the private key and Nc are deleted.
- `connect` names the computer after its model where the system tells it, else after its host name; `--name` gives another.
  While it waits it looks every 3 seconds for the first hour, because the owner is standing there, and every 10 after.
- `--cancel` ends a waiting connection and a kept one: first on the server, then here.
- The code is printed as soon as the meeting is known, before a link is kept, and again on every later run.
- A computer whose link the server does not know any more forgets it and connects anew.
- `give-up-key` refuses while no other device can open the vault. It also removes a key of which this computer does not know
  whether the server took it; the warning on every use counts such a key too. The server keeps the removed copy for 90 days, sealed for
  a key that this computer has deleted. The vault key itself is not changed,
  so a copy of it that was taken earlier stays valid.

## 7. Testing

- Vectors for LK, ask, answer, the commitment, the code and the wrapped link, made by the TypeScript and opened by the Kotlin, and back.
- API with `fakeIssuer()`: a stranger, an unconnected client, a second answer, an expired ask, limits.
- End to end: real console against a real Worker with a scripted phone, granting, refusing, granting in part, saving. Connecting with
  a server that swaps Pc, Pp, a nonce, the name or the commitment, two meetings, a link put in without the phone, and a console
  killed before and after every single step.
- Phone: the real application in an emulator, checked on screenshots in both languages, themes and at 200 % text.

## 8. Signing in for a program

```
program   verifier v (kept), challenge c = S256(v)
console   ask { action: "sign-in", codeChallenge: c, resources }        sealed with LK
phone     shows it; "allow" opens  <issuer>/authorize?client_id=<agent client>&scope=openid
          &resource=…&resource=…&code_challenge=c&hours=<chosen>&state=<port>.<random>&nonce=<random>
          &agent_request=<request>, first time: &machine_hash=<machine>&machine_name=<name of the connection>
provider  shows the services, asks for the passkey, answers with a code
phone     answer { kind: "signed-in", code }                            sealed with LK
program   redeems code + v at the provider for a sign-in of its own that ends by itself
```

- The provider has a client of its own for programs, with its own limits: which services, how long, never the owner's account
  or this vault. The application is built with the client's id (`AGENT_CLIENT_ID`). The limits are the provider's to keep; a
  phone that was tampered with could not widen them.
- The code travels through the browser, the loopback listener of the phone and the sealed answer. Whoever takes it on the way
  has no verifier. The server of the vault sees only sealed bytes.
- The answer comes back like the phone's own sign-in: `/auth/console` hands it to the listener of the phone. State, issuer
  and repeated fields are checked by the same code.
- No nonce is checked: the phone gets no token, so there is nothing to compare it with. It is sent because the provider asks for one.
- While the browser's page of a sign-in is open the application is not on the screen. The lock of the vault goes on counting,
  but the key is wiped only when the answer is sealed or the page is given up, at most 5 minutes later. Whoever opens the
  application meanwhile finds it locked if it was due, and then nothing is sent.
- Android freezes a hidden application after about a minute, and the answer of the browser would find nobody. So a foreground
  service of the type `shortService` runs while the page is open, for this sign-in and for the phone's own. The system ends it
  after 3 minutes; an answer that arrives later is read when the owner comes back to the application.
- The console does not know the provider's answer to be right. The program finds out when it redeems the code.
- History keeps the computer, the program, the time and the services.

Rejected: the phone uses its own refresh token to get a code for the program (whoever holds an unlocked phone, or that token,
could let programs in without the passkey); the code of the device authorization grant (the owner would compare one more code,
and the provider would need one more endpoint); a long-lived key in the vault (never ends, and is copied with every `ask`).

## 9. A computer in the remote terminal

```
terminalKey = HKDF-SHA-256(linkKey, info: ["vault/terminal/v1"])
```

- The ask and its answer use the contexts of section 1 with `terminalKey` in place of the link key. A text that opens with one of
  the keys and is of the other's kind is refused.
- `POST /asks` takes `kind: "terminal"`, and `GET /asks` gives it back. It is kept in `vault_ask_kinds`, a table of its own, so the
  schema can still be applied again and again. A wrong kind only makes the ask unreadable.
- A late notification says `terminal` only when nothing else is open.
- The answer has the kind `terminal` with `account`, `device` and `key`.
