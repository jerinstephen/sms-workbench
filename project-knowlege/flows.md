# Application Flows (Mermaid Diagrams)

## 1. Startup, Snapshot Cache & Background Migration

```mermaid
flowchart TD
    A["App Launch (MainActivity.onCreate)"] --> B["Render Header, Tabs & Bottom Nav (Frame 1)"]
    B --> C{"Saved HomeSnapshot & PIN Off?"}
    C -- Yes --> D["Show Saved Numbers + Updating Banner"]
    C -- No --> E["Show Layout-Matched Placeholders"]
    B --> F["Background: WorkbenchStore.read()"]
    F --> G["Load Financial Subset (transactions WHERE is_financial = 1)"]
    G --> H["Compute totals, MonthAnalytics, BankBalances, PaydayPlan, CardAccounts"]
    H --> I{"Load Succeeded?"}
    I -- Yes --> J["Render Fresh Data + Updated Just Now"]
    I -- No --> K["Keep Saved Numbers + Amber Retry Banner"]
    J --> L["Defer Post-Frame: BillNotifier.schedule (400ms)"]
    J --> M["Defer Post-Frame: ReviewBatch (500ms)"]
    J --> N["Background: Plain-Storage Migration & Versioned Index Check"]
```

---

## 2. SMS Ingestion, Derived `transactions` Table & Auto-Categorization

```mermaid
flowchart LR
    S1["Phone SMS / XML / CSV Import"] --> P["ParsedSmsIndex.isFinancial()"]
    S2["Live SMS_RECEIVED (FinanceAlerts)"] --> P
    P -- Non-Financial --> N["Store in parts (is_financial = 0) & Skip Analytics"]
    P -- Financial --> F["Parse Amount, Direction, Method, Bank, Card, Merchant, Balance"]
    F --> AC["AutoCategorizer (user -> rule -> merchants.json -> keyword -> UPI heuristic)"]
    AC --> DB["Write parts + Upsert transactions (Preserve category_source = user)"]
    DB --> W["SpendingWidget.refresh()"]
    DB --> SA["SmartAlerts.evaluate() (Cap: 1 Gentle / 2 Balanced / 3 Strict)"]
    SA --> Q{"Quiet Hours or Daily Cap?"}
    Q -- Allowed --> NOTIF["Post Notification + Save to AlertHistory"]
    Q -- Suppressed --> SKIP["Wait for Next Window"]
```

---

## 3. Safe to Spend & Home-Screen Widgets

```mermaid
flowchart TD
    D["Derived Financial Rows + DailyLedger + card_settings"] --> SPLIT["PaydayPlan.split()"]
    SPLIT --> UPI["UPI Safe to Spend (Bank Balance - Goal - Bills) x UPI Share"]
    SPLIT --> CARD["Card Safe to Spend (User Cycle Budget or Cautious Estimate)"]
    UPI --> WR["PaydayWidgetRenderer + FocusWidgetLayouts + CategoryBudgetWidget"]
    CARD --> WR
    WR --> ST{"Widget State"}
    ST -- PIN Lock On --> LCK["Lock Ring: Tap to Unlock"]
    ST -- No Payday / Balance --> STP["Dashed Ring: Set Your Payday"]
    ST -- Over Today --> AMB["Amber Ring/Bar: Tomorrow Adjusted"]
    ST -- Normal / On Track --> ACT["Live Ring/Bar + Check Pill + Goal/Streak Slots"]
```

---

## 4. Check Before You Buy, 24-Hour Wait List & Pledge

```mermaid
sequenceDiagram
    participant U as User
    participant APP as Check Before You Buy / Add Expense
    participant WL as WaitListStore & AlarmManager
    participant REC as WaitListReceiver

    U->>APP: Enter Planned Purchase Amount
    APP-->>U: Show UPI & Card Left Today + Big-Spend Pause (if over limit)
    U->>APP: Tap Wait Before Buying
    APP->>WL: Save Item + Schedule 24h Alarm
    WL-->>REC: Trigger After 24 Hours
    REC->>REC: Check Quiet Hours (Reschedule if Quiet)
    REC-->>U: Notification "Still want it?" (Bought / Skip / Snooze)
    U->>REC: Tap Skip
    REC->>WL: Add Amount to skipped_total (Feeds Savings Goal)
```

