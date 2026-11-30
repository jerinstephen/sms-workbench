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
  - Header, tabs, and bottom navigation render immediately on frame 1 (no blank loading screen); `"Loading Inbox..."` and its progress bar appear only on the **Activity** tab.
  - If a cached [HomeSnapshot.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/HomeSnapshot.java) exists (when PIN lock is off), Home renders the last saved numbers immediately with a compact `"Updating · Showing Numbers From <Time>"` status pill.
  - Transitions to `"✓ Updated Just Now"` pill when fresh data arrives.
  - On refresh failure, keeps saved numbers on screen behind an amber `"Couldn't refresh · showing numbers from <time>"` banner with a **Retry** button.
  - On first launch with no saved snapshot, renders layout-matched grey placeholder cards (`"Getting your numbers..."`).
- **Home Section Order**:
  1. **Safe to Spend Payday Hero Card** ([AwarenessCards.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AwarenessCards.java), [PaydayPlan.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/PaydayPlan.java)) with **Edit Payday Plan**.
  2. **Monthly SMS Summary Card** (equal-weight padded `Income` and `Expenses` columns with auto-shrinking single-line amounts).
  3. **Review Uncategorized Spending** (deduplicated uncategorized spending debits via `ReviewBatch` + [BulkReview.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/BulkReview.java) 4-screen grouped flow: Grouped Overview sorted biggest-first → Group Review Card with `Apply to All` / `Review 1 by 1` / `Skip` → searchable usage-ordered Category Picker Bottom Sheet → Completion Summary with `Undo Last Batch`) + **Categorized Automatically · N Items** count linking to review.
  4. **Goals & Challenges** ([MindfulGoals.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MindfulGoals.java), [MindfulGoalStore.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/MindfulGoalStore.java)).
  5. **Quick Actions** (**Payments**, **Reports**, **Try Sample Data** when empty) followed by **Available / Estimated Balance** and trend.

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
  - Reported credit limit, outstanding balance, latest statement, `Paid Since Statement`, `Estimated Bill Remaining` (computed whenever a statement is present), and estimated available credit; bank-side CC bill payment `TRANSFER` SMS also reduce the main bank account's estimated balance.
  - **Card Activity** (`Card Activity` / `Hide Card Activity`): Displays `Opening Balance` (`−` statement due), `Payment Received` (`+`), `Recent` card expenses (`−`), and `Closing Balance` (`opening − paid + spending`).
  - **Configure Card** (`configureCard()`): Statement generation day (default `19`), Payment due day (default `8`), Total credit limit, and **Cycle budget (₹, optional)** for Card Safe to Spend.
- **EMI & Bill Reminders**:
  - Track upcoming bills/EMIs, lead times, shortfall alerts, and mark paid/snoozed.

---

## 7. Settings, Security, Alerts & Tools

Settings uses grouped cards (**Account & Data**, **Appearance**, **Mindful Spending**, **Privacy & Security**, **Widgets**, **Advanced**) with icon, Init Caps title, 1-line description, and chevron/inline switch (per [design-spec.md](file:///c:/mobile/sms/sms-workbench/docs/design-spec.md)):

- **Account & Data**: **Backup & Restore** (encrypted `.swb` + scheduled `JobService` backups), **Manage Categories** (multi-select bulk `Move & Delete Selected`, `Select Unused`, `Invert Selection`, per-category item counts, `Create Category`, inline `Edit` rename/reassign/remove, and `Restore Hidden`), **Clear Imported Bank SMS** (`FINANCE_ONLY`).
- **Appearance**: **Theme & Palette** (`System`, `Light`, `Dark`, `AMOLED`; `Workbench Rose`, `Pine`, `Ocean`, `Lavender`, `Amber`), **Allow Screenshots**.
- **Mindful Spending**: **Mindful Spending Level** (`Gentle = 1`, `Balanced = 2`, `Strict = 3`), **Budget Alert Threshold** (`75%–90%`), **Big-Spend Pause**, **Auto-Categorize** (default ON), **Reset Auto Categories** (clears only auto rows), **AI Categorization Fallback** (default OFF behind consent dialog), **Notification Settings**, **Alert Center** ([AlertsActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/AlertsActivity.java)).
- **Privacy & Security**: **Workbench PIN Lock** ([GateActivity.java](file:///c:/mobile/sms/sms-workbench/app/src/main/java/app/smsworkbench/GateActivity.java)), **Styled Transaction & OTP Cards**, **Privacy Policy**.
- **Widgets**: **Show Amounts on Home-Screen Widgets**, **Show Amounts on Credit-Card Widget**, and pin buttons for all widgets.
- **Advanced**: **ChatGPT & Model Server**, support links (`sideload` only), and **Rebuild Derived Index** (debug builds only, at bottom of Advanced).
- **Check Before You Buy** (`checkBeforeYouBuy()`): Quick dialog comparing a planned purchase amount against today's remaining UPI and Credit Card allowances, skipped-purchase savings, **Big-Spend Pause**, and **Wait Before Buying** (24h wait list).
- **Debug Tools** (debug builds only): [AwarenessGallery.java](file:///c:/mobile/sms/sms-workbench/app/src/debug/java/app/smsworkbench/AwarenessGallery.java) (previews themes, empty states, 200% text, and widget states).
