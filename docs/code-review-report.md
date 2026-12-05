# SMS Workbench code review

Code review merge commit `f981227`. Baseline `eb35fb6`. App version 0.29.36 (102).

## 1. Repository hygiene

The baseline tracked 1,392 class files and two duplicate asset sets. Removed generated output from the index and verified the forecast model HTTP endpoint with the canonical bundled model.

- `a6eed3d` chore: untrack generated checks and deduplicate shipped assets.

## 2. SMS checkpoint and cancellation

The legacy checkpoint previously remained in preferences. Room now commits the checkpoint before deleting that preference and commits new data and its checkpoint together. Verified the existing transactional behavior and retained the job timing. Added concurrent retry, interruption, process death, and provider parity checks.

- `1633651` fix: migrate sync checkpoints and serialize restarted SMS jobs.
- `60e7f12` test: verify 30k provider imports and process-death sync recovery.
- `ef55cb7` test: restore a 0.29.36 backup through Room and verify provider parity.

## 3. PIN and privacy

The baseline retry limit was process-local and removal did not verify the current PIN. Verified persistent throttling, authenticated removal, legacy hashes and crypto error handling. New PINs use six digits; explicit submission handles legacy lengths without exposing them. On API 35 the installed Monthly Outlook widget masked displayed amounts when PIN was enabled and restored them after verified removal.

- `5c42c2b` fix: persist PIN throttling and verify current PIN before removal.

## 4. Bounded background work

The baseline used raw receiver and job threads. Bounded workers now own this work, and the broadcast timeout includes queue time. Retained the sideload location permission for opt-in location acquisition while the app is closed.

- `d2ddede` fix: bound receiver work and finish broadcasts before their deadline.

## 5. Error handling

Audited broad silent catches. The log helper records a fixed context and exception class. The large inbox run also exposed a Home summary failure on undated balances, reproduced by a JVM test and fixed with the existing field width.

- `197cdf6` fix: audit silent catches and log only safe exception context.
- `2b12e00` fix: persist Home summaries for balances without statement dates.

## 6. CI and releases

Aligned the Gradle versions, replaced hardcoded artifact names and PR cursor, pinned actions, and kept unsigned candidates in draft. Both workflows passed Actionlint. Local packaging verified unsigned and test-signed candidates plus their checksums.

- `cb74271` feat: add GitHub Actions release workflows and release packaging scripts.
- `3bacaac` fix: reconcile release drafts safely and run emulator checks in CI.

## 7. Gradle tests and manifest contracts

The 14 standalone fixtures now run intact through Gradle JUnit. Two additional JVM suites cover PIN policy and the old backup. Exact export sets and widget providers passed for all three editions.

- `92b38ee` test: run all golden Java fixtures through Gradle JUnit and lock manifest exports.

## 8. Storage and backups

The database was already version 10. Added its generated schema and validated every supported upgrade path through MigrationTestHelper. Restored a synthetic backup produced with the original 0.29.36 code into Room and verified repeat restore was idempotent.

- `1c9888b` test: export Room schema and validate upgrades from every supported version.
- `ef55cb7` test: restore a 0.29.36 backup through Room and verify provider parity.
- `d8c5c23` fix: limit Play entitlement lookups and document storage and widgets.

## 9. Structure, resources and shrinker

Extracted independent trip storage, forecast presentation and report sharing. Moved layout/manifest copy and static dialog labels into resources. Removed broad manifest-component keep rules. The shrunk release displayed the installed Balance After Commitments widget and its View Deductions action opened Deductions on API 35. The API 36 smoke test passed at 320 dp and 150% text scale and confirmed support reminder dismissal survives restart.

- `fd2e413` refactor: isolate trip persistence without changing store transactions.
- `453b581` refactor: move forecast presentation and model installation into a binder.
- `d8fa6ae` refactor: isolate trip report sharing and clipboard actions.
- `cc24576` refactor: externalize dialog and layout copy with stable widget labels.
- `dfb5c8b` build: rely on manifest-generated component rules when shrinking releases.
- `7da7f75` fix: restore optional Home reminders and verify the current UI.

## 10. Documentation and entitlement

Updated toolchain, edition and widget documentation. Added a lightweight, bounded per-IP/global limiter before upstream credential handling. Tests cover expiry, concurrency and early rejection.

- `d8c5c23` fix: limit Play entitlement lookups and document storage and widgets.

Review the files changed by an individual commit with `git show --stat <sha>`.

## Verification

- `python checks/run_all.py` passed all 16 standalone Java suites and 41 Python tests.
- `gradlew.bat clean test :app:assembleSideloadDebug :app:assembleSideloadRelease :app:bundlePlayRelease :app:bundlePlayManualRelease` passed, including 48 JUnit tests across the three debug editions.
- `python -m unittest discover -s checks -p 'check_*.py' -v` passed 41 tests. `python checks/check_play_manifests.py` passed the three release manifests.
- API 35 and API 36 were isolated Pixel 7a AVDs reporting sdk_gphone64_x86_64. API 35 passed provider parity, interruption and repeated sync with 30,000 synthetic messages, and a separate process-death and PIN restart run with one additional synthetic SMS. The first large staging run failed at provider read due to missing READ_SMS permission. The corrected run reused exactly those 30,000 rows and asserted full fingerprint parity.
- API 36 upgraded the baseline debug APK in place with two synthetic SMS. Checkpoint 2 and the data revision survived. The two targeted Android tests passed for Room migrations and a 0.29.36 backup restore. After one additional synthetic SMS, the API 36 checks passed for process death, scheduled sync, provider parity, one-time checkpoint migration and PIN throttle persistence.
- The QA sideload APK from this build uses a local Android test signing key. The production signing key, hosted Actions execution and publication were unavailable for verification. Physical devices, live location capture, and widget PIN masking on providers other than Monthly Outlook were outside the device checks. Some dynamic and custom Java UI copy remains inline.

## Repository size

- Before the cleanup, tracked files occupied 28,920,746 bytes. Total workspace including .git occupied 296,029,153 bytes.
- After the merge, tracked files occupy 11,772,123 bytes. Total workspace including .git occupies 301,117,413 bytes. The total includes ignored build outputs, QA APKs, caches and Git history.
