# Vault — tasks

Every task starts with a failing test.

## Stage 1 — vault

- [x] 1. Sealing and opening entries, padding, bound data — V-2.1, V-2.2 — `vault/crypto/entry-sealing.test.ts`
- [x] 2a. Wrapping the vault key by a 32-byte secret; recovery key for paper — V-2.4 — `vault/crypto/key-wrapping.test.ts`
- [x] 2b. For a paired device (ECDH) — V-2.5 — `vault/crypto/device-wrapping.test.ts`
- [ ] 2c. That secret from a passkey (PRF), with task 8 — V-2.5 — e2e
- [x] 3. Manifest and rollback refusal — V-2.2 — `vault/crypto/manifest.test.ts`
- [x] 4. Tables and one SQL store (D1, bun:sqlite), stale revision `409`, 90-day history — V-3.3 — `vault/store/create-vault-store.test.ts`
- [x] 5. personal-sso: client `secret`, owner-only, exact `https` redirects — V-1.1, V-1.2 — its config tests
- [x] 6a. The vault API behind the SSO verifier; older sessions refused — V-1.3 … V-1.5 — `vault/api/vault-api.test.ts`
- [x] 6b. Wiring into the Worker: owner's subject, custom domain, sweep, CI access to the SSO package — V-1 —
  `create-app-request-handler.test.ts`, `create-worker-vault.test.ts`
- [x] 7a. Console utility: login, pairing, `vault …` commands — V-4 — `run-vault-command.test.ts`, `pair-device.test.ts`
- [ ] 7b. Console: `move`, `history`, removing a device with a new vault key — V-4.2, design §2
- [ ] 8. Site: unlock, list, groups, search, edit, history, recovery key — V-3, V-2.4 — e2e
- [x] 9. Import, export, offline opening, recovery with the paper key — V-5, V-2.4, design §6 — `import-entries.test.ts`, `run-vault-command.test.ts`
- [x] 10. Security review of the whole stage before any real key goes in — V-1, V-2: nine findings fixed, each with a test
- [ ] 10a. Left from the review: a fork of the history shown to two devices, keeping replaced manifests, one read for the
  whole state, a content policy for `/s/` pages — design §2
- [ ] 11. Release through the pipeline; move existing saved keys; delete the plain rows after read-back — V-6
- [ ] 12. Import of the owner's existing keys, verified — V-5.3

## Stage 2 — phone application

- [ ] 13. Own spec `specs/vault-android` (Kotlin, Credential Manager, Autofill) — V-7

## Stage 3 — passkeys

- [ ] 14. Android credential provider, then the browser extension — V-8

## Stage 4 — company vault

- [ ] 15. Own spec in the company's repository: storage, sign-in, who else there holds a recovery key — V-9.1
- [ ] 16. Clients connected to two vaults, choice on save — V-9.2 … V-9.5
