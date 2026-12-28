# Vault for Android — requirements

Status: version 0.2.1. Details V-7.1, V-7.2 and V-7.4 of [the vault](../vault/requirements.md); everything V-2 and V-3 ask
of a client holds here too. What computers ask the phone for: [a computer asks](../vault-approval/requirements.md), AP-1 and AP-3.

## User stories

- As the owner I connect my phone to the vault once, with the code my computer shows, and from then on my finger opens it.
- As the owner I find a password in seconds, also without a network, and copy it without it staying in the clipboard.
- As the owner I add, change and delete entries on the phone and never overwrite what another device saved.
- As the owner who lost every computer I open the vault on a new phone with the recovery key on paper.

## VA-1 Sign-in (V-7.1)

- **VA-1.1** THE application SHALL sign in with authorization code + PKCE S256 in the browser, never in its own web view.
- **VA-1.2** THE application SHALL take the answer on `127.0.0.1` only, on a random port, once, for at most five minutes.
- **VA-1.3** IF `state`, `iss`, the nonce or the audience of the answer is not the expected one THEN THE application SHALL
  refuse the sign-in.
- **VA-1.4** THE application SHALL present every refresh token once and SHALL keep the newest one sealed by a key of the
  Android Keystore.

## VA-2 Connecting the phone

- **VA-2.0** THE sign-in SHALL be all the owner needs: it opens by itself on the first start, and a computer that already
  opens the vault answers the request of the phone. The code and the recovery key stay under "Other ways".
- **VA-2.0.1** WHILE it waits THE application SHALL show the first 20 hex digits of the SHA-256 of its public key, and SHALL
  go on with the same request after a restart.
- **VA-2.1** THE application SHALL connect by the pairing code: scanned, pasted or typed.
- **VA-2.2** THE application SHALL connect by the recovery key typed by hand.
- **VA-2.3** THE application SHALL never write the pairing secret or the recovery key to a log, a file or a saved state.
- **VA-2.4** IF the server shows a lower revision than the pairing code names THEN THE application SHALL refuse to connect.
- **VA-2.5** THE application SHALL prove that it can open its own copy of the vault key, and only then remove the pairing
  copy. A failure on the way SHALL leave no key on the phone.
- **VA-2.6** THE application SHALL remove a key from the server only in two cases: the pairing copy it has used, and
  another device or computer that the owner disconnects in the settings, after a confirmation and a fresh fingerprint or
  screen lock. It SHALL never offer the phone's own key or the recovery key. (Changed on purpose in version 0.2: until then
  only the pairing copy could be removed. The owner has to be able to shut out a lost computer from the phone.)

## VA-3 Lock (V-7.1, V-7.4)

- **VA-3.1** THE phone's key SHALL be made in the Android Keystore, not be exportable, and work only for a short time after
  the fingerprint or the screen lock.
- **VA-3.2** WHEN the application has been in the background for the chosen time (one minute unless changed) THE application
  SHALL lock and wipe the vault key.
- **VA-3.3** THE application SHALL hide itself in the list of recent applications and SHALL take no part in backups. It SHALL
  block screenshots in every window only when the owner turns that on in the settings.

## VA-4 Entries (V-7.2, V-3)

- **VA-4.1** THE application SHALL list entries by group and search them by name, description, group and login.
- **VA-4.2** THE application SHALL show a value only after a press, mark a copied one as sensitive and clear it after 30 s.
- **VA-4.3** THE application SHALL add, change and delete entries, and generate passwords.
- **VA-4.4** WHEN another device was faster THE application SHALL plan the change again on the new state, five times at most;
  a field the owner did not touch keeps the other device's value.
- **VA-4.5** THE application SHALL keep names unique, because the console utility finds entries by name.
- **VA-4.6** IF a value is not text THEN THE application SHALL offer to save it as a file, byte for byte.
- **VA-4.7** IF the server's state is rolled back, altered or unreadable THEN THE application SHALL refuse it and say which.

- **VA-4.8** THE application SHALL refuse an empty value, a value above 1 MiB and an entry the server would not take.
- **VA-4.9** THE application SHALL call a change saved only after it has loaded it back and compared it.
- **VA-4.10** THE application SHALL keep the fields of an entry it does not know and write them back.

## VA-5 Offline (V-7.2)

- **VA-5.1** THE application SHALL keep the last verified answer of the server, sealed as it came, and open it without a
  network, for reading only, saying so and since when.

## VA-6 Everyone can use it

- **VA-6.1** THE application SHALL follow the system's language (English, Russian), theme and font size up to 200 %.
- **VA-6.2** Every control SHALL be at least 48 dp, have a TalkBack label, and text SHALL have a contrast of 4.5:1 or more.

## VA-7 Requests of computers (AP-1, AP-3)

- **VA-7.1** A press on the notification SHALL lead, after the unlock, to the request itself; when several wait, to the list
  with the newest first. Everything in the list SHALL open with one press and be answered there.
- **VA-7.2** THE application SHALL connect a computer from its request alone: it shows a code of six digits that the screen of
  the computer shows too, and nothing is scanned, opened or pasted. Without a code there SHALL be nothing to confirm.
- **VA-7.3** Texts from a computer SHALL be shown without line ends, invisible characters and marks of direction, on every
  screen. A request with something this version cannot show SHALL say so and can only be refused.
- **VA-7.4** THE application SHALL ask for the permission for notifications where the requests are, and SHALL say in the
  settings when notifications do not work and why. Without them it looks for requests while it is open.

- **VA-7.5** THE application SHALL say before the confirmation of a computer that it is to be connected only if the computer
  shows the same code, and SHALL mark in the settings and on its requests every computer that was not confirmed on this phone.
- **VA-7.6** The page of a request SHALL show, in this order: the computer and what it asks for as one sentence, the program and
  the time, the reason as the computer's own words, the entries or the change as the vault shows entries, and one button for
  yes. After the answer it SHALL show for a moment what was decided.
- **VA-7.7** Moving parts SHALL stand still when animations are turned off in the phone.

## VA-8 Newer version

- **VA-8.1** WHEN a newer release `android-v*` exists THE application SHALL say so and open its page in the browser. It SHALL
  not download or install anything, and a failed look SHALL say nothing.

## Not in version 0.2.1

Autofill service (V-7.3), passkeys (V-8.1), a company vault (V-9).