---

## 5. Category Management, Move & Reassignment

```mermaid
flowchart TD
    MC["Settings -> Manage Categories"] --> MULTI["Check One or More Categories / Select Unused / Invert Selection"]
    MULTI --> DEL["Move & Delete Selected -> Choose Target Category (or Other)"]
    MC --> EDT["Tap Edit on a Category"]
    EDT -- Rename --> REN["DailyLedger.renameCategory()"]
    EDT -- Reassign Assigned Items --> REA["Choose Target Category (Keep Source)"]
    EDT -- Move & Remove Category --> MOV["Choose Target Category (Remove/Hide Source)"]
    DEL --> APPLY["DailyLedger.reassignCategory() (Batched)"]
    REA --> APPLY
    MOV --> APPLY
    APPLY --> UPD["Move category:*, merchant:*, budget:* & Auto-Assigned Rows"]
    UPD --> SAVE["MainActivity.saveDaily() + Refresh Screens & Widgets"]
    MC -- Hidden Categories Exist --> RST["Restore Hidden Categories"]
```

---

## 6. Trip Expense & Itemized Receipt Splitting

```mermaid
flowchart LR
    TC["Create Trip (Dates, Travelers, Default Split)"] --> SCAN["Scan SMS in Date Range + Manual / Foreign Expenses"]
    SCAN --> REC["Link Refunds & Compare Duplicates (TripReconciliation)"]
    REC --> ITM{"Itemize Receipt?"}
    ITM -- Yes --> RS["Assign Items + Pro-Rata Tax/Service (Exact Paise Rounding)"]
    ITM -- No --> DEF["Apply Equal / Weighted / Percentage / Custom Split"]
    RS --> SET["Settlement Balances & Record Repayments"]
    DEF --> SET
    SET --> EXP["Export PDF / Plain Text / Share UPI Request"]
```

---

## 7. Tab Navigation, Stale-While-Revalidate & Background Warm-Up

```mermaid
flowchart TD
    T["Tab Tap (MainActivity.navigate -> showPage)"] --> SHELL["Reuse Inflated Shell + Swap Content + Restore tabScrollY"]
    SHELL --> HIT{"PreparedCache Hit?"}
    HIT -- Yes (Fresh or Stale) --> BIND["Bind Cached Prepared Immediately (Zero Blank Flash)"]
    HIT -- No --> SKEL["Render Layout-Matched Skeleton Bars"]
    BIND --> STALE{"Matches Revision, Month, Day, Zone & PIN?"}
    SKEL --> BG["tabWorker: Query Room Aggregates / Bounded Window + Build Prepared"]
    STALE -- Yes --> DONE["Keep View Untouched"]
    STALE -- No --> BG
    BG --> DIFF{"contentSignature() Changed?"}
    DIFF -- Yes --> REBIND["Rebind Active Page In Place"]
    DIFF -- No --> DONE
    IDLE["Post-Home Idle (summaryReady)"] --> WARM["Warm Current-Month Insights, Accounts & Activity (THREAD_PRIORITY_BACKGROUND)"]
    RAW["Inbox / Message Detail Opened"] --> FULL["Paged SQLite Queries or Deferred Full Archive Load"]
```

## Credit Card Programme Integration

The card programme is merged with main's navigation foundation. MainActivity retains main's shell lifetime, tab scroll, stale-while-revalidate signatures, bounded Activity queries and background warm-up. Accounts opens CardProgrammeActivity; Insights and Settings open MindfulProgrammeActivity and SMS-enabled ParsingCoverageActivity. New models prepare off the UI thread and use PIN-cleared memory caches. Room v11 and SWB journal backups retain local teaching, card settings, named goals and waiting purchases. Existing spending, repayments and widget calculations remain unchanged.

The earlier isolated-branch benchmark remains historical evidence, not a benchmark of this merge. See docs/credit-card-programme-verification.md for programme and integration checks.
