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
| `device` | Keystore keys, sealed files, fingerprint, clipboard | yes |
| `app` | what the application is doing now, locking | yes |
| `ui` | screens | yes |

The first four run in plain JVM tests against `vectors.json`, which `scripts/android/build-vectors.ts` makes with the
TypeScript. `scripts/android/check-seals.ts` opens with the TypeScript what the Kotlin sealed.

Dependencies: Compose, Activity, Browser (Custom Tabs), kotlinx coroutines and serialization, CameraX and the ZXing core.
CameraX with ZXing reads the code on the phone itself and needs no Google services. HTTP is the platform's own.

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
phone with a vault of its own. The digits on both screens are what shows it, if somebody compares them; 32 bits can be
matched by a determined attacker. The code from the computer has neither weakness.

### By the code or the recovery key

Code: `https://secret.undeadliner.com/pair#v1.<vaultId>.<pairId>.<S>.<revision>`; S is 32 random bytes. The server holds the
vault key wrapped by S under the context `vault/pairing/v1`, in a row of kind `pairing` with the id `pairId`, and stops
showing it after five minutes. Rows of kinds this version does not know are passed over.

1. read the code, 2. sign in, 3. load the vault, 4. unwrap the vault key with S (or the recovery key), 5. open everything,
refusing a revision below the code's, 6. make the device key, wrap, ask for the fingerprint, unwrap again, 7. send the row,
8. load again and compare the row with what was sent, 9. remember the device, 10. remove the pairing row.

Unwrapping before sending means that a refused fingerprint leaves nothing on the server. If 8 or 9 fails, the key on the
phone is removed; the row stays and opens nothing without it. Disconnecting leaves the row too: the application never
removes a key but the pairing one, so a stolen phone cannot lock the other devices out by its own screens.

### Saving

Seal, open the sealed change locally, check its size (a sealed body has at most 1,900,000 characters), send, load again and
compare. Another device may have written in between: then only an entry it did not touch must be the same. The sent state
is kept before the check, so that a connection lost at that moment does not leave the phone with a copy older than the
revision it remembers.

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

Drafts and shown values are kept in memory only, never in the saved state of the window, and go away on lock.

## 6. Builds

| Build | Addresses | Signed by | For |
| --- | --- | --- | --- |
| `debug` | production | debug key | development |
| `release` | production | the release key from the environment, otherwise unsigned | owners |
| `local` | `127.0.0.1` | debug key | tests with `scripts/android/dev-vault.ts`; screenshots allowed |

`local` is the release build with other addresses, so the tests meet the shrunk code. A release is made by the tag
`android-v<version>`; it is not marked as the latest one, because the console utility's download links point there.
