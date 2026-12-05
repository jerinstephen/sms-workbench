# Widget Consolidation Roadmap

Every shipped provider name and metadata resource is frozen in `checks/manifest_contract.json`. Keep those manifest components and tap routes across upgrades, even when two providers eventually share a renderer. In particular MonthlyOutlookWidget remains the Balance After Commitments provider and retains the Deductions route.

WidgetUpdater coalesces refresh requests by WidgetType, schedules hourly and rollover WorkManager jobs, and dispatches to these rendering paths. WidgetStateLoader reads the journal, parsed financial inputs, privacy state and cached commitment snapshot. WidgetStateRepository derives pure-Java display states. WidgetRenderer constructs explicit PendingIntents and applies standard RemoteViews surfaces. WidgetBitmaps, WidgetTheme, FocusWidgetLayouts and the chart helpers provide drawing and layout primitives.

| Shipped providers | Rendering path and compatibility requirement |
| --- | --- |
| PaydayWidget, PaceRingWidget, QuickPaceWidget | PaceWidgetRenderer shares pace state across three sizes. Retain each size, request code and action. |
| PauseWidget, WaitingListWidget, SavedByWaitingWidget | PauseWidgetRenderer projects the waiting lifecycle into three different views. Preserve per-item actions, accessible labels and authenticated mutation routes. |
| MonthlyOutlookWidget, ComingUpWidget, PaydayCountdownWidget | PlanWidgetRenderer displays the commitments summary, upcoming items or countdown. The commitments-only refresh reads a dedicated plan state and must preserve the Deductions PendingIntent. |
| SpendingWidget, CategoryBudgetWidget, LabelSpendingWidget | InsightsWidgetRenderer projects monthly totals or category-specific rows. Retain CategoryWidgetConfigActivity and per-instance category selections. |
| WeekStreakWidget, NeedsYouWidget, LogCashWidget | WeekStreakWidgetRenderer, NeedsYouWidgetRenderer and LogCashWidgetRenderer handle streaks, review items and cash entry. Keep these action targets distinct. |
| DailySpendingWidget, CreditCardWidget, UpiPaydayWidget, CardPaydayWidget | SpendingWidget's legacy refresh path handles placed IDs, amount visibility and resize options. Preserve daily, card and payday calculations while moving identical primitives. |

PauseWidget, WaitingListWidget and SavedByWaitingWidget share the waiting/purchase lifecycle but serve different decisions: delaying a purchase, reviewing waiting items, and viewing money saved by skipping. Consolidate their internal row formatting and bitmap primitives only after visual and accessibility parity checks. Keep separate state models for their different totals and actions. Avoid merging authenticated mutation routes with ordinary open-screen PendingIntents.

1. Record compact and expanded RemoteViews, amount masking and each action for a placed instance of every provider. Include PIN toggles, per-instance selections, process recreation and a package upgrade.
2. Extract identical bitmap and text primitives first. Compare accessibility labels and taps as well as pixel output.
3. Share cached data acquisition through WidgetStateLoader. Measure refresh time and bitmap allocation on a large synthetic archive before routing any legacy calculation through the shared path.
4. If a presentation is retired from discovery in a future release, retain its provider as an adapter for installed instances. Preserve the manifest name, metadata XML, identity of PendingIntents and the app's route handlers.
