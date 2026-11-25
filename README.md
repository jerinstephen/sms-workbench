# SMS Workbench

Android 8.0+ preview of an SMS organizer and spending dashboard for Indian bank and UPI alerts. Version 0.16.0 updates the 0.4.x through 0.15.0 builds in place. These builds install alongside previews older than 0.4.0. Export an encrypted backup in the previous preview and restore it in 0.4.0 to migrate messages and stars. Re-enable any SMS, contacts or notification permissions you want in the new app. To move messages and stars from the original preview, export an encrypted backup there and restore it here.

## Downloads

**Latest Android preview: 0.24.5 (build 41)** · November 25, 2026 · Android 8.0+

| Download | File |
| --- | --- |
| Android APK | [SMS-Workbench-0.24.5.apk](https://chatgpt.com/library?file_id=libfile_6017872ef94c8191ae4fd15b08cae745&account_id=personal) |
| Matching source archive | [SMS-Workbench-0.24.5-Source.zip](https://chatgpt.com/library?file_id=libfile_03ec7321f44c8191a57c06a312ff9a65&account_id=personal) |

Open the file in ChatGPT Library and select **Download**. Access follows the file's Library permissions.

The checked-in source on `main` is 0.16.0. Use the source archive above for the code that matches the 0.24.5 APK.

## Try the preview

1. Download the APK from [Downloads](#downloads) and install it on an Android device.
2. In **Inbox**, tap **Connect phone SMS**, review the explanation, and allow Android's SMS permission. Workbench copies received and sent SMS into its private inbox. Use **Refresh from phone** to pick up more texts. Repeated syncs merge duplicates and preserve stars. Copies you already imported stay in the Workbench archive if you later revoke the permission or delete the originals.
3. Tap **Try sample data** to explore the charts without connecting your phone inbox. If Android blocks SMS permission, use **Backup → Import SMS XML** and select a compatible XML export. The importer accepts SMS Backup & Restore-style files with an `smses` root and `sms` entries containing `address`, `body`, `type` (received 1 or sent 2), and `date` (epoch milliseconds). The file limit is 32 MiB and the inbox limit is 100,000 messages.
4. Open **Spending** for a six-month chart and category bars with INR amounts and shares. Tap a month in the chart or use the arrows to change periods. **Open in ChatGPT** shows the exact text first. Workbench hands it to the official Android app if it accepts shared text. Otherwise it copies the summary and opens the app or ChatGPT in your browser so you can paste it. This uses the ChatGPT session you already have. Workbench does not request ChatGPT credentials.

The preview works alongside your existing SMS app. The phone connection is read-only and covers SMS, contents of the same Android profile, and user-initiated refreshes. Android 10+ treats READ_SMS as hard restricted, so the device and installer must permit the user to grant it. This APK is a personal sideload preview. A Play Store release would need an eligible SMS permission use case and review.

For a developer-managed device, a standard Android SDK install is `adb install -r SMS-Workbench-0.24.5.apk`. Open Workbench and grant SMS access through the in-app flow after installation. Device or work-profile policy can still block it. A Microsoft SMS Organizer backup is compatible only if it contains the supported XML format. No migration from Microsoft's private Drive backup format is included.

## Contacts and spending reports

In **Inbox → Show contact names**, allow Android Contacts access to display saved names where numbers match. Search accepts names and original numbers. Contacts are read locally into memory. The contact list is excluded from backups and spending reports.

In **Spending**, view **Monthly statistics** for ranked category totals, shares, counts, average expense, and a prior-month comparison when available. Tap a category, including **Other**, to review individual expenses. Tap an expense, choose **Category**, and set a category or exclude it from spending. Category edits stay in encrypted backups and survive a phone refresh.

**Open in ChatGPT** shares the reviewed aggregate statistics only. The report separates identified categories from unclassified or ambiguous payment alerts. Comparisons use the available SMS data, so different coverage or a partial month can affect the change. Use the server in this source release if you use in-app OpenAI generation. It accepts the previous app's request format as well as the expanded statistics.

### SMS and cash-flow charts

**Spending** opens on the current month. Use **Refresh from phone** to analyze SMS newly available to Workbench. The dashboard charts weekly and six-month cash flow, expense categories, detected credit sources, and counts across all imported SMS categories. Income is identified only for credits with explicit salary, pension, interest or dividend wording. Other credits can include transfers. Refunds and FASTag reloads are separate from income and spending. Net flow uses detected credits minus expenses and is not a bank balance. FASTag and toll alerts have a **Toll** inbox filter. Recognized toll fares count toward Transport.

In Spending, tap a category and an expense to see the current category, merchant, amount and original SMS without leaving the editor. Save to return to the expense list, if it still has items.

### Analyze all SMS at once

Tap **Spending → Analyze and apply categories**. If phone SMS access is enabled, Workbench first merges newly available SMS into the encrypted archive. It then checks all available months, recognizes known merchants, and reuses unambiguous previous category choices for exact merchant matches. It saves updates locally in one pass. Manual choices and exclusions stay in effect. Unclear entries remain available under **Review expenses** or the ChatGPT review flow.

### GPT-assisted categories

In **Spending → Categorize with ChatGPT**, Workbench creates a batch of up to 20 of the largest automatically assigned Other or Payments expenses with usable merchant or purpose hints. The editable preview contains those hints and row numbers. It omits SMS sender IDs, amounts, dates, and full SMS messages. Merchant text can still contain a person's name, so review it before sharing. Only share the prompt after checking it.

Open ChatGPT with the previewed prompt, then copy ChatGPT's JSON reply into **Spending → Paste GPT categories**. Tick the categories you want and tap **Apply selected**. Unclear suggestions and already manually categorized expenses stay as they are. Approved categories survive refresh and encrypted backup. If clues are missing, open the expense and edit its category manually.

#### Direct categorization with OpenAI or local Ollama

Run `python3 server/report_server.py` on your computer or private server. Set `SMS_REPORT_TOKEN` to a random secret of at least 32 characters. Choose one provider:

| Provider | Environment variables |
| --- | --- |
| OpenAI API | `SMS_MODEL_PROVIDER=openai`, `OPENAI_API_KEY`, `OPENAI_REPORT_MODEL` set to a Responses model supporting JSON mode |
| Local Ollama | `SMS_MODEL_PROVIDER=ollama`, `OLLAMA_MODEL` set to a downloaded local model name. Run Ollama on the same computer at the default loopback address and disable cloud features in Ollama for local-only processing. |

Expose the Python server (loopback port 8080) through a trusted HTTPS reverse proxy reachable from the phone. Forward both `POST /categories` and, if used, `POST /report`, with the Authorization header, and avoid body logging. Keep your OpenAI key on the server. In Workbench tap **Categorize with ChatGPT → Send to model server**, configure the HTTPS base URL and server access token in Settings, then confirm which suggestions to save. This flow sends only the reviewed prompt. The locally hosted Ollama model runs on your computer. The installed ChatGPT app remains available via the manual copy/paste route and is separate from OpenAI API billing.

## Inbox, OTPs and settings

Find the installed version and build number under **Settings → About**. The inbox starts with five recent messages. With SMS access granted, it refreshes the latest messages when the inbox opens or Android reports an update. Tap **Load older messages** to expand the list. Tap a number chip to copy its original formatting, or open **More numbers** to see the rest. The inbox groups messages by day and keeps phone refresh, contact names, and SMS XML import in the top-right menu. The Spending page puts the monthly summary, category editing and report actions before longer charts.

Switch between **Messages** and **Conversations** in Inbox. Conversations group received and sent texts by sender or phone number, with the latest message first. Tap a group or a sender's name to open the thread. **New SMS** and **Reply in SMS app** open the Android SMS app.

Combine search and category chips with **Advanced filters** for message direction, a date range, sender name or number, and copyable numbers. Filters work in Messages, Conversations, and individual threads.

Tap **Select messages** or long-press a message to select multiple texts. **Select shown** applies to the currently displayed rows. **Delete selected** removes the copies from Workbench and recalculates spending totals. The originals stay in your phone’s SMS app. Workbench remembers deletions when you refresh the phone inbox or import messages again. Encrypted backups also carry these deletion records.

Verification messages have **Copy OTP** in the inbox and message details. It recognizes common numeric and alphanumeric codes, offers a choice if multiple codes match, and lets you select the exact text if the format is unclear. You can also press and hold text in any message details to select an unrecognized code. For a notification action, turn on **Settings → Enable OTP alerts**. The action is available on Workbench's notification for two minutes. The phone must be unlocked. Workbench hides the code from the notification, marks clipboard content sensitive, and does not send OTPs to model providers. Android may restrict delivery of some verification texts to Workbench.

Use **Settings → Configure model server** to save the HTTPS base URL and access token once. Workbench encrypts its local SMS archive and saved model token with separate Android Keystore keys. Older inboxes are migrated on first open. Password-protected export files still use their original portable backup format. The installed ChatGPT app continues to use its existing sign-in. Workbench does not request ChatGPT account credentials or OpenAI API keys.

## Financial SMS and notifications

Workbench recognizes common Indian INR transaction formats and labels purchases, credits, refunds, transfers or withdrawals, and bill notices separately. Only purchase/debit expenses go into spending totals. The original SMS stays available to review. Detection is heuristic and cannot verify a transaction, determine every transfer or match every bank or Axio template.

Open **Settings → Enable financial SMS alerts** and grant SMS and Android notification permissions. Workbench checks incoming texts locally and posts a private notification for recognized financial messages, with no sender, amount or SMS body in the notification. Tap it to open Spending and use **Refresh from phone** to include the latest messages. Alerts require the Android installer to allow restricted SMS permissions. Bill alerts notify on receipt of a recognized bill notice.

## Backup and restore

Open **Backup → Export encrypted backup**, select Google Drive if your file picker offers it, and choose a passphrase. If Drive does not appear, save the encrypted `.swb` file to Downloads and upload it using the Google Drive app. Restore by selecting the `.swb` file and entering the same passphrase. Restore merges with existing messages and preserves stars. Download the file first if Drive is unavailable in your picker.

Backups use AES-256-GCM with a fresh salt and IV and PBKDF2-HMAC-SHA-256. Keep the passphrase separately. The app cannot recover a forgotten passphrase. Google Drive backup is manual in this preview. Android system backup is disabled for the imported inbox. The working inbox is stored in the app's private Android storage.

## Split an expense by category

Open a debit in Inbox or recent financial activity and tap **Split expense**. In Spending, you can also open a category and select a debit. Choose two or more categories and allocate the full debit before saving. Each category receives its allocated amount and the monthly report counts the original debit once overall. Your split survives rescans and encrypted backups.

## Split an expense with people

Open a debit and tap **Split with people**. Add the people who shared the expense and choose equal shares, custom rupee amounts, or percentages. Spending shows your share. Cash flow keeps the original debit. If the debit also has a category split, the chart allocates your share across those categories proportionally. Shares and category allocations round to paise, with ties assigned in row order.

Open **Spending → Owed to me** for balances across months. Select a person and expense to record a partial or full repayment. Suggested payment SMS must be received after the expense, fit the remaining amount, and name the payer. Verify the SMS before confirming. Confirmed SMS repayments appear in cash flow outside income and other credits. Manual repayments update the balance, and only an SMS match classifies an incoming credit. Removing a repayment makes it owed again. Share edits preserve repayments and require enough share to cover the sum already paid. Encrypted backups include splits and repayments. If a restored expense already has a split on your phone, your local split takes precedence.

## Split trip expenses

Open the **Trips** tab and tap **+**. Name the trip and select both dates. Workbench includes both days in the device time zone at creation. Review each day, filter by payment method, and uncheck personal or duplicated purchases. Tap an SMS expense to expand its original message. Use **Expense options** to correct its payment method or change its payer and shares. Tap **+** in a trip to add a manual expense with a vendor, amount, date, time and payment method. Manual expenses count toward trip totals, splits and reports. A possible duplicate marker is a prompt to review both alerts before excluding one. When an SMS lacks a clear transaction timestamp, the trip shows when the SMS arrived.

Tap **Split** to add travelers and see who paid, their shares, balances, and settlement instructions. Tap **Preview report → Copy report** for plain text that can be pasted into WhatsApp or Notes. The report contains sanitized expense labels, timestamps, payment totals and settlement instructions. It uses SMS-detected expenses and may omit cash or other purchases without an SMS.

Trips and edits are encrypted on this device and kept by the stable SMS identifier when you refresh. Existing SMS backup files cover the SMS archive. Trip records, reconciled links, and settlements are included when you export an encrypted Workbench backup. Restoring a trip already on this device keeps the local version.

## Reconcile and settle trips

In **Review**, compare both SMS alerts before linking duplicates. Keep both for separate purchases. The linked alert can be expanded and unlinked. Link a supported refund alert from a purchase’s details, including a refund received after the trip. The trip totals and balances use net spending, and a prior payment may leave an overpayment.

After **Split**, open **Settle** to record a repayment or confirm a suggested incoming payment. Open the same screen to undo recorded payments. Copied reports include repayment history and remaining balances. Records stay on-device unless exported in an encrypted archive.

## Trip defaults, receipts and currency

Use **Split → Trip share defaults** to choose equal shares, weights or percentages. Each expense can use the trip defaults, equal shares or custom amounts. Open **Receipt and items** in expense details to attach a photo up to 2 MB and itemize it manually. Foreign-currency manual expenses require the original amount, currency code, a user-supplied INR rate and the date of that rate. All settlements are in INR.

In **Backup**, enable daily encrypted backups, choose a writable document-provider folder, and set a backup passphrase. Android controls the run time. Workbench writes a new archive, reopens and verifies it, then updates the last-success timestamp. Keep the passphrase for restoring on another device.

## Daily finance and inbox

Use **Spending** to search SMS-detected expenses, set monthly category budgets, and open upcoming bills or reminders. Add notes, tags and categories in expense details. A confirmed bill payment marks the bill paid. A travel or appointment alert needs an unambiguous date and time. Workbench schedules private due reminders when finance notifications are enabled.

Open a conversation’s sender options or long-press a conversation to pin it, mute Workbench finance notifications, or filter the sender. The **Unread** and **Filtered senders** filters apply to Workbench. **Settings → Workbench PIN lock** protects the main app and Trips when returning after leaving the app.

## Expense reports

The inbox and transaction parsing run locally. The spending screen is an estimate based on recognized SMS, not a bank statement. It can miss unfamiliar formats and may still include transfers or alerts sent by more than one source. Amounts are grouped using simple merchant and payment keywords. The app sends only the month and fixed category totals when you request a report. This excludes message bodies, phone numbers, senders, merchants and OTPs.

### In-app OpenAI reporting

The source includes a single-user Python backend using the OpenAI Responses API. You can use the copy/share flow without this backend. To generate reports inside the app:

1. On a host with Python 3.10+, set `OPENAI_API_KEY`, `OPENAI_REPORT_MODEL` to a Responses API model available to your account, and `SMS_REPORT_TOKEN` to a randomly generated string of at least 32 characters. Keep the OpenAI key on the server.
2. Run `python3 server/report_server.py`. The service listens on `127.0.0.1:8080`. Put it behind an HTTPS reverse proxy that forwards `POST /report` and the Authorization header, limits request size, and avoids logging headers or bodies. This helper is for personal use. A public deployment would need per-user authentication and quotas.
3. In **Spending → Generate report in app**, enter the full HTTPS URL ending in `/report` and your report token. Only the URL is remembered between requests.

OpenAI API usage is billed separately from ChatGPT. No account or backend has been provisioned as part of this preview.

## Build and checks

Open the project in Android Studio with JDK 17+, Gradle 8.11.1 and Android SDK 35, then run an app debug build. From a configured shell, use `gradle :app:assembleDebug`.

```sh
mkdir -p /tmp/sms-workbench-check
javac -d /tmp/sms-workbench-check app/src/main/java/app/smsworkbench/{OtpCode,SmsNumbers,FinanceSms,Ledger,SpendingReport,CategoryReview,BulkCategorizer,MonthAnalytics,InboxFilter,CategorySplit,PeopleSplit,Trip,TripBook,TripReconciliation,TripExtras,WorkbenchData,DailyLedger,DueReminder,FinanceAdjustments,Archive,Vault}.java checks/CoreCheck.java
java -cp /tmp/sms-workbench-check app.smsworkbench.CoreCheck
python3 -m unittest checks/check_server.py
```

## Feature parity backlog

| Area | Preview | Remaining work |
| --- | --- | --- |
| Messaging | Permission-based phone SMS sync, XML import, offline categorization, advanced filters, stars, OTP filter, conversation threads, bulk delete in Workbench | Default SMS role, live SMS/MMS send and receive, dual-SIM, unread filter, spam blocking, quick reply, notifications, delivery states, and personalization |
| Reminders | Inbox category for recognizable reminder messages | Parse dates and times, local notifications, custom reminders, travel and appointment cards, and actions like check-in or PNR lookup |
| Passbook | Six-month trend and monthly category bars from recognized outgoing alerts | Account-level balances, credits, transfers and refund reconciliation, categorization edits, and broader bank format coverage |
| Drive | Manual encrypted file backup and merge restore | Google Drive authorization, scheduled backup, retention, and restore verification across phones |
| Extra features | Promotional SMS category | Curated offers if a provider is available, dark theme, translation, and train status with a data provider |
| AI | Share aggregate prompt with ChatGPT, optional in-app report backend | Live deployment and end-to-end validation with a configured OpenAI account |

Default SMS behavior requires a complete messaging implementation and device testing before it can replace an existing inbox. See [Android Telephony](https://developer.android.com/reference/android/provider/Telephony) and [Google Play SMS permissions](https://support.google.com/googleplay/android-developer/answer/10208820). See [Drive app data](https://developers.google.com/workspace/drive/api/guides/appdata) for automatic backup and [OpenAI API key safety](https://help.openai.com/en/articles/5112595-best-practices-for-api-key-safety) for server deployment.
