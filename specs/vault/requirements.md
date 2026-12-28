# Vault — requirements

Status: requirements settled with the owner on 2026-12-26 (decisions at the end of the file).

## Overview

`secret` becomes the owner's password manager. The **vault** keeps passwords, keys, files and passkeys with a
description and a group, opens only for the owner after signing in through the personal SSO
(`https://auth.undeadliner.com`), and has its own phone application. One-time links stay as they are.

Until stage 1 is live and verified, saved values have neither end-to-end encryption nor a description or a group, so
nothing is imported before it.

Stages, each released on its own:

1. **Vault** (V-1 … V-6): SSO, encryption, descriptions, groups, import.
2. **Phone application** (V-7): reading, adding, filling in passwords.
3. **Passkeys** (V-8): the vault stores passkeys of other sites and signs in with them.
4. **Company vault** (V-9): an installation for a company works the same way; every client knows both vaults.

## V-1 Access

- **V-1.1** WHEN a visitor opens the vault without a session THE SYSTEM SHALL send them to the SSO (code + PKCE).
- **V-1.2** THE SSO client of the vault SHALL be marked `members: owner-only`.
- **V-1.3** THE vault API SHALL accept only an SSO access token with the vault's audience and the owner's subject;
  a token of any other subject SHALL get `403` and no hint of what exists.
- **V-1.4** THE vault API SHALL NOT accept the older sessions: site passkey, Telegram chat, `secret login` tokens.
- **V-1.5** WHEN the owner ends all SSO sessions THE vault SHALL stop answering old clients once their access token
  expires.

## V-2 Encryption

- **V-2.1** THE SYSTEM SHALL encrypt value, name, description and group before they are stored; D1 and R2 SHALL hold no
  readable part of an entry.
- **V-2.2** THE SYSTEM SHALL bind every ciphertext to its vault, entry and version, so that a swapped row fails to
  decrypt; IF the server returns an older state than a client has already seen THEN THE client SHALL refuse it and say so.
- **V-2.5** THE server SHALL never receive the vault key, the recovery key or a plain value: only the owner's devices
  decrypt. An SSO session alone SHALL give ciphertext only.
- **V-2.3** THE SYSTEM SHALL never write a value, a name or a description to a log, an error or a URL.
- **V-2.4** THE SYSTEM SHALL offer a recovery path that works with no computer, no passkey and no SSO, and SHALL refuse
  the import until the owner has confirmed that the recovery key is kept outside this vault.

## V-3 Entries

- **V-3.1** AN entry SHALL have: name, kind (password, key, file, note), value, description (what it opens and why it
  exists), group, optional login, address and expiry date.
- **V-3.2** THE SYSTEM SHALL let the owner group entries, filter by group and search by name, description and group.
- **V-3.3** WHEN an entry is changed or deleted THE SYSTEM SHALL keep the previous version for 90 days.
- **V-3.4** THE SYSTEM SHALL accept binary and multi-line values up to 1 MiB byte for byte.
- **V-3.5** THE SYSTEM SHALL show a value only after an explicit action and clear a copied value after 30 seconds.

## V-4 Console utility

- **V-4.1** `secret login` SHALL sign in through the SSO in the browser.
- **V-4.2** THE utility SHALL offer `vault list|get|set|describe|move|rm|history`; `list` SHALL print no values.
- **V-4.3** IF standard output is not a terminal THEN `vault get` SHALL require `--out <file>` or `--stdout`, so that a
  value does not land in an assistant's transcript by accident.

## V-5 Import

- **V-5.1** `secret vault import <plan>` SHALL take a plan (path, name, group, description) that contains no values.
- **V-5.2** THE import SHALL only read the source files and never change or delete them.
- **V-5.3** WHEN an entry is imported THE utility SHALL read it back, decrypt it and compare SHA-256 with the source.
- **V-5.4** WHEN the import is repeated THE utility SHALL skip unchanged entries and add a version for changed ones.
- **V-5.5** THE report SHALL list names and results, never values.

## V-6 Existing data

- **V-6.1** WHEN the vault goes live THE existing saved keys SHALL move into it encrypted, and the plain-text rows SHALL
  be deleted only after every one of them has been read back from the vault.
- **V-6.2** One-time links, files by link and the Telegram bot SHALL keep working; the bot SHALL no longer save or list
  keys.

## V-7 Phone application (Android)

- **V-7.1** THE application SHALL sign in through the SSO and unlock with the phone's fingerprint or screen lock.
- **V-7.2** THE application SHALL offer list, search, view, add and edit, and work offline with the last synced copy.
- **V-7.3** THE application SHALL fill in and save passwords in other applications and browsers (Autofill service).
- **V-7.4** THE application SHALL lock itself after a chosen time, SHALL never show the vault in the list of recent
  applications, and SHALL block screenshots if the owner wants it. (Until version 0.2.1 of the phone it always blocked them.)

## V-8 Passkeys

- **V-8.1** THE application SHALL register as an Android credential provider: create passkeys for sites and apps, keep
  them in the vault and sign in with them.
- **V-8.2** ON a computer THE vault SHALL do the same through a browser extension.
- **V-8.3** THE vault SHALL NOT be the only holder of a passkey that opens the SSO, or the owner could lock himself out.

## V-9 Two vaults

- **V-9.1** A company installation SHALL offer the same vault, with the company's sign-in in place of the personal SSO.
- **V-9.2** EVERY client (site, console utility, phone, browser extension) SHALL be able to connect to both vaults and
  show which vault an entry belongs to.
- **V-9.3** WHEN a new password, key or passkey is saved WHILE more than one vault is connected THE client SHALL ask
  which vault to save it to; it may preselect one but SHALL NOT save without the answer.
- **V-9.4** THE two vaults SHALL have separate keys, sessions and storage; neither server SHALL learn that the other
  exists or receive its data. Only the owner's clients see both.
- **V-9.5** THE import SHALL require a vault for every line of the plan and refuse a plan with a missing one.

## Decisions

| # | Question | Decision |
| --- | --- | --- |
| Q1 | Who can decrypt? | Only the owner's devices (owner, 2026-12-26) |
| Q2 | Where do company keys go? | Into the company's installation, which gets the same design and is connected to the personal one; saving asks which vault (owner, 2026-12-26) |
