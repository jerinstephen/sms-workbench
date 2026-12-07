# Complete Project Refactoring & Architecture Plan (Reviewed & Updated)

> **Review Status**: Audited against the live `sms-workbench` codebase (`app/build.gradle`, `app/src/`, `checks/`, `docs/`, and `project-knowlege/`). Corrected stale claims, added missing constraints and God Objects, aligned phases with the existing pure-Java / Android platform stack, and fixed the execution order so existing checks and pinned Android components do not break mid-refactor.

---

## 1. Current Baseline & Audit Findings

### Codebase Footprint
* **Main source (`app/src/main/java/app/smsworkbench`)**: **230** Java files in a single flat package (`app.smsworkbench`), plus flavor/test sources (**266** Java files total across `app/src/`):
  * `store` & `sideload`: `ProBilling.java` (1 file per flavor variant)
  * `debug`: 7 files (e.g., `AwarenessGallery`, `WidgetGalleryActivity`, regression receivers)
  * `test`: 20 JUnit regression wrappers (plus `../checks` configured as `test.java.srcDir`)
  * `androidTest`: 7 instrumentation tests
* **Primary Monoliths ("God Objects")**:
  * `MainActivity.java` (**7,181 lines**) — extends `GateActivity` (platform `android.app.Activity`), owns **6** `ExecutorService` instances (`worker`, `tabWorker`, `homeCardWorker`, `warmWorker`, `maintenanceWorker`, `smsExecutor`), an internal `ArrayDeque<QueuedTask> taskQueue`, lifecycle/navigation, backup/restore/CSV/import flows, settings/category/split dialogs, inbox selection/filtering, and `saveDailyInternal()` / `runBatchLabelSave()`.
  * `WorkbenchStore.java` (**2,261 lines**) — central lock/revision/delta coordinator (`LOCK`, `REVISION_LOCK`, `SMS_SYNC_LOCK`, `DirtyDelta`, `PAYEE_RULE_CACHE`, `pageCache`) plus SMS ingestion, transaction index updates, card/balance queries, and legacy encrypted-to-plain migration.
  * `TripActivity.java` (**1,834 lines**) — *(missing from original plan)* extends `GateActivity`, manages a 7-screen enum (`TRIPS`, `CREATE`, `OVERVIEW`, `REVIEW`, `SPLIT`, `SETTLE`, `REPORT`), its own `ExecutorService`, and inline view building/dialogs.
  * `CommitmentEngine.java` (**1,175 lines**) — pure-Java static calculator (`compute(...)`) combining commitment discovery, card liabilities, double-deduction prevention, matching, and monthly rollover.
  * Other large classes: `DeductionsScreenBinder`, `ActivityScreenBinder`, `DailyScreen`, `WidgetStateRepository`, `AccountsScreenBinder`, `CategoryExpensesPanel`, `PlanScreenBinder`, `AccountsModel`, `TodayScreenBinder`, and `WorkbenchDatabase` (517 lines — Room v12, 9 entities, 1 view, `Parts` & `SpendingDao`).

### Corrections to Original Plan
1. **Several "target extractions" already exist**:
   * `AppTasks.java` already provides bounded `ThreadPoolExecutor` lanes (`EXECUTOR` and `JOB_EXECUTOR`), though `MainActivity` and `TripActivity` still create their own `ExecutorService` pools.
   * `CommitmentsRepository`, `CardProgrammeRepository`, `CoverageRepository`, `MindfulProgrammeRepository`, `WidgetStateRepository`, `WorkbenchTripStorage`, `TripBook`, `HomeSummaryController`, `HomeActionSummary`, `SalaryDetector`, and `TransferDetector` already exist.
   * `AutoCategorizer` already takes `InputStream` (`loadDictionary(InputStream in)`) and has **zero** `Context` or `AssetManager` dependencies.
   * `CommitmentEngine` is already pure-Java with **zero** `Context` or SQLite dependencies (already tested off-device by `CommitmentsWidgetCheck`). Its problem is internal size/cohesion, not SQLite coupling.
   * `InsightsModel`, `AccountsModel`, `DeductionsModel`, and the `*ScreenBinder` classes (`TodayScreenBinder`, `PlanScreenBinder`, `ActivityScreenBinder`, `InsightsScreenBinder`, `AccountsScreenBinder`, `DeductionsScreenBinder`, `ForecastScreenBinder`) already use background `prepare(...)` → immutable `Prepared` records + `PreparedCache` rather than blocking the UI thread.
