# SMS Workbench

Product and engineering specification · 16 December 2026

**Baseline** Android 0.29.38 (104) · revision `48e2dbe` · Room schema 12

## 01 / Product and scope

SMS Workbench helps people in India understand spending, reconcile bank and credit-card activity, plan upcoming payments and share expenses. It turns available messages, imports and manual entries into an editable financial history. A user should be able to trace a figure to its source and correct a classification without changing the original SMS.

### Decisions the product supports

| User question | Where to look | What the answer means |
| --- | --- | --- |
| How much did I spend today? | Today, Activity, Money Widget | Today and Activity show personal spending. The widget focuses on card and UPI payments. |
| How much money do I have? | Accounts, Money Widget | Latest supported bank balance observations, adjusted for later movements. |
| What is safe to spend? | Plan, Deductions | Money remaining after eligible commitments, with assumptions visible. |
| What do I owe on a card? | Accounts, Credit Cards | Statement balance, repayments and newer charges are separate figures. |
| Which purchases drove spending? | Insights | Monthly categories and the ten largest individual payments. |
| Who owes me money? | Trips, people splits | Personal shares, other participants’ shares and recorded repayments. |

### Editions and permissions

| Edition | Input and access | Target API |
| --- | --- | --- |
| Sideload | Phone SMS, broader inbox tools and imports. Contacts and expense location are optional. | 35 |
| Play Bank SMS | Finance-only phone SMS and imports. No contacts or location access. | 36 |
| Play Manual | Manual entries, supported XML imports and backups. No phone SMS, contacts or location access. | 36 |

All editions support Android 8.0 and later. Play variants share the configured Play package. Sideload uses a separate package. Granting phone, notification or location access is a user decision. Denial must leave supported manual workflows accessible.

### Boundaries

The app estimates financial activity from partial records. Bank statements remain authoritative. A reminder, payment plan or forecast does not establish that a payment posted. The app must preserve the distinction between an unknown amount and a confirmed zero.

This document describes the baseline above. Verification targets in section 06 are release criteria, not claims of measured performance. When older notes disagree, check the build configuration, merged manifests, current source and executable tests.

## 02 / Screens and workflows

The four primary tabs are **Today**, **Activity**, **Plan** and **Insights**. Accounts, card details, trips and settings are supporting destinations. Navigation should preserve the selected period and avoid replacing usable content with an empty screen during refresh.

### Daily review

1. Open Today to review saved-data freshness, spending pace, weekly allowance, bank balance and items needing attention.
2. Open Activity to browse payments for a day or month. Use search and filters to locate the underlying entry. Empty results, unavailable data and loading must be distinguishable.
3. Open a payment to review amount, counterparty, account, payment method, effective date and original SMS where available.
4. Correct the category or flow, edit notes and tags, or split an expense. Explain the scope of a remembered payee rule before applying it. Respect explicit choices on other payments. Offer undo where supported.
5. After saving, refresh affected lists, period totals, summaries and the widget. Avoid duplicate submissions. On failure, explain what did not save and provide a way to retry.

### Planning and accounts

| Surface | Required behavior |
| --- | --- |
| Plan | Show spending pace, payday planning, category budgets, bills and reminders. Report the period and explain what is reserved. |
| Deductions | Show included obligations, payment matches, estimates, overdue items and uncertain matches. Allow supported corrections. |
| Accounts | Show bank and card summaries from current saved data. Provide history, card activity and repayments when details are ready. Mask all monetary details consistently. |
| Credit Cards | Show statement and due information, unbilled charges, available credit, cycle plan, repayment history and payment scenarios. Label estimated interest and missing settings. |
| Insights | Show monthly spending, category breakdown, trends, review tools and the Top 10 Spends table. Give users a path to inspect underlying payments. |

### Other workflows

- **Trips and splits** support participants, expenses, individual shares, settlements and reports. Keep the full payment and the user's personal share distinguishable.
- **Mindful spending** includes Check Before You Buy, a waiting list, savings goals and recurring-spending review. Waiting-list decisions alone must not create bank movements.
- **Settings** covers data connection, supported imports, backups, PIN, amount visibility, alerts, theme and Money Widget. Edition-specific controls must reflect available capabilities.
- **Optional services** include Play entitlement verification for premium review tools. Access to existing records and basic corrections must survive subscription expiry. Sideload support payments are separate from Pro access.

## 03 / Financial definitions

Use integer paise or exact decimal arithmetic for money. Format rupees using Indian grouping and preserve meaningful paise. Use the effective transaction time in the device time zone. A calendar month starts at local midnight on day one and ends just before the next month's start.

### One transaction, several views

