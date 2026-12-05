# SMS Workbench

Current source: **0.29.36**, version code **102**. Android Views/XML, Java 17, Gradle wrapper 9.6.0 and AGP 9.5.3; compile SDK 36, minimum API 26.

| Edition | Application ID | SMS / Contacts / Location Permissions | Target API |
| --- | --- | --- | --- |
| Sideload | `app.smsworkbench.reports` | READ_SMS, RECEIVE_SMS, optional READ_CONTACTS and opt-in approximate/background expense location | 35 |
| Play Bank SMS | `app.smsworkbench.reports.play` (configurable at build time) | READ_SMS and RECEIVE_SMS; finance-only import and notifications | 36 |
| Play Manual | Same Play package | No SMS, contacts or location access; manual/XML/backup workflows | 36 |

All editions retain Internet, notification and boot/background scheduling permissions contributed by the app and its dependencies. See the generated merged manifests and `checks/check_play_manifests.py` for the tested surface. Optional permission access still requires consent.

**Balance After Commitments** uses the installed `MonthlyOutlookWidget` provider. Its **Deductions** destination explains remaining commitments and guards against double deduction of already posted payments. Enabling or removing the PIN requests a privacy refresh for every placed widget.

See [Security Notes](docs/security-notes.md), [Storage Notes](docs/storage-notes.md), [Background Work](docs/background-work.md), and the [Widget Consolidation Roadmap](docs/widget-consolidation.md). The [Code Review Report](docs/code-review-report.md) records the changes, test results, and device coverage.

## Notification Preview
 
## Run and preview the notification designs

Open this project in Android Studio with JDK 17, Android SDK 36 and Gradle 9.6.0. Select the sideloadDebug variant and run on an Android 8+ device or emulator. From a terminal with those tools installed, run `./gradlew :app:installSideloadDebug`.

In Settings enable financial alerts and OTP alerts. Grant the requested SMS and notification permissions. Connect SMS import to enable transaction detail and category editing. Use the OTP test in Settings or send these fictional SMS to an emulator with Extended Controls → Phone:

- HDFC: “Your HDFC Bank A/c XX1234 debited INR 140.00 via UPI to Ranjth Paraman on 27-Nov. Ref 123456789012. Avl Bal INR 1,246.88.”
- SBI: “INR 2,150.00 spent on SBI Credit Card ending 3456 at Zomato India. Outstanding INR 38,540. Ref 223456789012.”
- HDFC: “OTP 687192 for Flipkart of INR 4,999.00. Never share this OTP.”

Expand a notification to use its buttons. Missing balances and references are hidden. The OTP timer measures the 60-second notification lifetime. Android controls the system shell, relative time, lock-screen presentation and collapsed height. Existing channel importance is controlled by the user in Android Settings. The system countdown and timeout continue if the app process exits; the custom progress bar refreshes while it runs.


Monthly Analytics retains the compact toolbar. Personal spending includes purchases and bank cash flow uses detected bank-account movements. The Credit Card Center uses the most recent eligible available-credit snapshot or a statement and configured limit. Subsequent purchases reduce available credit and posted refunds and confirmed repayments increase it. SMS coverage can be partial.

| Free | Pro in the Play builds |
| --- | --- |
| Spending, balances, card tracking, existing cycle configuration, trip manual expenses, individual corrections, backup and existing records | Automated Spending review under Analytics → More |
| Existing records remain accessible after cancellation or expiry | Weekly recap with evidence, recurring charge insights, and statement CSV matching with explicit import preview |

Sideload includes Spending review as a preview and provides optional **Buy me a coffee** and **UPI** (open a UPI app or copy the ID) in Settings with or without PIN lock, and on the PIN screen when enabled. Support purchases do not grant Pro. Sideload can show an optional support card on Home after the first week, with at least 30 days between prompts. Use **Maybe later** to dismiss it or switch off **Occasional support reminders** in Settings.

### Play subscription setup