2. **Tech Stack Reality (`app/build.gradle`)**:
   * The app uses **Java 17**, **platform `android.app.Activity`** (`GateActivity`), **Room 2.6.1**, **WorkManager 2.9.1**, and **Play Billing 8.3.0** (on `play`/`playManual`).
   * There is **no** `androidx.appcompat`, `androidx.fragment`, `androidx.lifecycle:lifecycle-viewmodel`, `androidx.datastore`, Material `BottomSheetDialogFragment`, Hilt/Dagger, or Kotlin in `app/build.gradle`.
   * Under project rules, the refactor must stay on the **existing tech stack** (Controller/Presenter + immutable `Prepared` state holders + custom `View`/Binder classes) unless new dependencies are explicitly approved.
3. **Hard Structural Constraints (`checks/` & Android Manifest)**:
   * **Pure-JVM Check Harness (`checks/run_all.py`)**: Compiles `checks/*Check.java` using raw `javac -sourcepath app/src/main/java` with **no Android SDK or Room jars** on the classpath, and runs `app.smsworkbench.<Suite>`. Additionally, `checks/check_widgets_audit.py` enforces that `PURE_JAVA_FILES` (`WidgetType`, `WidgetStateRepository`, `CommitmentModels`, `CommitmentEngine`, `SalaryDetector`, `CommitmentsSnapshotCodec`, `NeedsYouResolver`, `ManualCash`) contain zero `android.*` or network imports.
   * **Manifest & Pinned Widget Contracts (`checks/manifest_contract.json`, `checks/check_play_manifests.py`, `res/xml/shortcuts.xml`)**: Exported components (`MainActivity`, `CategoryWidgetConfigActivity`, `CheckBuyTileService`, `FinanceAlerts`) and all **19 widget `AppWidgetProvider` classes** are locked by FQCN in `app.smsworkbench.*`. Moving widget/launcher FQCNs breaks pinned user widgets on upgrade and fails CI manifest checks.
   * **XML Custom Views & ProGuard**: Layouts reference `<app.smsworkbench.MoneyTextView>`, `<app.smsworkbench.WorkbenchCardView>`, etc., and `app/proguard-rules.pro` references `app.smsworkbench.WorkbenchDatabase*` and `BuildConfig`.
   * **Python Static Audits (`checks/check_*.py`)**: `check_main_thread_safety.py`, `check_sms_sync.py`, `check_commitments_widget.py`, `check_performance_storage.py`, `check_teaching_migration.py`, and `check_widget_security.py` read hardcoded `app/src/main/java/app/smsworkbench/*.java` paths and assert exact method/pattern contracts (e.g., lock-free UI fast paths).
   * **Implication**: Doing a big-bang package move in **Phase 1** (as originally planned) would break every static check, pure-JVM harness, XML layout, and manifest contract before any real decoupling occurs. **Decompose first; move internal packages incrementally afterward.**

---

## 2. Target Architecture (Aligned with Existing Stack)

The codebase will be cleanly separated into four logical layers while respecting the **Pure-JVM boundary** required by `checks/run_all.py` and `check_widgets_audit.py`:

