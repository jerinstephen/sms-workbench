# Screens, Features, and User Flows

All primary screens are hosted in [MainActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MainActivity.java) (extending [GateActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/GateActivity.java) for PIN lock), with trip management in [TripActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TripActivity.java) and the alert center in [AlertsActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AlertsActivity.java).

---

## 1. Bottom Navigation Tabs

1. **Home** (`"Home"`)
2. **Transactions / Money** (`"Transactions"`, `"Daily"`, `"Inbox"`, `"Offers"`)
3. **Analytics / Insights** (`"Analytics"`, `"Spending"`)
4. **Trips** (`"Trips"` → launches `TripActivity`)
5. **Accounts** (`"Accounts"`, `"Balance history"`)
6. **Settings** (`"Settings"`, `"Appearance"`, `"Backup"`)

---

## 2. Home Screen (`homeScreen()`)

- **Chrome-First Loading & Freshness**:
  - Header, tabs, and bottom navigation render immediately on frame 1 (no blank loading screen).
  - If a cached [HomeSnapshot.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/HomeSnapshot.java) exists (when PIN lock is off), Home renders the last saved balance, monthly stats, uncategorized prompt, and quick actions immediately with `"Updating · showing numbers from <time>"`.
  - Transitions to `"✓ Updated just now"` when fresh data arrives.
  - On refresh failure, keeps saved numbers on screen behind an amber `"Couldn't refresh · showing numbers from <time>"` banner with a **Retry** button.
  - On first launch with no saved snapshot, renders layout-matched grey placeholder cards (`"Getting your numbers..."`).
- **Pausable SMS Import Card** (`importProgressCard()`):
  - Displays `"Reading your SMS"`, percentage, progress bar, `"<processed> of <total> messages"`, `"You can keep using the app"`, **Pause / Resume** button, and `"Partial results · Based on <N> SMS"` on the balance card.
- **Safe to Spend Payday Card** ([AwarenessCards.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AwarenessCards.java), [PaydayPlan.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PaydayPlan.java)):
  - Shows daily Safe to Spend allowance, payday countdown, and **Edit payday plan** dialog:
    - Available balance now (auto-detected from bank SMS or manual).
    - Savings to protect.
    - Monthly take-home income (optional, used for work-hour comparisons at 160 hrs/month).
    - Other confirmed bills before payday + checkboxes for auto-detected upcoming bills.
    - Next payday date (`YYYY-MM-DD`, auto-inferred from salary SMS or manual).
    - Optional **Card cycle budget ₹** and **UPI share %** overrides.
- **Bank Balance Hero Card**:
  - Shows **Available balance** or **Estimated balance** (when post-snapshot SMS debits/credits exist), account selector when multiple banks exist, and show/hide balance toggle.
- **Monthly SMS Summary Card**:
  - Current month Income and Expenses totals + transaction counts, plus previous month comparison.
- **Quick Actions & Review**:
  - **Payments** (opens bill/due reminders in `DailyScreen`), **Reports** (opens AI/ChatGPT spending report flow), **Review uncategorized spending** ([BulkReview.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/BulkReview.java) swipe-card review with merchant rules), **Goals & challenges** ([MindfulGoals.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MindfulGoals.java), [MindfulGoalStore.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MindfulGoalStore.java) — links `"Savings to protect"` + skipped-purchase tally, 1-day/weekend/7-day no-spend challenges, quiet streak reset, and calm milestones), **Try sample data** (when empty in `sideload`), and optional **Support SMS Workbench** card (`sideload` only).

---

## 3. Money / Transactions / Daily / Inbox / Offers

- **Daily (`dailyMonitor()`, [DailyScreen.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/DailyScreen.java))**:
  - Today's & monthly net cash flow, income, expenses, and other credits grouped by day.
  - Expandable daily transaction tables with opening/closing reported bank balances.
  - Search by text, sort order toggle, and payment method filter (`All methods`, `UPI`, `Debit card`, `Credit card`, `Card`, `Bank transfer`, `Cash`, `FASTag`, `Unknown`).
  - While loading (`!archiveReady`), displays real header/filter chips and grey placeholder rows.
  - Tap any transaction to inspect original SMS, edit category, add notes/tags, split across categories ([CategorySplit.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CategorySplit.java)), or split across people ([PeopleSplit.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PeopleSplit.java)).
- **Inbox (`inbox()`) & Conversation View**:
  - Message and conversation views, unread/starred filters, sender pinning, muting Workbench alerts, multi-select copy/delete, OTP copy chips ([OtpCode.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/OtpCode.java)), and copyable phone/reference numbers ([SmsNumbers.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/SmsNumbers.java)).
  - **Import**: Phone SMS sync (`PhoneInbox`), SMS Backup & Restore XML import (up to 32 MiB / 100,000 messages), and Bank Statement CSV import (`StatementCsv`).
- **Offers (`offersPage()`)**:
  - Dedicated searchable tab for detected promotional/coupon SMS.

---

## 4. Insights / Analytics (`spending()`)

