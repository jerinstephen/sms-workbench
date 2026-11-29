# Home-Screen Widgets, Shortcuts, and Notifications

## 1. Home-Screen Widgets

All widgets inherit shared refresh, snapshot reading, and privacy gating from [SpendingWidget.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/SpendingWidget.java), styled via [WidgetTheme.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/WidgetTheme.java) and [WidgetState.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/WidgetState.java) across Light, Dark, and AMOLED modes and all `ThemePalette` themes.

### Safe to Spend Widgets
- **Combined & Side-by-Side** ([PaydayWidget.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PaydayWidget.java), [PaydayWidgetRenderer.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PaydayWidgetRenderer.java)):
  - **4×1 Combined** (`payday_widget_combined.xml`): Total daily allowance (`"₹620 a day"`), payday countdown, UPI/Card split bar, and legend (`"• UPI ₹420  • Card ₹200"`).
  - **4×1 Side-by-Side** (`payday_widget_side_by_side.xml`): `UPI left` and `Card left` columns with individual progress bars and independent tap targets.
  - **2×2 Ring** (`payday_widget_ring.xml`): Circular progress ring.
- **UPI Safe to Spend** (`UpiPaydayWidget.java`):
  - **4×2** (`payday_widget_upi.xml`): `"UPI · Safe to spend"`, `On track` / amber `over today` pill, `"₹X left today of ₹Y"`, progress bar, `"Spent ₹X · N payments"`, `"Payday in N days"` (or `"Tomorrow ₹Z"` when over), `"Balance ₹B · Estimated"`, pace dots, and a **Check** tap target. Tap opens `Daily` filtered to `UPI`.
  - **2×2**: Circular ring (`UPI left today`).
- **Credit Card Safe to Spend** (`CardPaydayWidget.java`):
  - **4×2** (`payday_widget_card.xml`): Short title (`"HDFC ••9084"`), single status pill (`"Due in Nd"` / `"On track"` / amber `"₹X over today"`), compact **Check** icon target (`34dp × 34dp`), `"₹X left today of ₹Y"`, progress bar, `"Spent ₹X today"`, `"₹R left in cycle"` (or `"to payday"`), `"Cycle spend ₹C · Estimated"`, and `"Estimated bill ₹B"` distributed across the full widget height. Tap opens `Accounts`.
  - **2×2**: Circular ring (`Card left today`, `"Bill due in Nd"`).
- **Shared Widget States (`WidgetState.java`)**:
  - **Over today's limit**: Amber ring/bar (never red), `₹0` left, amber `"₹X over today"` pill, `"Tomorrow ₹Y"`.
  - **PIN lock / Hidden amounts**: Dim lock ring with `"₹ •••• · Tap to unlock"`.
  - **Not set up (`₹0` allowance or missing setup)**: Dashed calendar ring with `"Set your payday"` / `"Not set up"` and **Set up** pill (never `"On track"`). Every widget (`Combined`, `Side-by-Side`, `UPI`, `Card`, `Ring`) routes through `WidgetState.classify(...)`.
- **Automatic Refresh**:
  - Refreshes whenever `WorkbenchStore` writes new SMS, when settings/plans change, and at midnight via [PaydayMidnightReceiver.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PaydayMidnightReceiver.java) (rescheduled on `BOOT_COMPLETED`, `TIME_SET`, and `TIMEZONE_CHANGED`).

### Other Finance Widgets
- **Monthly Spending** (`SpendingWidget.java` / `CategoryBudgetWidget.java`): Monthly spending vs. income, category donut chart (`WidgetCategoryChart.java`), budget progress, and Goal / Skipped slots when a savings goal exists.
- **Daily Spending** (`DailySpendingWidget.java` / `FocusWidgetLayouts.java`): Today's spending, yesterday comparison, UPI/Card breakdown, forecast bar chart, and No-spend streak slot when a challenge is active.
- **Credit Cards** (`CreditCardWidget.java` / `FocusWidgetLayouts.java`): Estimated payment due, due-date countdown, post-statement spend, and next statement countdown.
- **Monthly Outlook** (`MonthlyOutlookWidget.java`): Safe spending limit to hit monthly savings target, plus Goal / Skipped slots when a savings goal exists.

---

## 2. Check Before You Buy Entry Points

1. **4×2 Widget Pill**: Small **Check** button on `UpiPaydayWidget` and `CardPaydayWidget`.
2. **App Shortcuts** ([shortcuts.xml](file:///c:/mobile/sms/sms-workbench/app/src/main/res/xml/shortcuts.xml) + dynamic `ShortcutManager` in `MainActivity.registerShortcuts()`).
3. **Quick Settings Tile** ([CheckBuyTileService.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CheckBuyTileService.java)): Launches `MainActivity` with `ACTION_CHECK_BEFORE_BUY`.

---

## 3. Notifications & Background Jobs

- **Incoming SMS Alerts** ([FinanceAlerts.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/FinanceAlerts.java)):
  - `SMS_RECEIVED` broadcast receiver for financial transaction alerts (UPI, card, bank debits/credits) and OTP alerts.
  - Respects lock-screen privacy, quiet hours ([NotificationPolicy.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/NotificationPolicy.java)), and Workbench PIN lock.
- **Themed Notification Cards** ([NotificationFactory.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/NotificationFactory.java)):
  - Custom layouts (`notif_upi`, `notif_card`, `notif_otp` and expanded variants) with **Categorize**, **Copy ref**, and **Copy OTP** ([OtpCopyActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/OtpCopyActivity.java) — passes through unlock + PIN with 60s action lifetime).
  - Debit notifications include adjusted monthly category totals ([Awareness.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/Awareness.java)).
- **Smart Alerts & Bill Reminders** ([BillNotifier.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/BillNotifier.java), [SmartAlerts.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/SmartAlerts.java), [SmartAlertJob.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/SmartAlertJob.java), [AlertActionReceiver.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AlertActionReceiver.java)):
  - Bill reminders with configurable lead times (`Due day`, `1 day`, `3 days`, `7 days`), balance shortfall warnings, EMI shortfall alerts, configurable budget alerts (opening the weekly **Pledge** dialog), unusual debit prompts, merchant-cap alerts, habit-time alerts (after >= 30 days of history), active-trip prompts, and Sunday weekly recaps (with streak and skipped-purchase progress).
  - Smart and trip prompts share the daily cap (`1` for Gentle, `2` for Balanced, `3` for Strict); snooze reschedules in 1 hour; all summaries are stored in [AlertHistory.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AlertHistory.java) (300 items, 30-day retention).
- **24-Hour Wait List Reminders** ([WaitListStore.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/WaitListStore.java), [WaitListReceiver.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/WaitListReceiver.java)):
  - User-requested `"Still want it?"` reminder after 24 hours with **Bought**, **Skip** (adds to skipped total), and **Snooze** actions; respects quiet hours and lock-screen privacy without counting toward the smart-alert daily cap.