```mermaid
flowchart TD
    subgraph UI["UI / Presentation Layer (Activities, Binders, Widgets, Views)"]
        UI_ENTRY["Entry Points & Manifest Components (app.smsworkbench.*)"]
        UI_CTRL["Screen Controllers & Dialog Coordinators"]
        UI_BIND["ScreenBinders & Custom Views"]
        UI_WIDGET["19 AppWidgets & Renderers"]

        UI_ENTRY --> UI_CTRL
        UI_CTRL --> UI_BIND
        UI_WIDGET --> UI_CTRL
    end

    subgraph DOMAIN["Pure-JVM Domain Layer (Zero Android/Room Imports)"]
        UC_COMM["Commitment Calculators & Use Cases"]
        UC_CAT["AutoCategorizer & BulkCategorizer"]
        UC_LEDGER["SpendingLedger, DailyLedger, Models"]

        UI_CTRL --> UC_COMM
        UI_CTRL --> UC_CAT
        UC_COMM -.-> UC_LEDGER
        UC_CAT -.-> UC_LEDGER
    end

    subgraph DATA["Data & Persistence Layer"]
        REPO_ARCH["Ledger / SmsArchive Repository"]
        REPO_RULES["PayeeRule & Journal Repository"]
        REPO_COMM["Commitments / Card / Coverage / Trip Repos"]
        BACKUP["Backup & Import/Export Coordinator"]
        DB["WorkbenchDatabase (Room v12) & Prefs"]

        UI_CTRL --> REPO_ARCH
        UI_CTRL --> REPO_COMM
        UI_CTRL --> BACKUP
        REPO_ARCH --> DB
        REPO_RULES --> DB
        REPO_COMM --> DB
        BACKUP --> DB
    end

    subgraph CORE["Core Infrastructure"]
        EXEC["AppTasks / AppExecutors (Bounded Lanes)"]
        LOG["SafeLog & Security (PinSecurity, Vault)"]

        UI_CTRL --> EXEC
        REPO_ARCH --> EXEC
        BACKUP --> LOG
    end
```

### Target Package Layout (Applied Incrementally in Phase 5)
Android manifest entry points, widgets, and XML-referenced views remain in `app.smsworkbench` (or use explicit manifest/XML updates if ever relocated), while internal classes move incrementally once their public contracts are established:

```text
app.smsworkbench
├── MainActivity, TripActivity, GateActivity, AlertsActivity, CardProgrammeActivity, ...
├── *Widget, CheckBuyTileService, FinanceAlerts, BillNotifier, ... (Manifest-pinned components)
├── MoneyTextView, WorkbenchCardView, PaceRingView, ... (XML-referenced custom Views)
│
├── core/                   # App-wide infrastructure
│   ├── executors/          # AppTasks / AppExecutors, TaskQueue / BackgroundDispatcher
│   ├── utils/              # MoneyFormat, SafeLog, AmountStyle
│   └── security/           # DeviceSecrets, PinSecurity, PinHash, Vault
│
├── data/                   # Android persistence & I/O
│   ├── db/                 # WorkbenchDatabase, Entities, DAOs, Migrations
│   ├── repository/         # LedgerRepository, PayeeRuleRepository, DailyJournalRepository,
│   │                       # CommitmentsRepository, CardProgrammeRepository, CoverageRepository,
│   │                       # MindfulProgrammeRepository, WidgetStateRepository, WorkbenchTripStorage
│   ├── sync/               # PhoneInbox, PhoneInboxScanner, SmsSyncCoordinator
│   └── backup/             # BackupCoordinator, Archive, ScheduledBackups, StatementCsv
│
├── domain/                 # Pure-JVM only (NO android.* or androidx.* imports)
│   ├── models/             # Ledger, FinanceSms, FlowType, PayeeRule, CommitmentModels, Trip
│   ├── categorization/     # AutoCategorizer, BulkCategorizer, CategoryReview, TeachingRuleStore
│   ├── commitments/        # CommitmentEngine split: CommitmentMatcher, CardLiabilityCalculator,
│   │                       # DoubleDeductionResolver, RolloverCalculator, SalaryDetector
│   └── analytics/          # SpendingLedger, MonthAnalytics, PaydayPlan, ExpenseForecast, TransferDetector
│
└── feature/                # Feature controllers, Prepared models, ScreenBinders, Dialog coordinators
    ├── dashboard/          # HomeSummaryController, HomeActionSummary, MainNavigationController
    ├── today/              # TodayScreenBinder, Pace/Pause/SetPace binders
    ├── activity/           # ActivityScreenBinder, DailyScreen, InboxController, FilterCoordinator
    ├── plan/               # PlanScreenBinder, DeductionsScreenBinder, DeductionsModel
    ├── insights/           # InsightsScreenBinder, InsightsModel, CategoryExpensesPanel
    ├── accounts/           # AccountsScreenBinder, AccountsModel, BankBalances, CardAccounts
    ├── trips/              # TripScreens (Overview/Review/Split/Settle/Report), TripReportBinder
    └── dialogs/            # CategoryDialogCoordinator, SplitDialogCoordinator, BackupDialogCoordinator
```

