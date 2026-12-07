# Performance and UX stabilization

Implementation for the supplied performance/UX review, based on 0.29.35. No version bump, signing key, publication, or change to the original provider SMS.

## Behavior

- Startup draws the saved Home state, then reads the persisted financial summary on a worker. Cache misses and stale summaries no longer create a modal loading dialog. A first import runs in the background with throttled progress and pause support. Missing data is shown as missing rather than fabricated sample money.
- Home prioritizes the last bank balance, safe-to-spend plan, today’s detected spending, configured card allowance, upcoming bills/EMIs, and pending spending review. Charts are deferred until after the initial useful view.
- `HomeSummaryController`, `FinancialProjection`, `HomeScreenController`, `HomeActionSummary`, and `RefundMatchController` separate projection, rendering, and refund workflow responsibilities from Activity orchestration. Existing screen controllers remain in place; MainActivity still owns navigation and several legacy screens.
- New SMS query by provider ID. Archive writes and `sync/provider-id` checkpoint commit in one Room transaction. Existing preference checkpoints are accepted as a migration fallback. An interrupted read does not commit a partial checkpoint; a failed transaction rolls back both records and checkpoint. Unchanged sync does not rewrite the archive. Foreground and scheduled sync serialize through the shared store lock.
- A durable dirty marker prevents a cache from appearing current after a crash between the database commit and preference revision persistence. Summary projection/save uses one consistent store snapshot. Changed months are recorded transactionally, so unrelated monthly totals and analytics can be retained. Parser/rule migrations and changed adjustments may require broader recomputation. Balance/card projections still rebuild from financial history when invalidated.
- Normal pagination uses SQLite LIMIT/OFFSET with deterministic timestamp/fingerprint ordering even when a full archive is in memory. Room migration 6 → 7 adds covering composite indexes for general, financial, and category/time pages. Legacy data/index migration is a one-time background path.
- OTP codes preserve leading zeros, are visible only in unlocked notification surfaces when enabled, and use secret lock-screen visibility regardless of financial notification settings. Workbench PIN protection keeps the preview masked. Copy still goes through the authenticated activity, checks expiry, uses the sensitive clipboard, and replaces the notification with a copied acknowledgement. Alert history never stores codes.
- Financial notifications share custom and accessible system layouts. Card repayments have no purchase debit sign, show available credit when reported, and explicitly say that payment is excluded from purchase spending. Salary, repayment, bill/EMI, and refund actions lead to the corresponding workflow. Refund matches require confirmation and reuse the existing review ledger. Existing unusual-spend, budget, trip, and bill-shortfall alerts remain opt-in. A low-bank-balance alert requires a user-set threshold; zero disables it.
- Widget work remains off the UI thread, reads financial data, reuses card projections within a refresh, and coalesces bursts of refresh requests. Privacy changes on the main thread still hide widget amounts immediately.

## Verification

Build commands (Android Studio JBR on Windows):

```powershell
.\gradlew.bat :app:assembleSideloadDebug :app:assemblePlayDebug :app:assemblePlayManualDebug :app:assembleSideloadRelease
```

CoreCheck, MockupFlowCheck, AwarenessCheck, HomeSummaryCheck, PaginationCheck, and AutoCategorizeCheck pass with assertions enabled. Eleven Python checks pass, including migration SQL and EXPLAIN QUERY PLAN checks that verify all three page orderings avoid a temporary sort.

The debug-only `ReviewRegressionReceiver` checks real Room pagination against the full archive, rollback of checkpoint plus data, incremental summary/full-projection parity, refund candidate/duplicate-link/net-spending checks, leading-zero OTP display, the display opt-out, lock-screen secrecy under the Show preference, and repayment notification semantics. It restores the synthetic inbox after its summary mutation check. Run only against a disposable test emulator:

```powershell
adb shell am broadcast -f 0x10000020 -n app.smsworkbench.reports/app.smsworkbench.ReviewRegressionReceiver
adb logcat -d -s SmsWorkbenchReview:I
```

The receiver also supports `--ez sync true`, and `--ez expect_unchanged true` after a process restart, to verify durable provider checkpoint reuse using synthetic emulator SMS.

Full Android lint reports 16 errors in untouched files (older API compatibility, RemoteViews copies, theme resources, tile launch API, a location-toast constant, and telephony feature declarations). These were not suppressed. All requested build variants and the sideload release build pass.

## Performance measurements

`checks/benchmark_startup.py` defaults to 1,000 / 10,000 / 100,000 synthetic messages. It seeds both financial and action summaries before cold-launch measurement. Run against a disposable emulator because seeding replaces the test app’s archive:

```powershell
python checks/benchmark_startup.py --serial emulator-5554 --counts 1000,10000,100000
```