- **Personal Spending & Cash Flow**:
  - Month switcher, total personal spending (net of people splits/excluded items), identified income, net flow, bank cash outflow, other credits, and confirmed SMS repayments.
- **Category Breakdown & Budgets**:
  - Interactive category pie/donut chart, clickable category rows opening underlying transactions, monthly category budget gauges, and **Analyze and apply categories** ([BulkCategorizer.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/BulkCategorizer.java)).
- **Weekly & Recurring Insights**:
  - Weekly spending comparisons, recurring expense detection, and offline expense forecasting ([ExpenseForecast.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/ExpenseForecast.java), [MonthlyOutlook.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MonthlyOutlook.java)).
- **Derived Insights** ([DerivedInsights.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/DerivedInsights.java)):
  - Month-over-month comparison, net worth estimate (bank balances minus card outstanding), detected income & typical payday, top 5 merchants, merchant group caps (`merchantcap:<merchant>` with **Set merchant cap**), and habit-time spending patterns (shown once >= 30 days of history exist).
- **AI Reports & Categorization**:
  - **Open in ChatGPT** (previews aggregate prompt) or in-app **Generate report** / **Categorize** via [server/report_server.py](file:///c:/mobile/sms/sms-workbench/server/report_server.py).
- While loading (`!archiveReady`), displays placeholder chart and 2×2 metric tiles.

---

## 5. Trips ([TripActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TripActivity.java))

- **Creation & Settings**:
  - Inclusive date range, traveler list, and default split mode (equal, weighted, or percentage). Optional SMS matching toggle.
- **Expense Management**:
  - SMS-detected expenses in date range, manual expenses (with payer, method, category), foreign-currency expenses with INR exchange rate preview, duplicate detection, and refund linking ([TripReconciliation.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/TripReconciliation.java)).
- **Itemized Receipt Splitting** ([ReceiptSplits.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/ReceiptSplits.java)):
  - Per-item traveler assignments with pro-rata tax/service allocation and exact paise remainder distribution.
- **Settlement & Sharing**:
  - Record repayments, view who-owes-whom balances, share UPI payment request links, and export PDF tables or plain text (e.g., WhatsApp).

---

## 6. Accounts & Balance History (`accountsScreen()`, `balanceTrend()`)

- **Bank Accounts**:
  - Latest SMS-reported balance per bank/masked suffix, estimated post-SMS adjustments, and **Balance history** (`7D`, `30D`, `90D` trend chart).
- **Credit Cards** ([CardAccounts.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CardAccounts.java), [CardBillingSummary.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/CardBillingSummary.java)):
  - Reported credit limit, outstanding balance, latest statement, post-statement spend, and estimated available credit.
  - **Configure Card** (`configureCard()`): Statement generation day (default `19`), Payment due day (default `8`), Total credit limit, and **Cycle budget (₹, optional)** for Card Safe to Spend.
- **EMI & Bill Reminders**:
  - Track upcoming bills/EMIs, lead times, shortfall alerts, and mark paid/snoozed.

---

## 7. Settings, Security, Alerts & Tools

- **Appearance** (`appearanceScreen()`): `System`, `Light`, `Dark`, `AMOLED` modes; `Workbench Rose` (default), `Pine`, `Ocean`, `Lavender`, `Amber` palettes.
- **PIN Lock** ([GateActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/GateActivity.java)): 6-digit app lock, screenshot protection toggle, and widget/notification privacy gating.
- **Backup & Restore** (`backup()`, [ScheduledBackups.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/ScheduledBackups.java)): Passphrase-encrypted `.swb` archive export/import and scheduled `JobService` backups to a document-provider folder.
- **Alert Center** ([AlertsActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AlertsActivity.java)): 30-day device-local alert history (up to 300 entries), read/unread states, quiet hours, and notification toggles.
- **Check Before You Buy** (`checkBeforeYouBuy()`): Quick dialog comparing a planned purchase amount against today's remaining UPI and Credit Card allowances, showing skipped-purchase savings, optional **Big-spend pause** warning, and **"Wait before buying"** (adds to the 24-hour wait list).
- **Manage Categories** (`DailyScreen.manageCategories()`, `DailyLedger.reassignCategory(...)`): Create, rename, **Reassign assigned items** across categories, **Move & remove category** (moves all assigned transactions, merchant rules, and budgets to a target category and hides/removes the old one), and **Restore hidden**.
- **Mindful Alert Settings**: Mindful spending level (`Gentle = 1`, `Balanced = 2`, `Strict = 3` smart prompts/day), **Budget alert threshold** (`75%–90%`, opening the weekly budget pledge `"Hold the rest of this week to ₹X"`), and **Big-spend pause** threshold (active in Check Before You Buy and Trip Add Expense).
- **Debug Tools** (debug builds only): [AwarenessGallery.java](file:///c:/mobile/sms/sms-workbench/app/src/debug/java/app/smsworkbench/AwarenessGallery.java) (previews themes, empty states, 200% text, and widget states) and **Rebuild Derived Index** in Settings.
