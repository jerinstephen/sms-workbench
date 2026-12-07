# Architecture, Storage, and Verification

## 1. Local Storage & Performance

- **Database** ([WorkbenchDatabase.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/WorkbenchDatabase.java)):
  - Room SQLite database (`workbench.sqlite`, `version = 4` with non-destructive `MIGRATION_1_2`, `MIGRATION_2_3`, and `MIGRATION_3_4`) with three tables:
    - `parts(owner, part, payload)` — source of truth for SMS rows (`sms:<fingerprint>`), `sms-index`, `sms-deleted`, `daily`, `order`, and `trip/<id>` in 128 KB chunks.
    - `expense_overrides(tripId, expenseId, payload)` — stores per-expense trip overrides and category edits.
    - `transactions(fingerprint, timestamp, amount, direction, method, bank, account_suffix, merchant, category, category_source, confidence, is_financial, parser_version, rules_version, ...)` — derived, indexed table (`timestamp`, `category`, `merchant`, `is_financial`) updated incrementally at ingest and rebuilt in background when `PARSER_VERSION` or `rulesVersion` changes (preserving all `category_source = 'user'` rows).
- **Resumable Plain-Storage Migration & Backward-Compatible Reads** ([WorkbenchStore.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/WorkbenchStore.java)):
  - New writes (`WorkbenchDatabase.put`, `WorkbenchStore.saveTrip`) store plain bytes in `workbench.sqlite` (relying on Android's private app directory and OS-level file encryption).
  - `migrateLegacyEncryptedToPlain(...)` rewrites legacy encrypted `parts` rows in resumable 250-row verified batches in the background while keeping `WorkbenchDatabase.decodePayload(...)` active for any unmigrated rows.
  - Startup defers `BillNotifier.schedule(...)` and `ReviewBatch` until after the first Home frame and skips non-financial SMS (`ParsedSmsIndex.isFinancial`) during analytics.
  - External `.swb` backups remain passphrase-encrypted via [Vault.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/Vault.java).
- **UI Snapshot Cache** ([HomeSnapshot.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/HomeSnapshot.java)):
  - Stores aggregate Home metrics in `SharedPreferences("home_snapshot")` (only when PIN lock is off; cleared on PIN engage/lock) for instant first-frame rendering while `WorkbenchStore` loads in the background.
- **Tab Cache, Per-Month Invalidation & Off-Main Screen Preparation**:
  - [PreparedCache.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PreparedCache.java) holds bounded in-memory `Prepared` models (`maxPerGroup = 3` months) for `Today`, `Plan`, `Activity`, `Insights`, `Accounts`, `Balance History`, and `Deductions`, validated by `(screen, month, demo, scopeEpoch)`, `LocalDate`, and `ZoneId`, and cleared via `PreparedCache.clearAll()` when PIN lock engages.
  - [WorkbenchStore.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/WorkbenchStore.java) computes transactional `DirtyDelta` sets per `YearMonth` on writes so unaffected cached months stay valid; SQLite WAL reads (`monthSpendSummary`, `monthHasPersonalShares`, `readFinancialMessagesInRange`, `readPaged`) execute without holding `LOCK` once `sms-index` exists.
  - Pure-JVM background models ([InsightsModel.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/InsightsModel.java), [AccountsModel.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AccountsModel.java), [DeductionsModel.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/DeductionsModel.java)) plus `TodayScreenBinder`/`PlanScreenBinder`/`ActivityScreenBinder` compute all totals, reports, charts, and rows off the UI thread; [MainActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MainActivity.java) reuses the inflated shell (`buildShell()` vs `showPage()`), preserves per-tab scroll position, keeps stale views visible during background refresh (`contentSignature()` diff check), and warms current-month `Insights`/`Accounts`/`Activity` after Home renders without triggering full-archive `store.read()`.

---

## 2. Core Domain & Parsing Modules

- **SMS Ingestion & Archive**: [PhoneInbox.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PhoneInbox.java) (supports chunked progress & pause/resume), [Archive.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/Archive.java), [BankSmsScope.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/BankSmsScope.java), [StatementCsv.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/StatementCsv.java).
- **Transaction & Balance Parsing**: [FinanceSms.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/FinanceSms.java), [TransactionParties.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TransactionParties.java), [BankBalances.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/BankBalances.java), [CardAccounts.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CardAccounts.java), [CardBillingSummary.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CardBillingSummary.java).
- **Ledger, Categorization & Splits**: [Ledger.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/Ledger.java), [DailyLedger.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/DailyLedger.java), [AutoCategorizer.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AutoCategorizer.java) (with `assets/merchants.json` first-match-wins pipeline: `user` → `rule` → `merchant_list` → `keyword` → UPI `auto` heuristic, never overwriting `user`), [FinanceAdjustments.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/FinanceAdjustments.java), [CategoryReview.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CategoryReview.java), [ReviewBatch.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/ReviewBatch.java), [CategorySplit.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CategorySplit.java), [PeopleSplit.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PeopleSplit.java), [BulkCategorizer.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/BulkCategorizer.java).
- **Analytics & Planning**: [MonthAnalytics.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MonthAnalytics.java), [PaydayPlan.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PaydayPlan.java), [ExpenseForecast.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/ExpenseForecast.java), [MonthlyOutlook.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MonthlyOutlook.java), [SpendingReport.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/SpendingReport.java), [MoneyInsights.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MoneyInsights.java).
- **Trips**: [Trip.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/Trip.java), [TripBook.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TripBook.java), [TripExtras.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TripExtras.java), [TripReconciliation.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TripReconciliation.java), [ReceiptSplits.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/ReceiptSplits.java), [TripSpendChart.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TripSpendChart.java).

---

## 3. Optional Report Server

- [server/report_server.py](file:///c:/mobile/sms/sms-workbench/server/report_server.py): Standard-library Python 3 HTTP server (`127.0.0.1:8080`) accepting `POST /report` and `POST /categories` with bearer token auth (`SMS_REPORT_TOKEN`) and forwarding sanitized aggregates/hints to OpenAI Responses API or local Ollama (`127.0.0.1:11434`).

---

## 4. Build & Verification Commands

```powershell
# Java core, awareness, performance, mockup, and auto-categorization checks
javac -encoding UTF-8 -d $env:TEMP\workbench-check -sourcepath app/src/main/java checks/PerfCheck.java checks/AwarenessCheck.java checks/MockupFlowCheck.java checks/AutoCategorizeCheck.java
java -ea -cp $env:TEMP\workbench-check app.smsworkbench.PerfCheck
java -ea -cp $env:TEMP\workbench-check app.smsworkbench.AwarenessCheck
java -ea -cp $env:TEMP\workbench-check app.smsworkbench.MockupFlowCheck
java -ea -cp $env:TEMP\workbench-check app.smsworkbench.AutoCategorizeCheck

# Python server, entitlement, Room migration, and Init Caps casing tests
python -m unittest discover -s checks -p "check_*.py" -v

# Reusable 30,000-SMS XML generator
python checks/generate_30k_sms.py --out checks/out/sms_30k.xml --count 30000

# Android debug APKs (all 3 flavors)
.\gradlew.bat :app:assembleSideloadDebug :app:assemblePlayDebug :app:assemblePlayManualDebug
```

## Prepared Navigation Foundation

PreparedCache.clearEpoch rejects in-flight work that crosses a PIN clear. MainActivity keeps a separate eight-entry bound-view LRU keyed by destination and validates prepared identity plus immutable UI state before reuse. Both caches clear on lock; no bound model is stored on disk. Financial tabs can prepare from WorkbenchStore.readFinanceState or saved summary data without asking navigate to hydrate the full source inbox. Legacy delayed archive maintenance remains. No schema or backup format changes in this step. See docs/credit-card-programme.md for measured results and remaining gates.
