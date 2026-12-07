# Changelog

## 0.29.38

- Fix Balance After Commitments classifying credit card limits and card balances as bank balances (`TransactionParties`, `CardAccounts`, `BankBalances`), bumping `PARSER_VERSION` to 8 (`Room` schema `version = 12`) and `CALCULATION_VERSION` to 3.
- Gate `Accounts` on `summaryReady` / `balancesAndCardsReady` with an `Updating` pill during initial archive sync instead of blocking behind `loadingCards()` or `loadFullInboxAsync()`.
- Add Room migration `11 -> 12` storing indexed `transactions.account_label` and composite index `(is_financial, account_label, timestamp DESC, fingerprint ASC)` for O(1) recent-transaction lookups.
- Add SQL-indexed lock-free `HomeSummaryController.refreshBalancesAndCards` (`WorkbenchStore.readFastBalanceCardProjection`, `BankBalances.historyIndexed`, `CardAccounts.indexIndexed`) and `DeviceSecrets` `SecretKey` caching so cold visits without a saved `home_summary` open in ~105–126 ms on 30,000 SMS.
- Move `Accounts` and `Balance History` view-model preparation off the main thread (`AccountsModel` / `AccountsScreenBinder`), invalidate per account/card slice via `DirtyDelta`, warm at low priority after Home's first frame, and make expand/collapse and `Hide/Show Balances` toggles update strictly in place without full `render()`.
- Polish `Accounts` & subpage UI: align circular Back button with clean spacing before screen titles, surface Credit Card balance metrics immediately below detected spending above compact side-by-side `Card Detail` / `Billing Cycle` actions, and standardize Init Caps labels across `Accounts` and `Balance History`.
- Fix `MainActivity.computeInsightsPrepared` when `totalsSnapshot`/`cachedLedger` is ready before `archiveReady`, and add 30,000-SMS golden parity and `MainThreadSafetyCheck` regressions.

## 0.29.37

- Move wait-list alarm and Trip dialog Room writes off the main UI thread (`WaitListReceiver` via `goAsync()`/`BroadcastWork` and `TripActivity` worker).
- Fix Android 8–13 (`minSdk 26`) `NewApi` crashes across `AutoCategorizer` (`readAllBytes`), `CardPaymentPlan` / `MindfulProgrammeActivity` (`Stream.toList`), `FocusWidgetLayouts` (`RemoteViews` copy constructor), `MindfulProgrammeActivity` / `ParsingCoverageActivity` (`setAccessibilityHeading`), and `res/values-v27/themes.xml` (`windowLightNavigationBar`).
- Load deferred inbox/range data asynchronously before opening Check Before You Buy, Monthly Budgets, Reminder Calendar, Manage Categories, Search All, and Original Expense SMS; move `DailyScreen.results` filtering off the UI thread.
- Fix `WorkbenchStore.rebuildParsedIndex` `pageCache` lock race via `clearPageCache()`, clean up executors in `CategoryWidgetConfigActivity` and `QuickCashActivity`, guard `ProBilling.offer()` against failed Billing responses, align `server/report_server.py` socket timeout above upstream timeout, and clear all `:app:lintSideloadDebug` errors.
- Includes the tab-navigation cache, off-main binders, per-month `DirtyDelta` invalidation, shell reuse, and Credit Card / Mindful Programme improvements below.

## Unreleased - Credit Card Programme Phase 0(e)

- Reuse prepared tab pages and headers during navigation; update bottom navigation selection in place.
- Prepare Plan/Activity empty states and the Today card-bill fallback off the UI thread; replace loading copy with matching placeholders.
- Use the financial index for tab preparation and remove full-inbox requests from prepared tab navigation.
- Warm prepared tabs at idle with background-priority workers, and reject preparation that crosses a PIN lock.
- Extend five-bank golden checks and 30,000-SMS navigation measurements. Full programme completion and strict performance acceptance remain pending; see docs/credit-card-programme.md.

## Unreleased - Credit Card Programme Phase 0(d)

- Separate shell construction from page binding, retain tab/month scroll, and apply theme changes on Today.
- Add shell reuse and scroll restoration coverage to the synthetic 30,000-SMS navigation test.
- Record the inherited caching work and remaining programme gates in docs/credit-card-programme.md.

## Unreleased — Code Review Fixes

