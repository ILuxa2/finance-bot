# v0.18.20 · Android test API and VK device confirmation

New application API `financeos.app.CloudAppApi` uses a dedicated test bucket and runtime account. It cannot access the production budget bucket through its own permissions. Existing VK ingress and reminders are not redeployed by the app workflow.

- Device generates 256-bit proof in native protected storage. VK receives only its SHA-256 fingerprint plus a ten-minute timestamp; a fingerprint alone cannot obtain a session.
- Configured members confirm through the authenticated existing VK processor in the configured shared conversation. Replays are idempotent and do not extend device access. Another actor cannot take an existing device grant.
- Fifteen-minute signed access tokens; seven-day renewable device grant; server-side grant/allowlist validation for every request; logout revokes the grant. Signing key is referenced from Lockbox, never embedded in APK or GitHub.
- Public API accepts only bounded JSON POSTs. Session proofs/tokens never appear in URLs or application logs. Custom session header accounts for Yandex removing standard Authorization.
- No anonymous storage writes. Per-container bounded request limiter, separate one-GB bucket; concurrency one. Limits supplement platform quotas, not a distributed anti-abuse service.
- The only exposed budget is `qa-shared` with synthetic starting balance and three planned sections. Explicit test expense/income updates use expected revision, exact integer kopecks, a persistent idempotency key and conditional storage writes. Production IDs are rejected.
- `/app_test_expense 1, проверка` writes only to the same test budget. Existing financial actions are not redirected. The opt-in bridge is disabled unless `FINANCEOS_APP_MODE=test` is configured.
- Android v0.3 has device linking, encrypted session restoration, cloud snapshot/cache and basic expense/income creation. Unknown write outcomes persist their request ID across app restart and are checked without a duplicate entry. Offline new entries are disabled.

Validation: 68 executable Java test classes, 10 deployment guard tests; Flutter analysis and 29 tests passed before publication. Physical end-to-end linking and write synchronization require the updated APK and user confirmation in VK. No production financial objects are changed by provisioning/deployment.

Deployment uses a separate main-only manual GitHub Actions workflow `Deploy isolated app test`, preserving the current processor configuration except the declared app mode/bucket/signing-secret reference. It publishes app API first, then processor. The app function is initially private; public invocation is enabled only after preflight. Existing production deployment remains unchanged.

Limitations: this is a single shared test budget, not public multi-tenant onboarding. Editing/deletion/undo, debts/goals, full planning and receipts in the native client are subsequent work. Used grants do not renew beyond seven days; cleanup of expired grant objects and distributed rate limiting must precede public onboarding. The default local Android signing certificate is for device testing, not store publication.

## Infrastructure correction · 2026-12-03

The first real VK confirmation exposed HTTP 403 on object write. The initial provisioning supplied a bucket policy but omitted base bucket IAM permissions. Object Storage checks IAM/ACL before evaluating the bucket policy. Both attached runtime service accounts now have `storage.uploader` scoped only to the dedicated test bucket; the existing prefix policy remains in place. No folder/cloud-wide storage roles were added and no production financial data changed.

The required bindings are recorded in `cloud/app-test-access-bindings.json`; the policy is not a replacement for them. Verification performed actual synthetic PUT + read-back under both runtime identities, then verified anonymous file/list access remains 403 and an unauthenticated API snapshot remains 401. The old ten-minute device request expired during diagnosis, so the user must generate a fresh request; no APK update is required. See `docs/APP-LINK-INFRA-FIX-2026-12-03.json` for evidence. Phone sign-in still requires user confirmation.
