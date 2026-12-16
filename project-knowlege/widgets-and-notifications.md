# Home-Screen Widgets, Shortcuts, and Notifications

## 1. Home-Screen Widgets

[Money Widget](../docs/money-widget.md) is the only home-screen widget.

## 2. Check Before You Buy Entry Points

The app shortcut and Quick Settings tile launch MainActivity with ACTION_CHECK_BEFORE_BUY.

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