- Move the SMS provider checkpoint into Room and make sync restart safely after interruption without duplicating stored messages.
- Persist PIN retry limits, require the current PIN before removal, and refresh widget privacy on enable and removal.
- Bound background receiver work and keep sensitive values out of exception logs.
- Preserve existing Room and backup compatibility. Add migration, backup restore, and synthetic inbox regression checks.
- Restore the optional Home support reminder and keep the Balance After Commitments widget routed to Deductions.
- Keep previously loaded tab data visible during background refreshes. Prepare Activity groups off the UI thread and show payments in groups of 25. [30,000-SMS navigation test](docs/startup-benchmark.md#tab-navigation-with-30000-sms)
- Eliminate tab-navigation lag across 30,000+ SMS inboxes via shared bounded `PreparedCache` (cleared on day/zone changes and PIN lock), per-month `DirtyDelta` invalidation, off-main `InsightsModel`/`AccountsModel`/`DeductionsModel` workers, lock-free SQLite WAL aggregate queries, `MainActivity` `buildShell()`/`showPage()` reuse with per-tab scroll preservation, stale-while-revalidate rendering with layout-matched skeletons, and background current-month warm-up without full-archive loading.
- Align CI checks, validate edition manifests, make release artifacts traceable, and keep unsigned release candidates in draft.

See the [Code Review Report](docs/code-review-report.md) for commits and verification.

## 0.29.36

- Persist the first-frame Home snapshot on the saved-summary path, keep saved figures visible during automatic refresh, and make refresh retries silent background tasks.
- Treat future debit/charge notices as bills rather than completed expenses, including the HDFC Google Play E-Mandate format. Recognize DD/MM/YY reminder dates and upgrade the parser index so existing saved notices are reclassified automatically.


## Unreleased — performance and UX stabilization

- Removed the blocking startup inbox dialog. Home reads saved financial and action summaries, including upcoming commitments and review counts; financial refresh runs independently of full inbox hydration.
- Committed incremental SMS checkpoints with imported rows in SQLite, retained legacy checkpoint compatibility, added interruption handling, and avoided duplicate scheduled syncs.
- Replaced full-archive sorting fallbacks with indexed SQLite pages; added the non-destructive Room 6 → 7 composite-index migration.
- Updated only affected monthly totals/analytics, retained last saved figures on failure, and made summary invalidation durable across interruption.
- Displayed OTPs when unlocked with an opt-out, always hid OTP notifications on the lock screen, and retained authenticated, expiring one-tap copy.
- Unified financial notification cards and accessible fallbacks for debits, income, refunds, bills, transfers, and card repayments. Added payday-plan, card-balance, commitment, and confirmed refund-match actions.
- Added an optional low-balance threshold and coalesced widget refreshes using financial data; extracted projection, home, and refund responsibilities from MainActivity.
- Added Android storage/notification regression checks, summary action codec checks, SQLite query-plan tests, and 1k/10k/100k benchmark fixtures.

## 0.29.34

- Fixed credit card bill payment handling so bank-side CC payment SMS reduce the main bank account's estimated balance, update `Paid Since Statement` and `Estimated Bill Remaining` even without manual cycle configuration, and show `Opening Balance`, `Payment Received`, `Recent` spending, and `Closing Balance` in Card Activity.
- Redesigned **Review spending** into a 4-screen grouped batch workflow (Grouped Overview, Group Card, searchable Category Picker Bottom Sheet, and Completion Summary with `Undo Last Batch`).
- Upgraded **Manage Categories** with multi-select bulk deletion (`Select Unused`, `Invert Selection`, and `Move & Delete Selected`).
- Fixed the `UpiPaydayWidget` layout inflation (`<LinearLayout>` spacer) so the widget renders properly on Android launchers.

## 0.29.33

- Added a dark Workbench Rose default with rounded trip cards, a trip overview, spend-by-day breakdown, and direct review, add, settle, and report actions.
- Added traveler entry and split defaults during trip creation, payer selection for manual expenses, live foreign-currency previews, and shareable UPI settlement requests.
- Added persistent per-item receipt assignments and pro-rata tax/service allocation, with exact paise rounding and migration from older trip backups.
- Added an on-device alert center with read states and 30-day retention, unified notification preferences, lock-screen privacy, quiet hours, and notification category selection.
- Added opt-in bill/budget/unusual-spend prompts, active-trip expense prompts, weekly recaps, and snooze actions. Android schedules background delivery and may delay it.
- Refreshed transaction notifications with labeled actions and category suggestions; OTP copy always passes through the unlock flow.

## 0.29.32

- Added support for multiple spend allocations from the same category in category splits.
- Added automatic bank balance and payday date detection for Safe to Spend.
- Added Credit Card Safe to Spend daily allowance calculations based on max credit limit and billing cycle.
- Fixed home screen Safe to Spend widget updates and privacy states.

## 0.29.4

- Redesigned the credit-card widget around the estimated payment and due date, with a separate next-statement countdown.
- Redesigned Daily around today’s spending, with exact rupee and percentage comparisons, zero-baseline bars, and the category donut.

## 0.29.3

- Added one-row layouts to all widgets.
- Matched credit-card widget figures to Accounts and added statement and payment countdowns.
- Added category donuts, daily spending comparisons, and over-budget alerts to expanded spending widgets.

## 0.29.2

- Added a stacked layout for all widgets at 2×4 and a wide layout at 4×2.
- Added a separately controlled Credit cards widget for reported outstanding, today's spending, and the latest billed totals.

## 0.29.1

- Added a Daily spending widget with separate credit-card and UPI totals and a shortcut to today's transactions.
- Both widgets resize with the launcher and share the amount visibility setting and PIN privacy.

## 0.29.0

- Added a monthly Android home-screen widget for detected spending and identified income. Tap it to open Analytics. Amounts require opt-in and are hidden while a Workbench PIN is enabled.

## 0.28.2

- Added a dismissible Home card for optional support in sideload, with a Settings switch to turn reminders off.
## 0.27.1

- Added reported credit card limits, outstanding amounts, statements and recent card expenses to Accounts.
- Opening a saved trip uses the local archive. Use Refresh expenses to scan the phone inbox on demand.
- Added copy, number and link icons to SMS details with accessible tooltips.

## 0.27.0

- Added Play and permission-free Play release variants alongside sideload. See the Google Play release notes for package and signing setup.


## 0.26.6

- Redesigned transaction details with a merchant and amount summary, readable original SMS, and a menu for secondary actions.
- Recognized generic bank cards and transaction timestamps that use a colon between date and time.

## 0.26.5

- Grouped original expense SMS by date, added clear spacing between cards, and improved larger-text layouts and search controls.

## 0.26.4

- Updated the Reminder calendar with a responsive month grid, open and completed indicators, and a selected-day agenda.
- Added a monthly budget overview and category cards with spending progress, remaining or over-budget amounts, and direct edit and expense actions.
- Replaced the original-expense picker with a searchable, month-by-month SMS list. Opening a message keeps the list and its search in place.

## 0.26.3

- Home and Accounts estimate the current bank balance using later credits and debits matched to the same bank and account.
- A newer reported balance resets the starting point. Matching transaction references are counted once, and reported snapshots remain available in balance history.

## 0.26.2

- Reflowed Home so the latest available balance, monthly income and expenses, and shortcuts appear ahead of the balance chart.
- Made the Activity tab label fit and simplified daily transaction sections and filtering.
- Added When, From, To, Amount and Via fields using the information in each SMS. Dates fall back to SMS received when the transaction time is missing.

## 0.26.1

- Added an opt-in screenshot setting for Workbench and Trips.

## 0.26.0

- Added the Appearance screen with eight presets, custom accent, wallpaper colors, and four display modes.
- Added Home and Accounts and regrouped navigation into five primary destinations.
- Added account selection, balance privacy, a 7/30/90-day chart, and reported balance and transaction history.
- Added searchable daily transactions, method filters, sort, and opening and closing balances where a dated statement is available.
- Added selectable category bars and a donut chart and updated colors and controls across Workbench.


## Credit Card Programme — Phase 1 (2026-12-07)
Card Detail, Plan Payment, Part Paid and Check Before You Buy now use background prepared data. Responsive card widgets provide On Track, Due Soon, Locked and setup states. Total Outstanding is additive; existing bill, spend, balance and widget calculations are unchanged. Optional explicit posted fees, EMI counts and linked-refund follow-up are supported; inferred EMI interest schedules are omitted because SMS does not reliably disclose them. Payment reminders reserve zero additional funds and respect quiet hours. Card settings and pause items are backup safe. No new tables or migrations. Settings: marker (30%), APR (42%), cycle/limit/plan and explicit reminders. Native labels and 48dp controls use calm amber warnings. Global amount privacy covers screens, dialogs and notifications.
The user deferred all outstanding Phase 0 gaps. Phase 1 has no comparable pre-change card navigation measurement because these routes are new; the integration test verifies prepared content and all widget sizes/themes. The earlier navigation benchmark remains the baseline; no new performance claim is made.


## Phase 2 — Price In Goal Terms (2026-12-07)
Added optional hours of work, goal share/days and allowance share to card purchase checks, the pause sheet and waiting items. Work hours require a one-time income/hours confirmation (160 default); unreliable/missing denominators are hidden. Settings and optional debit notification line (off by default) live under Mindful Spending and are saved in the backup journal. No new tables, dependencies or changes to monetary calculations. New screen has no before-navigation comparator; worker loading and constant-time binding are retained. Named goals are supplied by Phase 3. Five-issuer shared fixture goldens cover optional/disabled perspectives.


## Phase 3 — Leaks, Autopays And Goals (2026-12-07)
Insights/Analytics and Weekly Recap open spending tools. Small purchases under a configurable 150 INR threshold require five purchases at a normalized merchant; current month is explicitly compared with the full previous month. Only canonical resolved SPEND rows count. Recurring candidates need three posted payments and two consistent weekly/monthly/quarterly/yearly gaps; show next expected date, annual estimate and price change. Sparse mandate notices without a reliable cadence are deliberately not projected. Still Using, Plan To Cancel and Not A Subscription are persisted. Cancellation reminders reserve zero additional funds; optional pre-renewal smart alerts use existing quiet hours and daily cap. Named goals in MindfulGoalStore link skipped waiting items, manual skips and one explicitly confirmed avoided renewal. Stable source keys prevent duplicate contributions; undoing a waiting skip removes its goal contribution. Savings progress never changes bank balances. All data uses existing journal/backup support; no new tables or migrations. Prepared cache includes day/month/revision/zone and waiting-item state, cleared on lock. No pre-existing route comparator or new navigation performance claim.

Explicit e-mandate/autopay notices with one unambiguous due date and an explicit cadence are also included. Mandates without cadence are left unprojected.


## Phase 4 — Local Parsing Coverage And Teaching (2026-12-07)
Settings and Insights show Understood N% Of Your Bank SMS with a masked-template drill-down. Denominator is financial-looking bank SMS, excluding OTPs/promotions; phone and saved sources are deduplicated, and archive-only scope is explicit without phone permission. One currency amount plus an explicit direction choice creates a literal local rule for future messages only, preserving historical totals and all built-in parses/user categories. Ambiguous multi-amount messages cannot be taught with one tap. Unknown merchants/reference formats can require separate literal rules; no broad inferred regex is generated. No background export or upload: only explicit Save Masked Template Text File through the system picker. Export allows common financial vocabulary only and strips identifiers/names/amounts. Entire feature is hidden and guarded on playManual.
New Room table user_parsing_rules, non-destructive migration 10 to 11, exported schema 11, actual-SQL Python preservation test and every-historical-version Room migration test. Rule journal data is included in existing SWB2 backups and mirrored into Room within store transactions; old backups restore with no rules. Parser version is 6; rule data participates in index rules-version invalidation, preserving user overrides. New screen is background prepared/cache keyed by revision/month/zone/day and provider progress. There is no prior equivalent screen measurement; integration timing is recorded separately rather than claiming a navigation improvement.

Final programme verification is documented in `docs/credit-card-programme-verification.md`. Final review added bounded widget-layout assertions, accessible widget action contrast, account-matched payment obligation lists and PIN dismissal for private financial dialogs. Existing financial calculation values remain unchanged.


## Integration With Main — 7 December 2026
Combined main `31dcc1b` with card programme `a2eb58a` in an isolated integration checkout. Conflict resolution retains main's newer navigation shell, content signatures, bounded Activity preparation, WAL reads/page-cache isolation and benchmark tests. The card programme's feature changes, privacy controls, Room v11 migration and backup handling are added to that foundation. No existing finance calculation algorithm is replaced during resolution. The combined tree is verified with Gradle regression tests, Python checks, checks/run_all.py --gradle, all three debug builds and connected sideload tests before main is advanced.
