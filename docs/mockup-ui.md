# Notification and trip flows

Version 0.29.33 implements the supplied notification and trip mockups in the native Android app. Fresh installations use the dark Workbench Rose palette. Saved appearance choices remain available, including light mode and other palettes.

## Trips

Create a trip with inclusive dates, comma-separated traveler names and equal, weighted or percentage defaults. Weight and percentage defaults start equally and can be adjusted under Trip settings → Default split. SMS matching can be switched off during creation. The overview shows included spending by day, actual paid amounts and your allocated share. Review expenses, compare possible duplicates, confirm the selection, and open the split editor for individual amounts or percentages.

Manual expenses include a payer, payment method and category. Foreign expenses use a user-entered currency, exchange rate and rate date, with a live INR preview. Settlement balances change only after recording or confirming a repayment. Request UPI shares a payment link to the UPI ID you enter; it does not initiate a debit or mark a debt paid. Reports support PDF, copied text and WhatsApp sharing when installed.

In Itemize receipt, add items and assign each to travelers. Tax/service lines distribute in proportion to assigned item subtotals. Assign all equally fills item assignments. Save itemized split requires every item to be assigned and the receipt total to equal the original purchase. Amounts use integer paise with remainder allocation. Receipt assignments are included in encrypted backups; trip storage version 7 reads versions 1–6 as well. Older app versions cannot read a newly saved version 7 trip archive.

## Notifications

Home → Alerts opens the device-local alert center. Settings → Notification settings controls transactions, OTP, smart alerts, trip prompts, weekly recaps, quiet hours and lock-screen visibility. Android permissions and channel settings also apply. OTP codes never enter alert history; history retains up to 300 alert summaries for 30 days. Clear imported bank SMS clears alert history too.

Expanded transaction cards provide category suggestions, Categorize, Copy ref and Details. Category selection opens a bottom sheet; Always use saves a future merchant rule. Existing category or people splits use the full editor. Copying an OTP always goes through device-unlock and any Workbench PIN, with a 60-second notification action lifetime.

Smart alerts are opt-in. They identify upcoming bills, categories at 85% or more of a configured budget, and debits of at least ₹1,000 that are three times the median of at least five earlier recognized purchases in the preceding 30 days. These are review prompts based on incomplete SMS coverage. Active-trip prompts use trip dates. Smart and trip prompts share a limit of three new prompts per local day; weekly recap is separate. Snooze requests another alert in an hour; Android can batch it. Weekly recap starts on Sunday after 9 am, with a persisted hourly Android job and refreshes when the app opens or SMS sync completes. Quiet hours suppress proactive prompts and route incoming transaction/OTP alerts through low-importance channels.

Android owns the outer shade, notification groups, lock screen, heads-up timing and channel behavior. Custom layouts provide app content within system size limits. Existing channel importance and stricter lock-screen policies remain controlled by Android.

## Loading states

App chrome (header, sub-tabs, filter chips, and bottom navigation) renders immediately on launch without a blank loading screen. When a saved Home summary snapshot exists, Home displays the saved numbers first with a progress bar and `"Updating · showing numbers from <time>"`, transitions to `"✓ Updated just now"` when fresh data arrives, or preserves the saved numbers behind an amber `"Couldn't refresh · showing numbers from <time>"` banner with `Retry` if loading fails. On a first launch with no saved snapshot, Home, Money, and Insights render layout-matched placeholder cards. First-time phone SMS imports display a `"Reading your SMS"` progress card with message counts, percentage, `Pause` / `Resume`, and `"Partial results"` while keeping the app usable.

## Validation

`checks/CoreCheck.java` covers the existing finance, trip and encrypted restore behavior. `checks/MockupFlowCheck.java` covers item assignment, exact receipt/tax rounding, older receipt migration, quiet-hour boundaries and history retention. Both run in the Android build and merged-release workflows.