| Figure | Calculation and exclusions |
| --- | --- |
| Personal spending | Sum positive effective amounts classified as SPEND after duplicate handling, personal splits, applicable refund adjustments and active transfer holds. Exclude income, transfers, excluded items and Not Me entries. |
| Bank balance | For each eligible account start with the latest valid reported balance. Apply deduplicated signed movements strictly later than that observation. Combine eligible accounts. Use the manual fallback only when no eligible bank balance is available. |
| After commitments | Combined bank balance less remaining included obligations. A negative result is a shortfall. If bank balance is missing, the result is unavailable. |
| Weekly allowance | Confirmed weekly limit less eligible personal spending from Monday in chosen categories. An empty selection includes all categories. Reset Monday without carryover. |
| Card statement remaining | Use the statement and confirmed matching repayment evidence. Keep later unbilled purchases separate. Do not infer payment from a reminder. |
| Available credit | Use eligible available-credit evidence or the supported statement and limit estimate. Apply subsequent eligible purchases, refunds and repayments once. Keep it separate from bank cash. |

### Worked reconciliation

An account reports ₹20,000 at 09:00. At 10:00 the user pays ₹1,200 by UPI, then spends ₹800 on a credit card. There are no other movements. The estimated bank balance is **₹18,800**. Personal spending is **₹2,000**. The card purchase affects card liability when posted.

If all remaining included commitments, including any applicable card liability, total ₹3,500, the amount after commitments is **₹15,300**. A matched payment already reflected in the balance must never remain reserved in full. A new bank observation replaces the earlier starting point.

### Corrections and uncertainty

Category changes reallocate eligible spend. A transfer between owned accounts may change each account balance while contributing zero personal spending. A card repayment may reduce bank cash and card liability without counting the purchase twice. A ₹1,000 shared meal with a ₹400 personal share can reduce bank cash by ₹1,000 while adding ₹400 to personal spending.

Use `SpendingLedger`, `BankBalances`, `CardBillingSummary`, `CardAccounts` and `CommitmentEngine` for their respective calculations. See [Commitment timing rules](commitment-timing-rules.md) for reconciliation details.

## 04 / Money Widget and large payments

**Money Widget** is the only home-screen provider. It defaults to 4×3 and supports resizing. Each placement has independent card selection, monthly spending limit, optional statement-day override and low-balance threshold. Retired widget placements may need removal and replacement.

### Display and actions

| Area | Content and behavior |
| --- | --- |
| Header | Today and local day/month, plus the current limit status. |
| Today | Combined credit-card and UPI spending with separate subtotals across all cards. Count card-funded UPI once as card spending. |
| Unbilled Card Spend | Eligible card charges after each card's previous statement close through today. Exclude UPI paid directly from bank accounts. |
| Progress | Show period spend, personal limit and amount left or over. Tap to open Plan. When no limit exists, offer Set Monthly Limit and open configuration. |
| Bill In | Show Today, Tomorrow or days to the next close. Use the nearest close for multiple cards. Omit salary information and exact bill dates. |
| Bank Balance | Show combined bank balance before commitments. Pulse a dot with Low Balance strictly below ₹6,000 by default. Zero or blank disables the alert. Suppress it for hidden or missing balances. |

Tap the widget body to open Today. Use launcher configuration to edit a placement. Keep spending, budget and bank balance visually distinct. Distribute extra height across sections, preserve readable text of at least 12sp and keep interactive targets at least 48dp. Support light, dark and AMOLED themes.

### Periods, colors and boundaries

- **All Cards** measures calendar-month card and UPI spending against the personal limit. **One card** measures that card's statement-cycle spending. Neither setting changes the bank's credit limit or the in-app Cycle Plan.
- A close on the 19th includes that day in the ending cycle. The new cycle begins on the 20th. Clamp days 29–31 to the month's last valid day. Use the configured day, then the app default of 19 when unavailable.
- Below 70% show On Track. From 70% through exactly 100% show Near Limit. Above 100% show Over Limit with a capped bar and overflow mark. Handle no limit and no card explicitly.
- Display nonzero spending with the true minus sign and debt red, light #B3261E or dark #FF8A80. Keep zero, remaining allowance, balance and countdown neutral. The locked state masks amounts and hides revealing status, progress and alerts.

### Insights · Top 10 Spends

Start with the Insights month. Previous and next controls change the table independently. Stop forward navigation at the current month. Show day, payee and personal amount for up to ten individual eligible payments, highest first. Break ties by newer time, then fingerprint ascending. Repeated purchases at the same merchant remain separate. Show a clear empty month or load failure. Ignore late responses for a month the user has left.

## 05 / Architecture and privacy

The Android client uses Java 17, Android Views, XML layouts and Room. The build targets compile SDK 36 with minimum SDK 26. Source lives under `app/src/main/java/app/smsworkbench`. Edition-specific source sets and manifests define platform access.

### Data flow