---

## 3. Major Refactoring Targets

### Target A: `MainActivity` (7,181 lines) & `TripActivity` (1,834 lines)
* **Current State**:
  * `MainActivity` owns 6 `ExecutorService` pools, `taskQueue`, navigation/shell routing, `PreparedCache` management, inbox filtering/selection, all edit/split/category/settings/backup dialogs, CSV/SMS/`.swb` import-export orchestration, and `saveDailyInternal()` / `runBatchLabelSave()`.
  * `TripActivity` mixes 7 screen modes (`TRIPS`, `CREATE`, `OVERVIEW`, `REVIEW`, `SPLIT`, `SETTLE`, `REPORT`), async loading, and inline UI construction in one 1,834-line file.
* **Resolution**:
  * Extract `taskQueue` and pool management into shared `AppExecutors` / `TaskQueueRunner` (backed by `AppTasks`).
  * Extract `saveDailyInternal()`, `runBatchLabelSave()`, and optimistic `DirtyDelta` / `PreparedCache` invalidation out of `MainActivity` into a dedicated `JournalMutationCoordinator` / repository action.
  * Extract backup/restore/CSV/statement/JSON import-export flows (and `onActivityResult` file-picker logic) into `BackupCoordinator`.
  * Extract dialog groups (`CategoryDialogCoordinator`, `SplitDialogCoordinator`, `SettingsDialogCoordinator`, `OnboardingCoordinator`) and `InboxController` out of `MainActivity`.
  * Split `TripActivity`'s 7 screens into `*ScreenBinder` + state-holder classes matching the main screen pattern (`TodayScreenBinder`, `InsightsScreenBinder`, etc.).

### Target B: `WorkbenchStore` (2,261 lines)
* **Current State**: Already delegates trip overrides to `WorkbenchTripStorage` and uses `REVISION_LOCK`, `LOCK`, `SMS_SYNC_LOCK`, and `DirtyDelta`, but still combines transaction indexing, paged SQLite reads, card/balance metadata queries, payee rule caching, daily journal persistence, and legacy plain-storage migration in one class.
* **Resolution**:
  * Keep `WorkbenchStore` as a stable facade during migration so `check_main_thread_safety.py`, `check_sms_sync.py`, and existing callers remain valid while internals move behind focused repositories:
    * `LedgerRepository` (paged reads, financial queries, `SpendingDao` aggregates)
    * `DailyJournalRepository` (`putDailyOnly`, `DailyLedger` persistence, `DirtyDelta` emission)
    * `PayeeRuleRepository` (`PAYEE_RULE_CACHE` lock-free UI peek + persistence)
    * `SmsSyncCoordinator` (provider scans under `SMS_SYNC_LOCK`, atomic checkpoint + `Parts` commits)
    * `LegacyMigrationService` (`migrateLegacyEncryptedToPlain` resumable batches)

### Target C: Pure-JVM Domain Engines (`CommitmentEngine` at 1,175 lines, `DailyScreen` / `SpendingLedger`)
* **Current State**: `CommitmentEngine` is already pure-JVM (no SQLite/`Context` dependencies) and `CommitmentsRepository` already caches/persists its output, but `CommitmentEngine.compute(...)` is a 1,175-line monolith handling multiple distinct financial rules.
* **Resolution**:
  * Decompose `CommitmentEngine` into cohesive, single-purpose pure-JVM collaborators (`CommitmentMatcher`, `CardLiabilityCalculator`, `DoubleDeductionResolver`, `RolloverCalculator`) while preserving `CommitmentEngine.compute(...)` as the top-level orchestrator and keeping zero Android imports.

