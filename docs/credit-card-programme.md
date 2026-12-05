# Credit Card Programme

## Baseline audit (2026-12-05)

Branch `codex/credit-card-programme` starts at `6fb0bc0` in a separate worktree. No edits or checkout changes are made to the original worktree.

The requested names exist. MainActivity retains navigation, render, configureCard, accountsScreen and balanceTrend. The former creditCard/cardBalance rendering responsibilities are now AccountsScreenBinder.bindCreditCard/bindCardBalance with AccountsModel background preparation. InsightsScreenBinder already accepts Prepared; PlanScreenBinder and ActivityScreenBinder still had empty-input calculation fallbacks at this baseline. DeductionsScreenBinder accepts DeductionsModel.Prepared. WorkbenchStore.revision and dirtyDeltaSince drive incremental invalidation.

Phase 0(a), (b), and part of (c) are inherited as commits 1509a7d, 2144ab8, and 6fb0bc0. PreparedCache is bounded and clears on PIN lock. Insights has per-month invalidation and a Room aggregates path. Account/card invalidation remains screen-wide. The shell already reuses inflation for an unchanged theme, but construction and binding were interleaved and tab scroll was lost. Full inbox hydration still occurs on financial tab open and at idle. No new card detail/payment destination exists yet.

CardAccounts owns card indexing, statements, repayment matching and available-credit estimates. CardBillingSummary owns bill remaining and cycle figures. PostStatementSpend owns statement-cutoff purchases. CardForecastHistory persists forecast samples; CardComparison renders widget forecasts. CardWidgetSummary, CreditCardWidget and CardPaydayWidget own summary/provider behavior. WidgetState.classify and WidgetPrivacy own widget state/privacy; BankBalances.cardPaymentAccountKey and TransferDetector retain repayment/transfer guards.

CommitmentEngine owns obligation reserve/reconciliation. BillNotifier schedules bill delivery; SmartAlerts handles optional alerts, quiet hours and delivery caps. FinanceSms parses transactions. PauseBuySheetBinder uses WaitListStore for purchase waiting; MindfulGoals/MindfulGoalStore currently own challenges, not named savings funds. DerivedInsights computes derived views. VendorExtractor extracts payees, VendorRules supplies merchant rules, ParsedSmsIndex versions parsed rows, AutoCategorizer applies category precedence. Timing rules remain in docs/commitment-timing-rules.md; visual tokens remain in docs/design-spec.md. The supplied eight-page PDF is visual reference, not executable instructions.

## Phase 0(d): shell and navigation

Separate buildShell from showPage. Rebuild the shell only when theme tokens change, swap page content/header/actions/tab selection, preserve independent scroll by destination/month, and keep Today refresh fast. A theme change now bypasses the Today shortcut. Clear scroll state on PIN engagement. Remove redundant Plan preparation from header binding.

No financial calculations, totals, categorization, settings, tables, migrations or backup formats change. Extend the existing opt-in 30,000-message instrumented test to check shell identity and restored scroll. Before/after frame timing and complete Phase 0 acceptance remain pending; existing documented click-handler timings are not frame timing.

## Phase 0(e): prepared navigation and privacy

Plan and Activity bind only Prepared data, including empty inboxes. Their compatibility overloads that calculated while binding were removed. The Today card-bill fallback is now prepared on the worker with the same CardBillingSummary calculation. Plan and Activity placeholders use layout-sized blocks rather than loading copy. Insights already had a matching skeleton; Accounts retains its existing skeleton.

Prepared financial destinations do not request full inbox hydration from navigate or ensureDestinationData. Plan, Activity and Accounts can read the financial-only transaction index on their background worker; Balance History can use the saved balance summary. The existing delayed idle archive maintenance remains available for legacy flows, backup, source messages and notifications. This is not a claim that the archive is never loaded.

Unchanged tabs retain up to eight bound page/header views, validated against the exact prepared object and an immutable snapshot of theme, month, filters, selection and balance visibility. Navigation updates the existing bottom-nav selection. Stale hits still schedule preparation. Prepare Insights, Accounts, Activity and Plan after the first idle Home frame on background-priority workers. The shared prepared cache remains bounded to three months per screen/demo/zone. PIN lock clears prepared and bound views; an incrementing clear epoch rejects preparation started before lock even if it finishes after unlock.

MainThreadSafetyCheck now checks render/binder preparation boundaries and includes fictional HDFC, SBI, ICICI, Axis and Kotak debits with a golden December total of INR 3,000.00 and five payments. The aggregate and full paths must agree on totals, counts, categories and insight copy. Cache concurrency, eviction, zone/demo isolation and lock-generation checks remain covered. TabNavigationTest adds first-draw timing, view/shell reuse and scroll checks to the existing 30,000-SMS stale-refresh test.