Measurements below are emulator observations, not device guarantees. Missing/corrupt caches and first import still need background computation; saved data and navigation remain available. The sub-150 ms tab target and sub-500 ms OTP delivery target have not been established by a dedicated latency benchmark. Android controls heads-up display, notification size, background scheduling, and lock-screen presentation.

Latest completed cached-summary run on WorkbenchMockupQA (`sdk_gphone64_x86_64`, Android 17, sideloadDebug):

| Synthetic SMS | First frame | Usable Home | PSS at Home | Repeat launch |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 549 ms | 991 ms | 53.6 MB | 89 ms |
| 10,000 | 408 ms | 860 ms | 54.1 MB | 49 ms |
| 100,000 | 418 ms | 830 ms | 52.7 MB | 62 ms |

No full WorkbenchStore.read or InboxData construction was logged on these cache-hit launches. All three usable-Home results were under one second. The 1k first frame missed the proposed 500 ms target; an earlier 100k run also measured 614 ms first frame / 1,147 ms usable Home, so emulator variance remains significant. These timings do not establish a universal performance SLA. PSS is sampled at Home; it is not an instrumented high-water memory measurement despite the legacy runner column label.

Provider-sync integration was verified with a synthetic emulator SMS: the initial run advanced checkpoint to provider ID 8 and revision 22 → 23; an immediate repeat made no write. After force-stopping and recreating the app process, checkpoint remained 8 and revision stayed 23 → 23. Transaction rollback and incremental-summary parity also passed on the installed build.

## Tab Navigation & Off-Main Computation

To eliminate navigation lag when opening tabs on large inboxes (30,000+ SMS) without altering financial numbers or privacy rules:

- **Shared `PreparedCache` & Privacy:** Bounded in-memory cache (`maxPerGroup = 3` months) keyed by `(screen, month, demo, scopeEpoch)` with calendar-day and timezone validation, cleared on PIN lock engagement and when locking/backgrounding with PIN enabled (`HomeSnapshot.clear` + `PreparedCache.clearAll`).
- **Off-Main Pure Models:** Extracted `InsightsModel`, `AccountsModel`, and `DeductionsModel` so `Insights`, `Accounts`, `Balance History`, and `Deductions` run exclusively on background workers (`tabWorker`) while `Today`, `Plan`, and `Activity` compute via room-window / month-scoped `Prepared` records.
- **Per-Month `DirtyDelta` & Lock-Free WAL Reads:** Replaced global inbox-revision invalidation and 60s expiry with transactional `DirtyDelta` tracking per affected `YearMonth` + global flags. Added `SpendingDao` / `MonthSpendSummary` aggregate fast paths for `Insights`, and allowed `monthHasPersonalShares`, `readPaged`, and `readFinancialMessagesInRange` to read committed SQLite WAL snapshots without blocking behind `syncNewSms` once `sms-index` exists.
- **Shell Reuse & Stale-While-Revalidate:** Split `MainActivity.render()` into `buildShell()` (theme/PIN/locale/config) and `showPage()` (header/content/bottom-nav update with `NavTabItem` and per-tab `tabScrollY` preservation). Cached tabs paint immediately without modal loading flashes, validate updates by `contentSignature()`, show layout-matched skeleton bars on first miss, warm `Insights`/`Accounts`/`Activity` for the current month at background priority after the first Home frame, and defer full `WorkbenchStore.read()` hydration to raw-message screens (`Inbox`, Message Detail).

### 30,000-SMS Emulator Tab-Navigation Benchmark (`sdk_gphone64_x86_64`, Android 16, `sideloadDebug`)

All measurements below are from disposable emulator `emulator-5584` (`WorkbenchReview36`) seeded with 30,000 synthetic messages via `PerfBenchmarkReceiver`:

| Metric | Before | After |
| :--- | ---: | ---: |
| `am start -W` Cold Launch | 921 ms | 833 ms |
| Process → Home | 795 ms | 722–778 ms |
| Peak PSS (at Home) | 170.4 MB | 138.9 MB |
| Cold Start → First Tap `Insights` | Triggered `loadFullInboxAsync`: `WorkbenchStore.read()` 8,360.9 ms + `InboxData` 21,564.6 ms; `gfxinfo` 3/23 janky (13.04%), p95 101 ms, p99 121 ms | `ui_ms` 17.80 ms, `first_frame_ms` 20.36 ms (`archive_ready=false`); `gfxinfo` 4/46 janky (8.70%), p50 17 ms, p95 53 ms, p99 97 ms, Missed Vsync 0 |
| Warm Tab Cycling (`Today` / `Activity` / `Plan` / `Insights` / `Deductions`) | Warm `Today` `ui_ms` 106.74 ms; `gfxinfo` 14/106 janky (13.21%), Missed Vsync 1, p50 21 ms, p90 32 ms, p95 38 ms, p99 48 ms | `archive_ready=false` throughout: `Today` 4.28–14.47 ms, `Activity` 13.08–23.22 ms, `Plan` 6.81–8.27 ms, `Insights` 6.58–10.38 ms, `Deductions` 4.08 ms skeleton / 6.50 ms bound; `gfxinfo` 37/536 janky (6.90%), Missed Vsync 0, p50 19 ms, p90 30 ms, p95 34 ms, p99 44 ms; post-cycle PSS 138.3 MB |

