# Vault for Android — design

Kotlin, Jetpack Compose, Material 3, one module in `android/`, package `com.undeadliner.secret`, minSdk 31 (the first with
ECDH in the Keystore), targetSdk 36. The TypeScript in `src/features/vault` is the reference: bytes match exactly.

## 1. Shape

| Package | What it does | Android? |
| --- | --- | --- |
| `crypto` | sealing, manifest, padding, wrapping, recovery key | no |
| `vault` | opening and checking the server's answer, saving, search, merge | no |
| `signin` | PKCE, checking the answer and the ID token, refresh, loopback listener | no |
| `pairing` | reading the code, connecting the phone | no |
| `approval` | meetings with and requests of computers, answers, history | no |
| `push` | the subscription for notifications, the notification | yes |
| `update` | looking for a newer release | no |
| `device` | Keystore keys, sealed files, fingerprint, clipboard | yes |
| `app` | what the application is doing now, locking | yes |
| `ui` | screens | yes |

`crypto` to `approval` run in plain JVM tests against `vectors.json`, which `scripts/android/build-vectors.ts` makes with the
TypeScript. `scripts/android/check-seals.ts` opens with the TypeScript what the Kotlin sealed.

Dependencies: Compose, Activity, Browser (Custom Tabs), kotlinx coroutines and serialization, CameraX and the ZXing core.
CameraX with ZXing reads the code on the phone itself and needs no Google services. HTTP is the platform's own.
Notifications: the UnifiedPush connector with its embedded FCM distributor (§6). Only they need Google Play services.

## 2. Sign-in

Redirect `https://secret.undeadliner.com/auth/console`, as the console utility: the page answers `302` to
`http://127.0.0.1:<port>/callback` when `state` is `<port>.<state>`. The browser makes that request, not the application,
whose network configuration forbids cleartext altogether; the application only listens.

- The browser opens spare connections that say nothing, so each connection is read on its own, with a time limit.
- A Custom Tab lives in the application's task, so the application may bring its window back by itself.
- When the browser has put the page into a task of its own (its first run does), the system does not let the application
  come forward. The page then has a link `<application id>:/back`, which carries nothing and only opens the window.
- A refresh token works once. Refreshes run one at a time and are not cancelled halfway, the new token is stored before
  the access token is used, and the request is sent in a form the platform does not repeat on a broken connection. When an
  answer cannot be read the token counts as used and the owner signs in again.

## 3. Connecting

### By the sign-in alone

1. sign in, 2. make the device key, 3. add a row `{keyId, kind: "request", label, wrapped: <raw public key>}`, 4. look at
the vault every two seconds while on the screen, 5. a computer puts a `device` row with the same id in place of the
request, 6. ask for the fingerprint, unwrap, open and check the vault, remember the device.

The id is kept before the request is sent, so a restart does not ask twice. Three looks in a row without the row mean that
the server has dropped it: the phone asks again with a new id and key. A broken connection is waited out.

Limits: the request comes through the server, so a server that lies could put its own public key there, or answer the
phone with a vault of its own. The digits on both screens are what shows it, if somebody compares them; they are 80 bits, so
no other key can be made to match. The code from the computer needs no comparing.

### By the code or the recovery key

Code: `https://secret.undeadliner.com/pair#v1.<vaultId>.<pairId>.<S>.<revision>`; S is 32 random bytes. The server holds the
vault key wrapped by S under the context `vault/pairing/v1`, in a row of kind `pairing` with the id `pairId`, and stops
showing it after five minutes. Rows of kinds this version does not know are passed over.

1. read the code, 2. sign in, 3. load the vault, 4. unwrap the vault key with S (or the recovery key), 5. open everything,
refusing a revision below the code's, 6. make the device key, wrap, ask for the fingerprint, unwrap again, 7. send the row,
8. load again and compare the row with what was sent, 9. remember the device, 10. remove the pairing row.

Unwrapping before sending means that a refused fingerprint leaves nothing on the server. If 8 or 9 fails, the key on the
phone is removed; the row stays and opens nothing without it. Disconnecting this phone leaves the row too. The
row of another device is removed only from the settings, after a question and a fresh fingerprint or screen lock, so who
finds the phone unlocked cannot lock the other devices out.

### Saving

Seal, open the sealed change locally, check its size (a sealed body has at most 1,900,000 characters), send, load again and
compare. Another device may have written in between: then only an entry it did not touch must be the same. The sent state
is kept before the check, so that a connection lost at that moment does not leave the phone with a copy older than the
revision it remembers.

### A computer

[vault-approval design §3](../vault-approval/design.md). `approval/Meeting.kt` puts the phone's half, looks once a second and ends
with a code or with the reason why there is none. The page keeps the row it has shown: a name, key or promise that is
another one later gives no code.