### Target D: `ScreenBinder` & Dialog Standardization
* **Current State**: Most primary tabs already have `Prepared` immutable models + `prepare(...)` off-main-thread. Remaining raw UI mutations and inline `AlertDialog` builders live in `MainActivity`, `DailyScreen`, `CategoryExpensesPanel`, `PaymentSheetBinder`, and `TripActivity`.
* **Resolution**:
  * Standardize remaining screens and sheets on the existing `Model` (`prepare()` returning immutable `Prepared` state) + `ScreenBinder` (`bind(View, Prepared, ActionsListener)`) pattern, preserving `contentSignature()` diff checks, `PreparedCache.clearEpoch()` PIN-clear safety, and Init Caps string resources (`check_casing.py`).

---

## 4. Phased Execution Plan (Strangler Pattern)

Every phase must leave the app compiling across all 3 flavors (`sideload`, `play`, `playManual`) and passing `python checks/run_all.py` and `.\gradlew.bat test`.

### Phase 0: Baseline & Guardrails (Pre-Work)
1. Run baseline checks: `python checks/run_all.py`, `python checks/check_play_manifests.py`, `.\gradlew.bat test :app:assembleSideloadDebug :app:assemblePlayDebug :app:assemblePlayManualDebug`.
2. Record the list of `checks/check_*.py` structural assertions and `PURE_JAVA_FILES` so each extraction updates affected tests in lockstep rather than breaking CI silently.

### Phase 1: Threading & Task Queue Consolidation
1. Expand `AppTasks` into `AppExecutors` with explicit bounded lanes (UI-triggered task serial lane, tab preparation pool, background job lane, SMS sync lane) and lifecycle cancellation helpers.
2. Extract `MainActivity`'s `ArrayDeque<QueuedTask> taskQueue` / `drainTaskQueue()` into a reusable `TaskQueueRunner` with explicit callback/error-surface hooks (preserving `PrivacyDialog` error reporting and `busyBar` state).
3. Replace the 6 raw `ExecutorService` fields in `MainActivity` and 1 `ExecutorService` in `TripActivity` with `AppExecutors` / lifecycle-scoped handles.

### Phase 2: `WorkbenchStore` & Backup/Import Extraction
1. Extract `BackupCoordinator` (handling `.swb` export/restore, statement CSV import, JSON export, SAF `Intent` results, and `Vault`/`Archive` orchestration) out of `MainActivity`.
2. Extract `JournalMutationCoordinator` (`saveDailyInternal()`, `runBatchLabelSave()`, incremental `CommitmentsRepository` recomputation, `DirtyDelta` + `PreparedCache` invalidation) out of `MainActivity`.
3. Split `WorkbenchStore` internals behind its existing methods into `DailyJournalRepository`, `PayeeRuleRepository`, `LedgerQueryRepository`, `SmsSyncCoordinator`, and `LegacyMigrationService`, preserving `LOCK`, `REVISION_LOCK`, `SMS_SYNC_LOCK`, and lock-free UI fast paths (`PAYEE_RULE_CACHE.peekCopy()`).

### Phase 3: Pure-JVM Domain Decomposition
1. Split `CommitmentEngine` (1,175 lines) into focused pure-JVM classes (`CommitmentMatcher`, `CardLiabilityCalculator`, `DoubleDeductionResolver`, `RolloverCalculator`) with unit/check coverage for each sub-component.
2. Audit `DailyScreen` and `SpendingLedger` to separate pure-JVM calculation/grouping logic from Android `View` rendering.
3. Verify `python checks/run_all.py` (raw `javac` without Android SDK) and `check_widgets_audit.py` (`PURE_JAVA_FILES`) pass with zero Android imports leaked into domain classes.

### Phase 4: `MainActivity` & `TripActivity` UI Decomposition
1. Extract `MainNavigationController` (tab shell, `showPage()`, scroll-position preservation, `PreparedCache` warming/eviction, theme hash tracking) from `MainActivity`.
2. Extract `InboxController` (inbox paging, search, grouping, filter state, multi-select actions) and dialog coordinators (`CategoryDialogCoordinator`, `SplitDialogCoordinator`, `SettingsDialogCoordinator`, `OnboardingCoordinator`) from `MainActivity`.
3. Decompose `TripActivity` (1,834 lines) into per-screen `Model` + `Binder` classes (`TripListBinder`, `TripOverviewBinder`, `TripSplitBinder`, `TripSettleBinder`, `TripReportScreenBinder`) while keeping `TripActivity` as the thin `GateActivity` host.
4. Keep all manifest-declared `Activity` / `Service` / `Receiver` / `Provider` / 19 `*Widget` classes and XML-referenced custom `View`s in `app.smsworkbench`.