Verification suite run after final code edits:
- `python checks/run_all.py` (16 standalone Java suites + Python unittest discovery)
- `python -m unittest discover -s checks -p "check_*.py" -v`
- `.\gradlew.bat test :app:assembleSideloadDebug :app:assemblePlayDebug :app:assemblePlayManualDebug --offline`
- `python checks/check_play_manifests.py`
- `.\gradlew.bat :app:connectedSideloadDebugAndroidTest` (including opt-in 30,000-SMS `TabNavigationTest` & `SmsSyncIntegrationTest`) and `python checks/device_review.py` on `emulator-5584`.

## 0.29.38 — Accounts Screen Performance & CC Balance Isolation

- **CC vs Bank Balance Classification (`PARSER_VERSION = 8`, `CALCULATION_VERSION = 3`):** Excluded credit card available limits and card balances from `BankBalances.history` (`CARD_LIMIT`, `NON_BANK_ACCOUNT_PREFIX`, `NON_BANK_CARD_MENTION`, `hasExplicitBankAccount`), keeping `CommitmentEngine` / Balance After Commitments scoped strictly to bank accounts.
- **Immediate `Accounts` Render & `"Updating"` Pill:** `Accounts` now renders directly from `home_summary` (`summaryReady`) or fast financial projection (`balancesAndCardsReady`), showing an `"Updating"` pill until `detailsReady` (`archiveReady` or indexed `transactions`), without triggering `loadFullInboxAsync()`.
- **Room `11 -> 12` Indexed `account_label` & Fast Cold Projection:** Added `transactions.account_label` and composite index `index_transactions_is_financial_account_label_timestamp_fingerprint` for `recentAccountFingerprints(accountLabel, 10)`. Cold visits with a missing `home_summary` use lock-free `WorkbenchStore.readFastBalanceCardProjection` + `BankBalances.historyIndexed` + `CardAccounts.indexIndexed` plus `DeviceSecrets` `SecretKey` caching to decrypt only targeted notices, daily reports, and recent movements instead of scanning or decrypting full history.
- **Off-Main `AccountsModel` & In-Place UI Toggles:** `AccountsScreenBinder` consumes immutable `AccountsModel.AccountsPrepared` slices (with per-account/per-card `DirtyDelta` reuse via `PreparedCache`), expands `Balance & Transaction History` / `Repayment History` / `Card Activity` lazily in place, and toggles `Hide Balances` / `Show Balances` without calling `render()`. Enforced via `check_main_thread_safety.py` and 30,000-SMS golden parity assertions in `MainThreadSafetyCheck`.

### 30,000-SMS Emulator Accounts Benchmark (`emulator-5586`, `WorkbenchCreditCard`, `sdk_gphone64_x86_64`, API 35, `sideloadDebug`)

Measured in `TabNavigationTest#accountsOpensFastShowsCorrectNumbersAndTogglesInPlace30k` on a 30,006-message inbox:

| Scenario | Before | After |
| :--- | :--- | :--- |
| Warm Saved Summary → `Accounts` First Paint | Triggered `loadFullInboxAsync()` (`store.read()` + `InboxData`), blocking behind full rebuild | **28–35 ms** (`ui_ms` 15.0–17.5 ms first bind / 5.0–6.6 ms warm, `first_frame_ms` 7.0–15.2 ms, `archive_ready=false`) |
| Cold Missing Summary → `Accounts` Data Bound | 6,731 ms (full inbox fallback) / 2,887 ms (`balance_card_fallback` decrypting 6,509 blobs: `read_ms=2187.0`, `balances_ms=169.5`, `cards_ms=483.3`) | **105–126 ms** (`balance_card_indexed total_ms=58.8–66.0 ms` decoding 6 targeted blobs, `archive_ready=false`) |
| In-Place Toggles (`Balance & Transaction History` / `Hide Balances`) | Called full `render()` and rescanned messages on UI thread | Expand **10–13 ms**, Hide/Show **1–2 ms** (zero content rebuilds) |
| Warm Reopen `Today` → `Accounts` | Recomputed inline (`CardBillingSummary.from` / `CardAccounts.estimate`) | **27–42 ms** (`reopen_ui_ms` 5–12 ms, `accountsEpoch` unchanged — zero recomputation) |