The phone's half is made when the owner first opens the request and kept in memory for as long as the process lives, also
through the lock. Opened again, the request goes on with the same half. The row the owner saw first stays with it: who has seen the
half could otherwise look for a promise that leads to a wanted code. The openings of
each request are counted, and the count is written down before the half goes out, so a restart does not reset it. At the fourth
opening the phone refuses the request by itself, unless the nonce for the very same half has come meanwhile. Coming back to
the open page from another application is the same opening. The phone keeps the id and the key of every computer that was
let in here, and marks all others, also one that has another key under a known id. The computer meets one half only, so a new one would
kill the request each time the owner presses "back"; and the same half gives a server that lies no further guess.

## 4. Keys on the phone

- Device key: P-256, `PURPOSE_AGREE_KEY`, user authentication by a strong biometric or the screen lock, valid for 15
  seconds. Removing the screen lock destroys it; the phone is then connected again.
- Session key: AES-256-GCM in the Keystore, seals the refresh token. It needs no fingerprint: alone the token gives
  ciphertext only (V-2.5).
- Vault key: a byte array, zeroed on lock. A wiped key refuses to work, so that a save caught by the lock cannot seal with
  zeros. Copies made inside the platform's ciphers and strings on the screen go with the garbage collector.

Files live in the no-backup folder: the device's ids and highest revision, the server's last answer, the sealed token.
The answer is stored before the revision is raised, so the copy is never older than what the phone remembers.

## 5. Lock

Time is counted from leaving the screen, by a timer and again on return, because the system may freeze a hidden
application. A frozen one cannot wipe anything; the check on return comes before anything is drawn. The same limit holds for
the clipboard: while hidden the application cannot read it, so after 30 seconds it is cleared even if something else has
been copied since.

The list of recent applications never gets a picture: `setRecentsScreenshotEnabled(false)`, and on Android 12, which does not
know it, a secure window while the application is not in front. Screenshots are the owner's choice and allowed by default.

Drafts and shown values are kept in memory only, never in the saved state of the window, and go away on lock.

## 6. Requests of computers

Keys, messages, routes: [vault-approval design](../vault-approval/design.md). On the phone:

- **Looking.** Every 5 seconds while the application is open and on the screen, and at once when a notification comes.
- **A finger for every yes.** The prompt asks for an explicit confirmation and is a new one each time; the 15 seconds of the
  device key do not count. One finger, not two: an unlock on the way to the requests leaves a pass (`app/UnlockPass.kt`) for the
  first answer, under the conditions of AP-3.4. The notification starts the main window under a second name that is not
  exported, so no other application can come in as the notification does. That unlock asks for an
  explicit confirmation too, so a face that only happens to be in front of the phone does not leave one, and the press on
  the button is needed in any case.
  It says who gets what, is asked before anything waits for the server, and goes away when its screen
  does: with "back", with the lock. Refusing asks for nothing. An application that locks while it asks has no vault key left, so
  nothing is sent.
- **What is given** is loaded after the finger, so an old password is not given as the current one. If anything but the value
  is not what the owner saw, nothing is sent and the owner looks again.
- **Saving.** Planned like every change (§3), but not merged: an entry changed meanwhile stops it. An entry without a value,
  with a field this version does not know, or with a name that hides something can only be refused. An empty field of the request keeps what the entry has, because the computer
  cannot see it; so does the kind. When the answer is lost on the way, a second yes finds the entry saved and only answers.
- **Requests that do not open**, are too old or have another shape are shown without their content and can only be refused.
- **History.** Names, computer, program, reason, time and outcome, never a value: a file sealed by the vault key, the last
  200. A grant is written before it is sent and stays, marked as not known to have arrived, when the connection breaks.
  The ids of answered requests are kept for 26 hours, so that a server cannot bring one again.
- **Notification.** UnifiedPush connector with the embedded FCM distributor: a Web Push subscription through Play services,
  no Firebase project and no Google library in the application. The subscription goes to the server under an id made on the
  phone and is deleted when the phone is disconnected. The message is one of two constant words, so that the application can
  say "A computer asks for a password" or "A new computer wants to connect"; an unknown word is a request. The library's receiver is not exported, and its service and window are left out.
  Without Play services or without the server's key the settings say so, and looking while open remains.
- **Newer version.** One public request to GitHub's list of releases at the start; the button opens the page of the release.

## 7. Builds

| Build | Addresses | Signed by | For |
| --- | --- | --- | --- |
| `debug` | production | debug key | development |
| `release` | production | the release key from the environment, otherwise unsigned | owners |
| `local` | `127.0.0.1` | debug key | tests with `scripts/android/dev-vault.ts` |

`local` is the release build with other addresses, so the tests meet the shrunk code. A release is made by the tag
`android-v<version>`; it is not marked as the latest one, because the console utility's download links point there.