### Phase 5: Incremental Package Modularization (Syncing Checks & Tests)
1. Once classes are decoupled behind clear `public` APIs, move **pure-JVM domain** classes into `app.smsworkbench.domain.*` and **data/core** internals into `app.smsworkbench.core.*` / `app.smsworkbench.data.*` / `app.smsworkbench.feature.*` one slice at a time.
2. In the same commit as each package move:
   * Update imports/paths in `checks/*Check.java`, `checks/check_*.py`, `app/src/test`, `app/src/androidTest`, `app/src/debug`, `app/src/store`, `app/src/sideload`, and `app/proguard-rules.pro`.
   * Keep `app.smsworkbench` manifest components and widget receivers in the root package (or only relocate internal views after updating XML layouts).

### Phase 6: Optional Tech-Stack Evolution (Gated on Explicit Approval)
Any deviation from the current Java 17 + platform `Activity` + Room + WorkManager stack requires **explicit user approval** before adoption:
* **Jetpack `ViewModel` / `Lifecycle` / `Fragment`**: Would allow surviving configuration changes natively (`MainActivity` currently uses `android:configChanges="orientation|screenSize|keyboardHidden"`), at the cost of adding `androidx.lifecycle` / `androidx.fragment` dependencies.
* **Dependency Injection (Hilt/Dagger)** or **Manual Constructor Injection Container**: Manual `AppContainer` constructor injection achieves testability with zero new dependencies; Hilt/Dagger can be evaluated later if approved.
* **Kotlin Migration**: Can proceed incrementally after Java boundaries are clean, noting that pure-JVM `checks/run_all.py` (raw `javac`) would need to transition fully to Gradle (`checks/run_all.py --gradle`).

---

## 5. Rules Compliance Check

| Rule | Status | Notes |
|------|--------|-------|
| 1. Init Caps used in all UI text | ✅ | Plan preserves existing `res/values` string externalization and `checks/check_casing.py` Init Caps enforcement. |
| 2. Plan Mode — no code changed yet, awaiting approval | ✅ | Only the planning document (`refactoring_plan.md`) was updated; no application or test source files were modified. |
| 3. No silent assumptions — all assumptions listed | ✅ | Assumptions documented explicitly: manifest/widget FQCNs stay in `app.smsworkbench` to avoid breaking pinned widgets and `manifest_contract.json`; pure-JVM domain classes remain Android-free for `checks/run_all.py`. |
| 4. Hybrid DB CI/CD & developer guidelines followed | N/A | Project is an Android Room SQLite app (`WorkbenchDatabase` v12), not a Supabase/PostgreSQL project. |
| 5. No data changes without approval | N/A | No Supabase or live database data modified. |
| 6. No public schema tables without RLS | N/A | Local Android Room database only. |
| 7. Supabase functions in public schema | N/A | No Supabase backend in this repository. |
| 8. Location context respected | N/A | No multi-tenant location scope; existing Android location permission/feature boundaries preserved. |
| 9. Existing tech stack only — no new libraries | ✅ | Removed unapproved dependencies (`ViewModel`, `Fragment`, `BottomSheetDialogFragment`, `DataStore`, `Hilt`, `Kotlin`) from Phases 1–5 and moved optional stack changes to Phase 6 gated on explicit approval. |
| 10. User feedback/notifications planned | ✅ | Phase 1 & 2 preserve `busyBar`, `PrivacyDialog` error dialogs, and user toast/feedback notifications during task/mutation extraction. |
| 11. No large limits or frontend filtering/sorting/aggregation | ✅ | Phase 2 preserves `WorkbenchDatabase` indexed Room queries, `SpendingDao` SQL aggregations, and paged `readPaged(...)` fetches. |
