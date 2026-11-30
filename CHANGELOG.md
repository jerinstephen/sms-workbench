# Changelog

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
