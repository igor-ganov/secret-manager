# Vault approval — tasks

Every task starts with a failing test.

- [x] 1. Link key, sealed messages, vectors — AP-1.3, AP-4.1 — `vault/crypto/approval-sealing.test.ts`,
  `vault/approval/approval-messages.test.ts`, `scripts/android/check-seals.ts`
- [x] 2. Tables, store, routes, limits, sweep — AP-2.3, AP-2.4, AP-4 — `create-approval-store.test.ts`, `approval-api.test.ts`
- [x] 3. Web Push — AP-3.1 — `vault/push/push.test.ts`
- [x] 4. Console — AP-1, AP-2, AP-5 — `vault-approval.integration.test.ts`, `wait-for-owner.test.ts`
- [x] 5. End to end with a scripted phone — `vault-approval.integration.test.ts`
- [x] 5a. After the security review: connecting by a one-time secret, limits for each computer, replaced manifests, at most one
  notification in 30 seconds — replaced by 5b for the connecting; the tests above
- [x] 5b. The code on both screens in place of the link — AP-1.1, AP-1.2 — `vault/crypto/connect-code.test.ts` and the tests above
- [ ] 6. The phone application — AP-1.2, AP-1.4, AP-3 — its own branch
- [ ] 8. `sign-in`: message, console, scripted phone, vectors — AP-6.1, AP-6.4, AP-6.6 — `approval-messages.test.ts`,
  `vault-approval.integration.test.ts`, `scripts/android/check-seals.ts`
- [ ] 9. `sign-in` on the phone — AP-6.2 to AP-6.5, AP-6.7 — `ApproverTest`, `ApprovalVectorsTest`, `AgentSignInTest`, screenshots
- [ ] 7. Release, then `give-up-key` on every computer — AP-5
