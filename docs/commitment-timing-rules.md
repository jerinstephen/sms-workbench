# Balance After Commitments: Timing Rules & Double-Deduction Prevention

This document defines the exact reconciliation and timing rules connecting bank balance SMS observations, subsequent debits/credits, credit-card statements/outstandings, and reserved commitments.

## 1. Bank Balance & Observation Timestamps

1. Each bank account's balance starts from its latest valid reported balance SMS (`BankBalances.History.latest()`, observed at `effectiveAt`).
2. `BankBalances.History.estimate()` applies every deduplicated posted debit, credit, refund, and linked card-payment debit with `movement.effectiveAt > latest.effectiveAt`.
3. Source classification:
   - **Reported**: `estimate.movements == 0` (the latest reported SMS balance already reflects the current account state).
   - **Estimated**: `estimate.movements > 0` (latest SMS balance adjusted for subsequent transactions) or a user-entered manual fallback balance.
   - **Missing**: no bank balance SMS and no manual balance exist. Missing balances never silently default to `₹0`.

## 2. Connecting Balance Observations & Commitment Reserves

1. Whenever an active commitment (`EMI & Loan`, `Monthly Utility`, or `Subscription`) has a matched payment SMS from a bank/UPI account:
   - If the payment occurred at or before the bank balance observation (`paymentTime <= latest.effectiveAt`), it is already deducted from the reported bank balance SMS.
   - If the payment occurred after the bank balance observation (`paymentTime > latest.effectiveAt`), `BankBalances.History.estimate()` has already subtracted it from the estimated bank balance.
   - In both cases, deducting the matched amount from `remainingUnpaidPaise` ensures the commitment is not subtracted twice (full payment removes the reserve; partial payment leaves only `dueAmount - paidAmount`).
2. When a user manually marks a commitment **Paid** without a linked SMS, its unpaid reserve becomes `0` and its status reason clearly notes `"Marked Paid Manually"`.
3. Only instalments due inside the current calendar month (plus overdue unpaid items) are deducted for loans—never the full remaining loan principal.
4. Expected future salary is never added to `Available Balance`, and already-received salary credits are already part of `Bank Balance` and are never added twice.

## 3. Credit-Card Outstanding, Repayments & Card-Financed Commitments

1. Each visible credit card computes its liability from the newest reliable baseline:
   - Prefer `outstanding` SMS if newer than or equal to `statement` SMS; otherwise use `statement` SMS (or unbilled charges if neither exists).
   - Apply only card charges (`+`), card repayments (`−`), and posted refunds (`−`) received **after** that baseline SMS (`event.date > baseline.date`, skipping the baseline message itself) so already-reflected transactions are never applied twice.
2. When a commitment (for example a streaming subscription or utility bill) is paid via a credit card, that spend is already included inside `Credit-Card Outstanding`. Its reserve in `Subscriptions` or `Monthly Utilities` is zeroed with reason `"Charged To Credit Card (Included In Card Outstanding)"`.
3. Paying a credit card bill from a bank account reduces the bank balance (either via reported balance or `BankBalances` card-payment movement) and reduces `Credit-Card Outstanding` by the repayment amount, leaving net available cash consistent.

## 4. Duplicate Alerts, Transfers & Overlapping Obligations

- Repeated SMS alerts are deduplicated by `FinanceAdjustments.duplicates()`, UTR/reference numbers, and close-time `(sender, merchant, amount, kind)` windows.
- Own-account transfers (`FlowType.TRANSFER` outside EMI/loan settlement) never settle utility/subscription obligations and are listed as excluded on the Deductions screen.
- Overlapping `DueReminder` SMS alerts, `expectedemi:*` rules, and history-detected recurring charges for the same lender/service and month merge into one obligation.
- Ambiguous matches (similar amount or fuzzy merchant) remain flagged as uncertain candidate matches on the Deductions screen for explicit confirmation rather than silently zeroing an obligation.
