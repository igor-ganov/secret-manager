# Vault approval — tasks

Every task starts with a failing test.

- [x] 1. Link key, check code, sealed messages, vectors — AP-1.3, AP-4.1 — `vault/crypto/approval-sealing.test.ts`,
  `vault/approval/approval-messages.test.ts`, `scripts/android/check-seals.ts`
- [x] 2. Tables, store, routes, limits, sweep — AP-2.3, AP-2.4, AP-4 — `create-approval-store.test.ts`, `approval-api.test.ts`
- [x] 3. Web Push — AP-3.1 — `vault/push/push.test.ts`
- [x] 4. Console — AP-1, AP-2, AP-5 — `vault-approval.integration.test.ts`, `wait-for-owner.test.ts`
- [x] 5. End to end with a scripted phone — `vault-approval.integration.test.ts`
- [ ] 6. The phone application — AP-1.2, AP-1.4, AP-3 — its own branch
- [ ] 7. The repository secret `VAPID_PRIVATE_KEY`, release, then `give-up-key` on every computer — AP-5