1. **Ingest.** An authorized SMS sync, file import, restore or manual entry supplies records. Preserve original evidence, identity and deletion history. Avoid duplicating previously imported transactions.
2. **Persist.** `WorkbenchStore` coordinates Room writes. Archive records and the daily journal preserve source data and corrections. Parsed transactions and category allocations are rebuildable indexes. Keep migrations non-destructive.
3. **Resolve.** Parsing, transfer detection, payee rules, overrides and adjustments produce the spending ledger. Financial projections derive monthly totals, balances, card accounts and planning inputs.
4. **Read.** Use valid saved summaries for fast startup. Prefer indexed period queries for focused views. The largest-payments query limits results to ten. The in-memory fallback must produce the same ordering and values.
5. **Present.** Prepare expensive results on workers. Bind views from prepared state. Reject stale results after navigation, relevant revisions, privacy changes or destruction. Retain usable content during refresh.
6. **Refresh.** Money Widget uses `WidgetUpdater`, `WidgetStateLoader`, `WidgetStateRepository` and `WidgetRenderer`. Refresh after data, privacy, configuration and date changes. WorkManager schedules periodic and rollover work.

### Responsiveness contract

Payment editing must not scan an inbox on the UI thread. Use prepared transfer suggestions where applicable, resolve missing data on a worker and count matching payees asynchronously. Read form values on the UI thread before background writes. Serialize journal changes. Keep derived data consistent with the saved revision. Avoid full archive reads for purely visual changes.

### Security and data handling

- The PIN gates app access. A configured PIN also masks widget amounts. The global amount-visibility preference applies across financial surfaces. Do not reveal hidden figures through progress, accessibility descriptions, notifications or stale views.
- Room data resides in Android app-private storage. The PIN does not encrypt the database. Android automatic backup is disabled. Exported SWB backups are passphrase-protected. Users must retain their passphrase independently.
- Use synthetic test messages. Keep SMS bodies, account details, amounts, credentials and tokens out of diagnostics. Network-enabled features must document their data flows. Core spending calculations run locally.
- Validate widget ownership before saving settings. Keep the provider non-exported. Check exported components against the manifest contract for every edition.

## 06 / Acceptance and release checks

Use synthetic data with a fixed clock and explicit time zone for financial comparisons. Record the tested revision, edition, device, Android version and dataset. A successful build alone does not establish correctness or responsiveness.

### Essential scenarios

| ID | Exercise | Expected result |
| --- | --- | --- |
| FIN-01 | Import the same debit twice, then reclassify it as an own-account transfer. | One eligible purchase before correction and zero personal spend afterward. Bank movements remain independently reconciled. |
| FIN-02 | Match a bill payment before and after a balance observation. | Both cases deduct the payment exactly once. Missing bank data stays unavailable. |
| CARD-01 | Test closes on the 19th and 31st, including leap February. | Correct day boundary, countdown and unbilled charges. A repayment does not add spending. |
| EDIT-01 | Change category, flow, note and split. Undo where available. Reopen the app. | Updates persist, totals reconcile, the UI stays interactive and Activity remains populated. |
| INS-01 | Use 13 payments, ties, repeated payees and a prior-year December. Navigate rapidly. | At most ten eligible rows, correct sorting and no stale month. Indexed and ledger results agree. |
| WID-01 | Spend ₹420 by card and ₹220 by UPI. Test 70%, 100% and above limit. | Today shows −₹640 with the correct split. Thresholds follow section 04. |
| WID-02 | Test ₹5,999.99, ₹6,000, a custom threshold, missing balance and PIN. | Alert only below the enabled threshold with visible, known balance. No amount leakage. |
| UX-01 | Resize on a launcher, change theme, increase font size and restart. | Key amounts remain legible, aligned and accessible. Verify real launcher behavior separately. |
| DATA-01 | Upgrade an existing database, export and restore a backup, then try an invalid passphrase. | Records and corrections survive upgrade and valid restore. Invalid input cannot overwrite current data. |

### Performance targets to measure

With 30,000 synthetic SMS, target an Accounts first frame within 150 ms with a saved summary or 300 ms without one. Check for UI-thread tasks exceeding 16 ms while opening and expanding Accounts. Measure edit latency separately from background completion. Compare unchanged and single-edit cases. These targets require device traces.

### Verification commands

Run from the repository root. Use `gradlew.bat` on Windows. Run connected tests only on a dedicated synthetic emulator.

- `./gradlew test assembleDebug`
- `python -m unittest discover -s checks -p "check_*.py" -v`
- `python checks/run_all.py --gradle`
- `./gradlew connectedSideloadDebugAndroidTest`

See [Money Widget](money-widget.md), [Design specification](design-spec.md), [Security notes](security-notes.md) and [Background work](background-work.md). Review `app/build.gradle`, `WorkbenchDatabase.java` and `checks/manifest_contract.json` when updating this baseline.
