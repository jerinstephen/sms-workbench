# Credit Card Programme Verification — 7 December 2026

Branch: `codex/credit-card-programme`. Isolated checkout: `C:/mobile/sms/sms-workbench-credit-card`. Shared main checkout was not used for implementation. The user explicitly deferred all remaining Phase 0 gaps.

## Delivered Phases

| Phase | Delivered | Storage / settings |
| --- | --- | --- |
| 1 | Card Detail, payment planning, partial-payment estimate, purchase impact, responsive widgets, explicit fees/EMI counts, refund follow-up | Existing journal and card preferences; marker 30%, APR 42%; zero-reservation reminder metadata |
| 2 | Price in hours, goal share/days, daily/weekly allowance share; purchase sheet and wait-list; optional debit line | Confirm income/hours once (160 default); notification line off by default |
| 3 | Small-purchase merchant leaks, recurring/autopay reviews, price change, cancellation reminders, named goals | Journal-backed goals and stable contribution sources; 150 INR threshold; optional pre-renewal alerts |
| 4 | Bank-SMS coverage, masked drill-down, future-only local teaching and explicit masked-file export | Room `user_parsing_rules`, migration 10→11, schema 11; backup journal; parser version 6 |

## Financial Invariants

Existing `CardAccounts.estimate`, card billing, spending, transfer, refund and allowance calculation paths are retained. New views project existing figures. Payment/renewal/refund-follow-up reminders reserve zero extra paise. Goal progress is separate from bank balances. Payment projection lists only the same account's prepared obligations plus conservative unassigned obligations. Teaching does not reinterpret historical SMS or replace built-in parses; activation is after all archived message timestamps under the store lock. Existing user categories and flows survive index rebuilding.

Shared fictional HDFC, SBI, ICICI, Axis and Kotak fixtures cover 42,380 bill + 15,920 cycle spend = 58,300 outstanding, 39% used of 150,000 and 91,700 available, plus partial payment and linked refund reconciliation. New phase-specific goldens reuse those issuers.

## Required Checks

The following ran after each phase; failures discovered during implementation were corrected and the affected checks rerun:

- `gradlew.bat test`: 20 regression wrappers per flavor, 60 across sideload/play/playManual.
- `python -m unittest discover -s checks -p "check_*.py" -v`: 43 checks in the final suite.
- `python checks/run_all.py --gradle`: Gradle and Python suites.
- `gradlew.bat :app:assembleSideloadDebug :app:assemblePlayDebug :app:assemblePlayManualDebug`: all three debug APKs.
- `gradlew.bat :app:connectedSideloadDebugAndroidTest`: dedicated emulator `WorkbenchCreditCard`, serial `emulator-5586`; five passing tests, two opt-in Phase 0 stress tests skipped by their normal guards. The previously completed Phase 0 stress evidence remains in the earlier programme report.

Connected tests cover historical Room schemas 1 through 10 to 11, old backup compatibility, rule-table/backup round-trip, unchanged historical spend/user categories, card routes, mindful tools, notification privacy, and 90 widget combinations (six states × five dimensions × three themes). Widget bounds are checked at 240×155dp as well as 2×2, 4×1, 4×2 and 4×4 representations. Synthetic RemoteViews previews were visually reviewed. No physical device was modified.

## Timing And Deliberate Limits

There was no old card, mindful-tools or coverage screen to use as a before comparator. Instrumented launch-to-prepared-content measurements on the synthetic emulator were Card 689 ms, Mindful 357 ms and Coverage 363 ms in a full integration run. These include instrumentation/activity startup and are **not** tab-tap first-frame timings or evidence of meeting the deferred Phase 0 navigation thresholds.

- EMI counts and posted fees require explicit evidence. Unknown EMI interest schedules are not inferred.
- Autopays need consistent posted recurrence or explicit mandate cadence and a single due date. Sparse mandates remain unprojected.
- One-tap teaching needs a single unambiguous currency amount; literal templates may need separate rules for changing text. Existing unmatched messages stay unmatched to preserve historical totals.
- All SMS-dependent coverage/teaching UI is hidden and guarded on playManual. Manual/imported financial tools still work.
- Amounts are hidden in financial screens, numeric amount fields, dialogs, widgets and notifications. Locked widgets reveal no card suffix; private dialogs close when PIN lock engages. No raw SMS or amounts are exported by the coverage feature.

## Run

The sideload debug APK is installed on the isolated emulator. The branch build is launched there after verification. Source changes remain isolated from the shared main checkout.


## Integration With Main — 7 December 2026
Combined main `31dcc1b` with card programme `a2eb58a` in an isolated integration checkout. Conflict resolution retains main's newer navigation shell, content signatures, bounded Activity preparation, WAL reads/page-cache isolation and benchmark tests. The card programme's feature changes, privacy controls, Room v11 migration and backup handling are added to that foundation. No existing finance calculation algorithm is replaced during resolution. The combined tree is verified with Gradle regression tests, Python checks, checks/run_all.py --gradle, all three debug builds and connected sideload tests before main is advanced.

Integration validation passed: Gradle unit tests, 43 Python checks, combined check runner, sideload/play/playManual debug APK builds and connected sideload instrumentation on emulator-5586. The first connected attempts were interrupted by the emulator shutting down; the stable emulator rerun passed. Main is advanced only after that successful rerun.
