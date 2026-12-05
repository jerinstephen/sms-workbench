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
