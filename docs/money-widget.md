# Money Widget

Add **Money Widget** from the Android widget picker. Each instance starts at 4×3. Long-press and choose the launcher's configuration action to edit the card, limit or statement day. The widget body opens Today. The progress area opens Plan, or configuration when no limit exists.

## Amounts

- Today counts all credit-card and UPI debits whose effective payment date is today in the device time zone. A card-funded UPI transaction counts once as a card payment. The spending ledger supplies personal amounts in paise, after exclusions, duplicates, matched refunds and transfer holds.
- Unbilled spending counts eligible credit-card charges strictly after the previous close through today. A closing day of 19 includes the 19th in the old cycle, then starts the next cycle on the 20th. The override applies to each included card. Otherwise the widget uses each card's saved statement day, falling back to the app default of 19.
- **All Cards** uses `ALL_PERIOD = CALENDAR_MONTH` for progress, summing card and UPI spend from the first of the month. Each card retains its own unbilled cycle. The countdown uses the earliest upcoming close.
- **One card** uses `SELECTED_PERIOD = STATEMENT_CYCLE` for progress, counting only that card’s unbilled charges. Today remains across all cards and UPI.
- The personal limit is stored per widget in paise. It never changes a bank limit or the app's Cycle Plan. Blank or zero prompts setup. Progress is spending divided by the limit. At 70% the status becomes Near Limit. Above 100% the bar caps at full with an overflow mark. The neutral amount shows the remaining allowance or excess.
- **Bill In** counts local calendar days until the next statement closes. Today and tomorrow have explicit labels. Short months clamp the statement day to the last day of the month. No salary or statement date is displayed.
- **Bank Balance** is the existing commitments snapshot's combined bank balance before deductions, including eligible manual overrides. A missing balance shows **Unavailable**. The neutral **Left** figure above the bar is the remaining personal budget.

A pulsing dot and **Low Balance** appear only when the combined bank balance falls strictly below the widget's threshold (default ₹6,000). Set it to zero or clear it to disable alerts. A locked widget or unavailable balance suppresses the alert. The launcher animates the dot locally. The label remains visible even if animations are disabled.

## Privacy and refresh

PIN or hidden amounts mask the figures, progress and status. The bill countdown stays visible. Refresh uses the existing worker on SMS changes, widget configuration and local date changes. The state cache distinguishes store revision, day, zone, settings, statement days, bank balance and privacy. Transfer hold expiry also invalidates cached figures.

Money Widget is the only provider. The launcher opens the PIN-protected settings activity directly. It validates widget ownership before saving. All builds enforce this single-provider contract.
