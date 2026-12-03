# v0.18.21 — personal app read-only connection

- Explicit fresh `/app_link_main` device approval, bound to existing allowed actor and shared VK conversation. Existing QA grants retain QA scope. Main tokens cannot read/write QA; main writes are rejected server-side before mutation.
- Private `financeos-app-read-20261203/read-v1/main.json` contains only derived balance, section plan/fact/reserves and the last three calendar months of operations. No original financial object, undo state, VK token or device grants are exposed.
- Bot processor reads the original base/state and uses `LocalBotEngine.appSnapshot()` with the same balance, debt schedule and section envelope calculations as reports. No financial commands are executed for projection.
- Projection CAS revision increases on publication; source/target conflicts trigger fresh reads. Publication follows financial commits and `/start`, `/report`, app actions. Publication failure never rolls back or repeats a saved financial operation; app displays the previous snapshot timestamp until the next publication. Device linking requires a successful initial projection.
- App runtime has `storage.viewer` only on the private projection bucket. Processor has bucket-scoped `storage.uploader`. Both still retain their previous isolated grant/test access. App has no original bucket access. Private projection access verified with runtime identities: bot PUT200, app GET200/PUT403, app original state GET403, anonymous GET403.
- Android 0.4 adds an explicit personal read-only entry, separate cache scope, server-provided remaining reserves, real history labels and dynamic chart scale. Writes remain available only in the isolated QA budget.

## Checks

69 executable Java test classes (including personal projection invariance, exact balance/reserves, scoped grants, cross-budget denial, read-only writes and revocation); deployment guards; Flutter checks. Device end-to-end personal sign-in requires installing Android 0.4 and confirming a fresh request in VK.

## Limits

The main budget remains read-only in the app. Updates are published after bot operations and `/start` or `/report`; a snapshot is not a continuous subscription. Last three calendar months of history are shown; the balance includes the complete source ledger.