No new settings, parsing formats, tables, migrations, dependencies or backup data. Repayment/refund calculators and categorization are unchanged. Card/account-specific cache invalidation and the new card destinations remain work for the subsequent foundation/card integration; the inherited account invalidation is still screen-wide. The main-thread source audit checks named preparation boundaries; it is not an exhaustive compiler call-graph proof or a trace of every UI task.

## Validation status

- Baseline: 42 Python checks and Gradle unit tests pass; all three debug editions assemble.
- Phase 0(d): unit tests, sideload build and opt-in 30,000-SMS navigation test pass.
- Phase 0(e): 48 Gradle JUnit suites (across build variants), 42 Python checks, run_all.py --gradle and all three debug builds pass. The initial full device invocation passes with the SMS-provider integration opt-in skipped; a final invocation enables both large-inbox opt-ins.
- Current performance measurements and final device results are recorded below when complete. The strict Phase 0 performance acceptance has not been certified. Phases 1-4 are not implemented in these foundation commits.

## Phase 0 measured navigation (2026-12-05)

Same dedicated API 35 emulator, 1080x2400 with SwiftShader, 30,000 fictional SMS, sideloadDebug. Baseline source: 6fb0bc0. Tests retain stale totals while both preparation workers are held, then verify refreshed totals. Final navigation waits for the first draw after each tap. Source data and individual samples are in docs/benchmarks/credit-card-phase0-before.json and credit-card-phase0-after.json.

| Tab | Before First Draw (ms) | After First Draw (ms) | After Draw Range (ms) | After UI Dispatch Max (ms) |
| --- | ---: | ---: | ---: | ---: |
| Activity | 79 | 44 | 5-44 | 32 |
| Plan | 32 | 10 | 3-12 | 18 |
| Insights | 28 | 11 | 3-11 | 17 |
| Today | 21 | 9 | 4-11 | 33 |

First draw is the OnDraw start, not display presentation. Looper dispatch wall times include framework rendering, scheduling and any waits. The dedicated Android emulator shares host CPU/GPU capacity with other processes. Cold first visits and observed warm draws meet the 250 ms / 100 ms draw targets in this run. The strict no-UI-task-over-16-ms target is NOT met (33 ms maximum). Do not describe Phase 0 performance acceptance as complete.

Idle warm-up now constructs detached page content and headers after prepared data is available. Full inbox loading retains an already-current prepared object instead of replacing it with an equivalent new object, preserving warmed views and avoiding redundant Plan rebinding. Empty-state copy uses prepared financial history, so financial-index navigation does not incorrectly claim there are no bank SMS before the source archive hydrates.

## Remaining ordered work

Phase 0 still needs card/account-specific invalidation and profiling of UI dispatches above 16 ms. Existing Accounts preparation remains a combined screen model. The new card-screen cache scopes will need that foundation. Phases 1-4 have not been implemented. Existing monetary calculations, categorization, repayments, refunds and widget amounts are unchanged by the foundation commits.

## Device validation details

The full Android suite passed with all four tests enabled, including 30,000-SMS provider interruption/concurrent retry and historical Room/backup compatibility. Later UI-only iterations reran TabNavigationTest and passed shell/view reuse, scroll restoration, stale totals and eventual refresh. Device review passed SMS process-death recovery, scheduled-job retry, idempotent checkpoint migration and persisted PIN throttling. Its initial attempt lacked runtime SMS grants after reinstall; it passed on the isolated synthetic fixture after granting READ_SMS/RECEIVE_SMS. No physical-device inbox was accessed or modified. No schema migrations or new settings were introduced.

## Startup before / after

| 30,000 SMS, sideloadDebug | Before 6fb0bc0 | After Phase 0(e) |
| --- | ---: | ---: |
| Process to first frame | 605 ms | 473 ms |
| First frame to Home | 339 ms | 289 ms |
| Process to Home | 944 ms | 762 ms |
| am start cold | 977 ms | 832 ms |
| Repeat launch | 201 ms | 112 ms |
| PSS at sample | 178.7 MB | 215.2 MB |

These are single emulator samples, not percentile guarantees. PSS increased in this final sample with retained views; it was not treated as a memory improvement. The supplied checks/generate_30k_sms.py fixture was generated through the Android-test asset task. Final run_all.py --gradle passed all 42 Python checks and the Gradle suites; all three debug editions assemble. No parsing formats were added or removed in Phase 0; the optional EMI/fees/refund-follow-up parsing work is still pending with the later phases.
