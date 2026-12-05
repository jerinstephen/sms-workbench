# Background Work

JobScheduler owns SMS synchronization, scheduled backups, and smart alert retries. WorkManager owns periodic widget refreshes. Short receiver, PIN, and billing work uses the bounded two-worker AppTasks executor (32 waiting tasks). SMS jobs have a separate single-worker executor with one pending slot so a stopped reader cannot overlap a replacement worker. Activities retain their existing lifecycle-owned executors.

BroadcastWork gives receiver tasks an eight-second lifetime including queue time, finishes exactly once in a finally block or watchdog, and interrupts timed-out tasks. Expense location uses at most three seconds waiting for a fresh fix; it releases its listener in finally and never takes ownership of a PendingResult.

The sideload edition retains ACCESS_BACKGROUND_LOCATION behind explicit expense-location opt-in and Android permission consent. Receipt-time capture happens while the activity may be closed. Foreground-only access cannot preserve that behavior, and last-known location is neither necessarily accessible in the background nor necessarily recent enough (the existing five-minute freshness requirement remains). Play editions do not include this permission. Coordinates remain encrypted with the device key; no coordinates or SMS content are logged.
