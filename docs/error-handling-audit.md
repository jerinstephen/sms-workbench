# Silent Catch Audit

Audit against `1633651` plus PIN/background fixes. Locations below refer to pre-audit source. Broad catches now log only a fixed class/site tag and exception class; existing fallback behavior remains. Narrow malformed-input catches retain their fallback and receive an explicit reason comment.

| File | Line | Catch | Resolution |
| --- | ---: | --- | --- |
| AutoCategorizer.java | 56 | `Exception ignored` | SafeLog + existing fallback |
| BankBalances.java | 87 | `DateTimeParseException ignored` | Documented narrow fallback |
| BankBalances.java | 105 | `DateTimeParseException ignored` | Documented narrow fallback |
| BankBalances.java | 295 | `DateTimeParseException ignored` | Documented narrow fallback |
| CardBillingSummary.java | 27 | `Exception ignored` | SafeLog + existing fallback |
| CategoryWidgetConfigActivity.java | 96 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentEngine.java | 464 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentEngine.java | 689 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentEngine.java | 747 | `IllegalArgumentException ignored` | Documented narrow fallback |
| CommitmentEngine.java | 770 | `NumberFormatException ignored` | Documented narrow fallback |
| CommitmentEngine.java | 1069 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentEngine.java | 1108 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentEngine.java | 1167 | `NumberFormatException ignored` | Documented narrow fallback |
| CommitmentEngine.java | 1185 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentsRepository.java | 39 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentsRepository.java | 54 | `Exception ignored` | SafeLog + existing fallback |
| CommitmentsRepository.java | 174 | `Exception ignored` | SafeLog + existing fallback |
| DailyScreen.java | 78 | `Exception ignored` | SafeLog + existing fallback |
| DueReminder.java | 104 | `Exception ignored` | SafeLog + existing fallback |
| ExpenseForecast.java | 25 | `NumberFormatException ignored` | Documented narrow fallback |
| ExpenseLocation.java | 35 | `Exception ignored` | SafeLog + existing fallback |
| ExpenseLocation.java | 44 | `Exception ignored` | SafeLog + existing fallback |
| ExpenseLocation.java | 51 | `Exception ignored` | SafeLog + existing fallback |
| ExpenseLocation.java | 88 | `NumberFormatException ignored` | Documented narrow fallback |
| FinanceAlerts.java | 231 | `SecurityException revoked` | Documented narrow fallback |
| FinanceAlerts.java | 256 | `SecurityException ignored` | Documented narrow fallback |
| FlowType.java | 18 | `IllegalArgumentException ignored` | Documented narrow fallback |
| LabelSpendingFlow.java | 56 | `Exception ignored` | SafeLog + existing fallback |
| MainActivity.java | 1451 | `Exception ignored` | SafeLog + existing fallback |
| MainActivity.java | 2515 | `Exception ignored` | SafeLog + existing fallback |
| MainActivity.java | 5392 | `SecurityException ignored` | Documented narrow fallback |
| MainActivity.java | 5914 | `Exception ignored` | SafeLog + existing fallback |
| NotificationFactory.java | 139 | `SecurityException revoked` | Documented narrow fallback |
| NotificationFactory.java | 239 | `SecurityException revoked` | Documented narrow fallback |
| PaydayPlan.java | 94 | `DateTimeException ignored` | Documented narrow fallback |
| PaydayPlan.java | 200 | `NumberFormatException ignored` | Documented narrow fallback |
| PayeeRule.java | 62 | `NumberFormatException ignored` | Documented narrow fallback |
| PlanScreenBinder.java | 61 | `Exception ignored` | SafeLog + existing fallback |
| PlanScreenBinder.java | 91 | `Exception ignored` | SafeLog + existing fallback |
| PlanScreenBinder.java | 108 | `Exception ignored` | SafeLog + existing fallback |
| QuickCashActivity.java | 175 | `Exception ignored` | SafeLog + existing fallback |
| ScheduledBackups.java | 61 | `SecurityException ignored` | Documented narrow fallback |
| ScheduledBackups.java | 130 | `Exception ignored` | SafeLog + existing fallback |
| SmsLinks.java | 33 | `IllegalArgumentException ignored` | Documented narrow fallback |
| Trip.java | 308 | `java.time.DateTimeException ignored` | Documented narrow fallback |
| WaitListStore.java | 38 | `Exception ignored` | SafeLog + existing fallback |
| WidgetActionReceiver.java | 141 | `Exception ignored` | SafeLog + existing fallback |
| WidgetActionReceiver.java | 172 | `Exception ignored` | SafeLog + existing fallback |
| WidgetActionReceiver.java | 186 | `Exception ignored` | SafeLog + existing fallback |
| WidgetPrivacy.java | 62 | `NumberFormatException ignored` | Documented narrow fallback |
| WidgetStateLoader.java | 88 | `Exception ignored` | SafeLog + existing fallback |
| WidgetStateLoader.java | 149 | `Exception ignored` | SafeLog + existing fallback |
| WidgetStateRepository.java | 545 | `Exception ignored` | SafeLog + existing fallback |
| WidgetStateRepository.java | 602 | `Exception ignored` | SafeLog + existing fallback |
| WidgetUpdater.java | 118 | `IllegalStateException | SecurityException ignored` | Documented narrow fallback |
| WidgetUpdater.java | 135 | `IllegalStateException | SecurityException ignored` | Documented narrow fallback |
| WorkbenchStore.java | 165 | `Exception ignored` | SafeLog + existing fallback |
| WorkbenchStore.java | 767 | `Exception ignored` | SafeLog + existing fallback |
| WorkbenchStore.java | 794 | `Exception ignored` | SafeLog + existing fallback |
| WorkbenchStore.java | 885 | `Exception ignored` | SafeLog + existing fallback |