The default Play builds keep checkout unavailable. Set the real Play application ID, enable Android Publisher API access for the verification service, configure its application-default credentials and PLAY_PACKAGE, and serve the WSGI application server.play_entitlement:verify behind HTTPS. Install google-auth, requests and a WSGI server in the service environment. Provide its URL with -PproVerifierUrl=https://your-host/verify. The verifier receives only the purchase token. Configure workbench_pro, auto-renewing base plan india-monthly at ₹50/month in India, and first-month as an eligible one-month free trial in Play Console. The app displays the Play offer price before launching checkout. Use Settings → Workbench Pro to restore or manage a subscription. Entitlements cache for at most 24 hours and are capped at verified expiry. Use license testers to verify checkout, pending payment, cancellation, renewal, expiry, and reinstall before production.

## About SMS Workbench

SMS Workbench is an Android app for organizing SMS, tracking spending from Indian bank and UPI alerts, and splitting trip expenses. Inbox search, categorization, charts, and trip calculations run on the phone.
[Google Play release notes](docs/google-play.md)

## Downloads

[GitHub Releases](https://github.com/jerinstephen/sms-workbench/releases) contains published builds and source tags. Check each release's version/code, exact source SHA, signing status and SHA256SUMS. A current signed installer is named `SMS-Workbench-0.29.36-sideload.apk`. Unsigned candidates remain drafts and are explicitly suffixed UNSIGNED; they are not upgrade installers. Historical 0.26.6/0.28.0 previews are superseded and their former Library download links are removed here.

## Get started

1. Install the sideload APK. On a developer-managed device, use `adb install -r SMS-Workbench-0.29.36-sideload.apk`.
2. In **Inbox**, select **Connect phone SMS** and grant access if your Android device and installer allow it. Workbench imports received and sent SMS into its private archive and can refresh recently received messages.
3. Explore with **Try sample data** or use **Settings → Backup and restore → Import SMS XML**. The XML importer accepts SMS Backup & Restore-style files with an `smses` root and `sms` entries containing `address`, `body`, `type` (1 for received or 2 for sent), and `date` (epoch milliseconds). Import is limited to 32 MiB and the archive to 100,000 messages. Microsoft SMS Organizer backups are compatible if exported in the supported XML format.

Workbench runs alongside your default SMS app. **New SMS** and **Reply in SMS app** open that app. Deleting Workbench copies leaves the original messages in the phone’s SMS app.

## Home-screen widgets

The launcher lists 19 widgets under SMS Workbench.

| Use | Launcher labels |
| --- | --- |
| Review spending and credit | This Month, Daily Spending, Credit Cards, Label Spending, Category Limit |
| Track a plan | Daily Pace, Pace Ring, Quick Pace, Payday Countdown, UPI · Safe to Spend, Credit Card · Safe to Spend, Balance After Commitments |
| Review upcoming expenses and record activity | Coming Up, Needs You, Log Cash, Week Streak |
| Review purchases on hold | Pause Before You Buy, Waiting List, Saved by Waiting |

Open **Settings → Add monthly spending widget**, or choose **This Month** under SMS Workbench in your launcher’s widget picker. Turn on **Show amounts on home-screen widget** to display current-month detected spending and identified income from saved data. An enabled Workbench PIN hides the amounts. Tap the monthly widget to open this month’s Analytics.

Choose **Add daily spending widget** to pin a separate card for today’s detected credit-card and UPI spending. It follows the date grouping in Transactions. Tap it to open today’s transactions. Both spending widgets share their amount visibility setting. Resize any widget to two columns and four rows for a stacked layout.

All widgets support a one-row summary. Daily shows today’s total and the rupee and percentage change vs yesterday. Expand it for a zero-baseline comparison chart with exact amounts, category shares, and budget alerts. Payments is flagged when its spending purpose is unclear. Percentages use each comparison’s own baseline and are omitted when that baseline is zero. The month average includes elapsed calendar days, including today.

Choose **Add credit-card widget** for cycle spending, estimated bill remaining, and today's detected card purchases. The widget uses the same figures as Accounts and derives the next statement and payment countdowns from configured billing cycles. Across multiple visible cards, figures are combined and countdowns use the earliest dates. The compact widget shows the payment and its countdown. Expanded, the amount due comes first and the next statement has a separate countdown. If a bill amount comes from an EMI offer, the expanded widget labels the estimate. This widget has its own amount visibility switch. Tap it to open Accounts.

## Inbox and Offers

- **Inbox** opens with five recent messages. Use the compact toolbar to switch between message and conversation views, compose, select messages, or apply advanced filters. Search by message text, contact name, or number. Filter by direction, date, sender, or copyable numbers.
- **Offers** is a separate, searchable tab for detected promotional SMS, including sale, discount, and coupon messages. Classification uses text patterns.
- **Conversations** support unread and starred views, sender pinning, muting Workbench alerts, and sender filtering. Select multiple messages to copy or delete Workbench’s copies.
- **Copy OTP** and number chips are available for recognized codes and numbers. You can also select text in the original message. Optional contact access resolves names locally.

## Spending and notifications

- Transaction notifications follow the phone's native notification styling by default. **Settings → Styled Transaction & OTP Cards** enables the optional Workbench design. An unusual-debit insight updates the purchase notification when it is already visible, rather than creating a second alert for that purchase.
- Home spending calculations run in the background. Import progress updates its own card while saved home content remains available; weekly allowance and monthly budget edits reuse the spending index when transaction rules have not changed.

- On **Today**, choose **Set weekly allowance** to confirm a recurring Monday–Sunday spending limit. Choose all personal spending or select categories to keep essentials separate. The card shows the amount left, or how far you are over, and respects the balance visibility control. Changes apply to the whole current week. Unused allowance does not carry over.
- Spending notifications include the remaining weekly allowance after the new purchase, including receipts awaiting SMS import. In **Settings → Mindful Spending**, edit **Weekly Allowance** or switch **Weekly Amount Left on Debits** off. Transaction notifications still require financial alerts and Android notification permission. Transfers, repayments, excluded items and other people's shares follow the existing personal-spending rules. Amounts reflect recorded expenses, not a verified bank balance.

- **Spending** shows weekly and six-month cash flow, monthly totals, an interactive category pie chart, and a breakdown by credit source. Tap a slice or category to open the underlying expenses with merchant, date, and amount.
- Review the original SMS, correct or exclude an expense, and add notes or tags. Use **Settings → Manage categories** to create or rename categories. **Analyze and apply categories** reviews available SMS locally and keeps manual choices.
- Split a debit across categories or people. People splits support equal shares, rupee amounts, and percentages. **Owed to me** tracks outstanding balances and partial or full repayments, with confirmation for suggested SMS matches.
- Open **Budgets** from spending analytics to set monthly category limits and see how much is spent, remaining, or over budget.
- Open **Original expense SMS** to browse a month, search by merchant or sender, and open the original message.
- The **Reminder calendar** shows an agenda for the selected day. Open its reminder cards to snooze, edit, or mark a reminder done.
- In **Settings**, enable financial and OTP alerts and grant the required Android permissions. Financial notifications lead with the signed amount and transaction type. Expand a notification for available bank, masked account, payment method, balance, and reference details. **Copy OTP** copies in one tap when unlocked. Codes are hidden on the lock screen; Notifications → Show OTP when unlocked controls their unlocked display. Workbench PIN protection still requires authentication.
- Enable **Expense location** in Settings to record approximate device location for eligible new expenses. **View spend location on map** opens the saved coordinates when available.

Spending is an estimate based on recognized SMS. Bank formats, unmatched transfers, duplicate alerts, and partial months can affect totals and comparisons.

## Daily spending and bank balances

Open **Activity** to review detected spending by date. Tap the month name to see available months, or tap **Choose Date** to jump to a specific day. Tap the selected date and choose **Show Whole Month** to clear the date filter. Transaction rows show signed amounts, dates and times, From and To, payment method, and category. Tap a row for labeled details and the original SMS. Missing parties appear as Unknown. Receipt time is labeled SMS received. Home and Accounts show the latest bank-reported balance as a starting point. When later posted credits or debits can be matched to that bank and account, the cards show an **Estimated balance**. A newer bank report replaces the starting point. Transaction references help avoid counting duplicate alerts. The chart continues to show bank-reported snapshots. Supported senders include HDFC, Kotak, SBI, ICICI, and Axis. The balance chart plots dated SMS observations for the selected account and shows each change since the previous report. These figures are SMS snapshots. Check your bank for the live balance.

## Trips

1. Use **Trips → +** to name a trip and set its date range. Review SMS-detected expenses, filter by payment method, add manual expenses, and edit dates as needed.
2. Review the original SMS, correct the category or payment method, and choose which expenses to include. Compare potential duplicates and link eligible refunds. The trip uses spending net of linked refunds.
3. Open **Split** to add travelers and choose equal shares, weights, or percentages as defaults. An individual expense can override the payer and use equal shares, custom amounts, or percentages. Attach a receipt or itemize it manually. Foreign-currency entries use a supplied INR exchange rate and date.
4. In **Settle**, record repayments and review outstanding balances. Share the trip as a PDF table or plain text through WhatsApp or another app. Exports highlight uneven splits and splits limited to a subset of travelers.

## ChatGPT and optional model server

**Open in ChatGPT** previews the aggregate spending prompt before sharing it with ChatGPT. **Categorize with ChatGPT** uses a separate preview containing merchant or purpose hints for selected expenses. Review the hints before sharing and confirm the returned suggestions before saving.

For in-app reports and categorization, run the optional Python 3.10+ server with `python3 server/report_server.py`. Set `SMS_REPORT_TOKEN` to a random secret of at least 32 characters and configure one provider:

| Provider | Environment variables |
| --- | --- |
| OpenAI API | `SMS_MODEL_PROVIDER=openai`, `OPENAI_API_KEY`, `OPENAI_REPORT_MODEL` set to a Responses API model supporting JSON mode |
| Local Ollama | `SMS_MODEL_PROVIDER=ollama`, `OLLAMA_MODEL` set to a downloaded local model. Run Ollama on the same host. |

The server listens on `127.0.0.1:8080`. Use a trusted HTTPS reverse proxy with connection and request limits, forward the Authorization header to `POST /report` and `POST /categories`, and avoid logging credentials or bodies. Save the HTTPS base URL and server token in **Settings → Configure model server**. Keep the OpenAI API key on the server. API usage is billed separately from ChatGPT.

## Navigation and appearance

Tabs with previously loaded data keep it visible while Workbench refreshes it in the background. A tab or month can still show a loading state the first time it opens after starting the app. Activity shows the first 25 payments. Use **Show More Payments** to load the next group. [30,000-SMS navigation test](docs/startup-benchmark.md#tab-navigation-with-30000-sms)

- **Home** brings together the latest known balance, income and expenses, spending categories, and shortcuts to Trips, Payments, and Reports.
- **Activity** groups Daily, SMS, and Offers. Use search, payment filters, and sort in the Daily view.
- **Analytics** contains cash flow, spending categories, budgets, and reports. **Accounts** shows recognized bank accounts and their SMS-reported balance history.
- **Settings → Appearance** offers eight color themes, a custom hex accent, and Material You wallpaper colors on Android 12 and later. Choose System, Light, Dark, or AMOLED display mode. The preview updates as you select settings. Reset restores Ocean Blue and System.

Balances and charts reflect imported SMS coverage. Account identifiers and methods appear when supported by the message. Daily opening and closing figures are shown for the selected account when the corresponding dated statement is available.

## Backup and privacy

Enable **Settings → Privacy → Allow screenshots** to capture or share visible Workbench screens. The setting starts off. PIN and OTP screens retain their capture protection.


- **Settings → Backup and restore** exports and restores passphrase-encrypted `.swb` archives containing messages, category edits, splits, and trips. Use Google Drive through Android’s file picker when available, or upload an exported backup through Drive.
- Scheduled encrypted backups write to a chosen document-provider folder. Android controls the run time. Workbench verifies the written archive and shows the last successful backup. Keep the passphrase for restore.
- Workbench stores its inbox in Android app-private Room storage; saved device secrets use Android Keystore protection. **Settings → Workbench PIN lock** adds a six-digit app lock. **Settings → About** shows the installed version and build.

## Build and checks

Use JDK 17, the Gradle **9.6.0** wrapper, AGP **9.5.3**, SDK platform 36 and build-tools 36.0.0. Run from the repository root (`gradlew.bat` on Windows):

```sh
./gradlew test
python -m unittest discover -s checks -p "check_*.py" -v
python checks/run_all.py --gradle
# Original standalone fixtures remain runnable for parity checks:
python checks/run_all.py
./gradlew :app:assembleSideloadDebug :app:assembleSideloadRelease :app:bundlePlayRelease :app:bundlePlayManualRelease
python checks/check_play_manifests.py
adb install -r app/build/outputs/apk/sideload/debug/app-sideload-debug.apk
# Real Room migration tests on a connected emulator:
./gradlew :app:connectedSideloadDebugAndroidTest
# DESTRUCTIVE TO THE EMULATOR SMS INBOX: only use an isolated synthetic emulator.
./gradlew :app:connectedSideloadDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.syntheticInbox=true
```

JUnit adapters execute all fourteen original golden suites plus PIN throttling and legacy backup compatibility with assertions enabled. The standalone runners use the same fixtures. The opt-in instrumented test stages 30,000 synthetic messages from ignored `app/build/` into the emulator’s SMS provider. Room migration tests cover each starting version 1–9 through version 10. CI tests narrow-screen behavior on API 35 and 36. Release signing requires repository secrets. [Security Notes](docs/security-notes.md)

CSV import supports UTF-8 with the header date,merchant,debit,credit,reference. Dates use YYYY-MM-DD, with a positive INR value in exactly one amount column and a unique reference per row. Review possible matches and amount mismatches before selecting missing records.

### Savings Plan and Offline Forecast

Open Analytics → More → Budgets. Select the month, choose **Create savings plan**, and enter take-home income and a savings target. The difference is the spending limit. The balance uses all detected personal spending, including categories without individual budgets.

**Upcoming expense forecast** estimates each of the next seven dates and the next calendar month from up to 84 completed local days. Forecasting starts with at least 14 days of history and spending on three days. A missing day inside that window counts as zero. Import gaps and one-off expenses can materially affect the estimate.

The daily average runs offline by default. Tap **Download model** once to install and activate the seasonal model. It blends weekday, recent 14-day and overall averages. **Import model file** accepts the supplied weekday-spending.swbm. If a personal server is configured, the app downloads the model automatically. With no server, it installs the bundled model immediately. A failed download keeps an active model or uses the bundled model on first install. The canonical shipped seasonal spending forecast parameters are `app/src/main/res/raw/weekday_spending.swbm` (not a test fixture; no personal data). The server serves that file at `/models/weekday-spending.swbm`; for standalone deployments set `SMS_FORECAST_MODEL` to the deployed file. Only model bytes are downloaded. Transactions stay on the phone for forecasting.

## Startup and notification stabilization

Home opens from the saved balance, spending plan, and action summary while refresh runs in the background. Bills/EMIs and transactions needing review are available directly on Home. Financial and OTP notifications have targeted actions; repayment notices distinguish payments from new purchases. Under Alerts → Notifications → Smart alerts, set a low bank balance threshold (zero leaves it off).

See [implementation and validation](docs/performance-ux-review.md) for database migration, recovery behavior, benchmarks, and remaining measurement limits.
