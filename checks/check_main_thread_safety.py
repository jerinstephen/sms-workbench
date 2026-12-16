"""Audit and JVM regression checks for lock-free UI reads and background binder preparation."""

import re
import subprocess
import unittest
from pathlib import Path


def read(rel: str) -> str:
    return Path(rel).read_text(encoding="utf-8")


class MainThreadSafetyCheck(unittest.TestCase):
    def test_payment_binding_keeps_inbox_scans_off_main(self):
        binder = read("app/src/main/java/app/smsworkbench/PaymentSheetBinder.java")
        bind = binder.split("static View inflateAndBind(", 1)[1].split("private static void addFlowPill", 1)[0]
        self.assertNotIn("TransferDetector.findSuggestionFor(", bind)
        self.assertNotIn("for (var m : allMessages)", bind)
        self.assertIn("readPayeeCount(() -> countOtherPayments(", bind)
        main = read("app/src/main/java/app/smsworkbench/MainActivity.java")
        payment = main.split("private void showRedesignedPayment(", 1)[1].split("private void bindPayment(", 1)[0]
        self.assertIn("TransferDetector.findSuggestionFor(", payment.split("readCategory(() -> {", 1)[1])

    def test_workbench_store_keeps_ui_lock_free_and_isolates_revision_lock(self):
        store = read("app/src/main/java/app/smsworkbench/WorkbenchStore.java")
        self.assertIn("REVISION_LOCK", store)
        self.assertIn("PAYEE_RULE_CACHE", store)

        rev_block = store.split("private static void ensureRevisionsLoaded(", 1)[1].split("private void bumpRevisions(", 1)[0]
        self.assertIn("synchronized (REVISION_LOCK)", rev_block)
        self.assertNotIn("synchronized (LOCK)", rev_block)

        rules_block = store.split("Map<String, PayeeRule> allPayeeRules()", 1)[1].split("Map<String, PayeeRule> payeeRulesForUi(", 1)[0]
        peek_pos = rules_block.index("PAYEE_RULE_CACHE.peekCopy()")
        main_pos = rules_block.index("Looper.myLooper()")
        lock_pos = rules_block.index("synchronized (LOCK)")
        self.assertLess(peek_pos, lock_pos)
        self.assertLess(main_pos, lock_pos)

        weekly_block = store.split("WeeklyAllowanceState weeklyAllowance(", 1)[1].split("FinanceState readFinanceState()", 1)[0]
        sync_close = weekly_block.index("        }\n", weekly_block.index("synchronized (LOCK)"))
        ledger_build = weekly_block.index("SpendingLedger.build(")
        self.assertGreater(ledger_build, sync_close, "SpendingLedger.build must run outside synchronized (LOCK)")

    def test_binders_and_alerts_expose_nonblocking_fast_paths(self):
        alerts = read("app/src/main/java/app/smsworkbench/AlertHistory.java")
        has_cached = alerts.split("static boolean hasUnreadCached(", 1)[1].split("static boolean hasUnread(", 1)[0]
        self.assertIn("cachedUnread", has_cached)
        self.assertIn("Looper.myLooper()", has_cached)

        today_binder = read("app/src/main/java/app/smsworkbench/TodayScreenBinder.java")
        self.assertIn("boolean nextBillReady", today_binder)
        self.assertIn("pickNextBill(", today_binder)
        today_bind = today_binder.split("static View inflateAndBind(", 2)[-1]
        self.assertNotIn("WaitListStore.", today_bind)
        self.assertNotIn("messages.stream()", today_bind)
        heavy_ui_calls = (
            "CardBillingSummary.from(",
            "CardBillingSummary.nextUpcomingDue(",
            "BankBalances.history",
            "CardAccounts.index",
            "CardAccounts.estimate",
        )
        for heavy in (*heavy_ui_calls, "SpendingLedger.build"):
            self.assertNotIn(heavy, today_bind)

        plan_binder = read("app/src/main/java/app/smsworkbench/PlanScreenBinder.java")
        self.assertIn("record Prepared(", plan_binder)
        self.assertIn("static String quickSubtitle(", plan_binder)
        self.assertIn("static Prepared prepare(", plan_binder)
        plan_bind = plan_binder.split("static View inflateAndBind(", 2)[-1]
        for heavy in heavy_ui_calls:
            self.assertNotIn(heavy, plan_bind)

        activity_binder = read("app/src/main/java/app/smsworkbench/ActivityScreenBinder.java")
        self.assertIn("record Prepared(", activity_binder)
        self.assertIn("static Prepared prepare(", activity_binder)
        self.assertIn("ParsedSmsIndex.filterFinancial(", activity_binder)
        self.assertIn("Trip.effectiveInstant(", activity_binder)
        self.assertIn("Trip.effectiveMs(", activity_binder)
        activity_bind = activity_binder.split("static View inflateAndBind(", 2)[-1]
        for heavy in heavy_ui_calls:
            self.assertNotIn(heavy, activity_bind)

        self.assertIn("ParsedSmsIndex.filterFinancial(", plan_binder)

        insights_binder = read("app/src/main/java/app/smsworkbench/InsightsScreenBinder.java")
        self.assertIn("record Prepared(", insights_binder)
        self.assertIn("static Prepared prepare(", insights_binder)
        insights_inflate = insights_binder.split("static View inflateAndBind(", 1)[1].split("private static View buildCategoryRow(", 1)[0]
        self.assertIn("prepared.model()", insights_inflate)
        self.assertNotIn("SpendingLedger.build(", insights_inflate)
        self.assertNotIn("new SpendingReport(", insights_inflate)
        self.assertNotIn("DerivedInsights.", insights_inflate)
        self.assertNotIn("WaitListStore.", insights_inflate)
        for heavy in heavy_ui_calls:
            self.assertNotIn(heavy, insights_inflate)

        accounts_binder = read("app/src/main/java/app/smsworkbench/AccountsScreenBinder.java")
        accounts_bind = accounts_binder.split("static void bindAccounts(", 1)[1]
        for heavy in heavy_ui_calls:
            self.assertNotIn(heavy, accounts_bind)
        self.assertNotIn("BankBalances.accountLabel", accounts_bind)

        report_src = read("app/src/main/java/app/smsworkbench/SpendingReport.java")
        self.assertIn("SpendingLedger spending", report_src)

    def test_main_activity_avoids_main_thread_heavy_calls_and_stale_captures(self):
        main = read("app/src/main/java/app/smsworkbench/MainActivity.java")
        self.assertNotIn("PlanScreenBinder.subtitleFor(", main)
        self.assertIn("PlanScreenBinder.quickSubtitle(", main)
        self.assertIn("preparePlanInBackground()", main)
        self.assertIn("prepareActivityInBackground()", main)
        self.assertIn("prepareInsightsInBackground()", main)
        self.assertIn("tabWorker", main)
        self.assertIn("maintenanceWorker", main)
        self.assertIn("renderedThemeHash", main)
        self.assertIn("PreparedCache", main)
        self.assertIn("idleArchiveMaintenanceScheduled", main)
        self.assertIn("syncExternalDirtyDelta()", main)
        self.assertIn("dropStaleDateOrZoneEntries(", main)
        self.assertIn("prepareFromAggregates(", main)
        self.assertNotIn("now - computedAt < 60_000", main)
        self.assertNotIn("now - weeklyAllowanceLoadedAt < 60_000", main)
        self.assertIn("private void buildShell()", main)
        self.assertIn("private void showPage(", main)
        self.assertIn("tabScrollY", main)
        nav_block = main.split("private void navigate(String destination)", 1)[1].split("private void loadInboxPage(", 1)[0]
        self.assertIn("showPage(destination);", nav_block)
        self.assertNotIn("render();", nav_block)
        show_block = main.split("private void showPage(String targetPage)", 1)[1].split("private void updateUndoSlot()", 1)[0]
        self.assertNotIn("inflate(R.layout.shell_main", show_block)
        self.assertIn("updateNavigationTabs();", show_block)
        self.assertNotIn("loadFullInboxAsync(", nav_block)
        ensure_block = main.split("private void ensureDestinationData()", 1)[1].split("private record LoadedInboxBundle(", 1)[0]
        self.assertNotIn("loadFullInboxAsync(", ensure_block)
        ded_block = main.split("private void deductionsScreen()", 1)[1].split("private void insightsScreen()", 1)[0]
        self.assertNotIn("loadFullInboxAsync(", ded_block)
        self.assertIn("warmCurrentMonthTabsInBackground()", main)
        self.assertIn("commitPreparedResult(", main)
        self.assertIn("THREAD_PRIORITY_BACKGROUND", main)
        self.assertIn("prepareForMonth(", main)
        self.assertIn("long contentSignature()", read("app/src/main/java/app/smsworkbench/PlanScreenBinder.java"))
        self.assertIn("long contentSignature()", read("app/src/main/java/app/smsworkbench/ActivityScreenBinder.java"))
        self.assertNotIn("Loading Plan…", read("app/src/main/java/app/smsworkbench/PlanScreenBinder.java"))
        self.assertNotIn("Loading Activity…", read("app/src/main/java/app/smsworkbench/ActivityScreenBinder.java"))
        self.assertNotIn("Loading Balance After Commitments…", read("app/src/main/java/app/smsworkbench/DeductionsScreenBinder.java"))
        self.assertNotIn("Loading Balance After Commitments…", read("app/src/main/java/app/smsworkbench/DeductionsScreenBinder.java"))
        self.assertNotIn("Loading Your Local Ledger", read("app/src/main/java/app/smsworkbench/TodayScreenBinder.java"))
        self.assertIn("Loading Balance After Commitments", read("app/src/main/java/app/smsworkbench/DeductionsScreenBinder.java"))
        for bad in ("SpendingReport", "SpendingLedger.build", "DerivedInsights.", "BankBalances.history", "CardAccounts.", "CardBillingSummary.", "WaitListStore."):
            self.assertNotIn(bad, show_block)

        ded_binder = read("app/src/main/java/app/smsworkbench/DeductionsScreenBinder.java")
        ded_build = ded_binder.split("static View buildView(", 1)[1]
        self.assertNotIn("WorkbenchDatabase", ded_build)
        self.assertNotIn("SpendingLedger.build", ded_build)
        self.assertIn("DeductionsModel.Prepared", ded_build)

        self.assertIn("tab_switch ", main)
        self.assertIn("Choreographer.getInstance().postFrameCallback", main)
        self.assertIn("private YearMonth activityMonth =", main)
        self.assertIn("cachedActivityPrepared(activityMonth)", main)
        self.assertNotIn("item.allowanceValueText(), item.allowanceDetailText()", read("app/src/main/java/app/smsworkbench/AccountsScreenBinder.java"))

        store = read("app/src/main/java/app/smsworkbench/WorkbenchStore.java")
        self.assertIn("dirtyDeltaSince(", store)
        self.assertIn("monthSpendSummary(", store)
        self.assertIn("hasFreshTransactionIndex(", store)
        self.assertIn("readFinancialMessagesInRange(", store)
        self.assertIn("readBalanceCardSource()", store)
        self.assertIn("readRecentAccountMessages(", store)
        self.assertIn("accountKeys", store)
        self.assertIn("cardKeys", store)
        self.assertIn("deltaForMessages(", store)

        room_db = read("app/src/main/java/app/smsworkbench/WorkbenchDatabase.java")
        self.assertIn("MIGRATION_11_12", room_db)
        self.assertIn("recentAccountFingerprints(", room_db)

        summary_ctrl = read("app/src/main/java/app/smsworkbench/HomeSummaryController.java")
        self.assertIn("refreshBalancesAndCards(", summary_ctrl)
        self.assertIn("warmWorker", main)
        self.assertIn("homeCardWorker", main)

        gate = read("app/src/main/java/app/smsworkbench/GateActivity.java")
        self.assertIn("PreparedCache.clearAll()", gate)
        self.assertIn("onLockCleared()", gate)

        needs_block = main.split("private boolean hasUnresolvedNeedsYou()", 1)[1].split("private void todayShellScreen()", 1)[0]
        self.assertIn("AlertHistory.hasUnreadCached(", needs_block)
        self.assertNotIn("AlertHistory.read(", needs_block)

        plan_block = main.split("private void planShellScreen()", 1)[1].split("private void deductionsScreen()", 1)[0]
        self.assertIn("payeeRulesForUi(", plan_block)
        self.assertNotIn("store.allPayeeRules()", plan_block)

        insights_block = main.split("private void insightsScreen()", 1)[1].split("private void chooseInsightsMonth()", 1)[0]
        self.assertIn("prepareInsightsInBackground()", insights_block)
        self.assertNotIn("store.allPayeeRules()", insights_block)
        self.assertNotIn("WaitListStore.", insights_block)
        self.assertNotIn("InsightsScreenBinder.prepare(", insights_block)

        accounts_block = main.split("private void accountsScreen()", 1)[1].split("private void toggleShowBalanceInPlace()", 1)[0]
        self.assertIn("prepareAccountsInBackground()", accounts_block)
        self.assertNotIn("CardBillingSummary.", accounts_block)
        self.assertNotIn("CardAccounts.estimate", accounts_block)
        self.assertNotIn("BankBalances.history", accounts_block)

        toggle_block = main.split("private void toggleShowBalanceInPlace()", 1)[1].split("private AccountsScreenBinder.Callbacks accountsCallbacks()", 1)[0]
        self.assertNotIn("render()", toggle_block)
        self.assertNotIn("showPage(", toggle_block)

        callbacks_head = main.split("private AccountsScreenBinder.Callbacks accountsCallbacks()", 1)[1].split("@Override public void onHideCard(", 1)[0]
        self.assertNotIn("render()", callbacks_head)
        self.assertNotIn("showPage(", callbacks_head)
        select_acct_block = main.split("@Override public void onSelectBalanceAccount(", 1)[1].split("@Override public void bindBalanceVisibilityUpdater(", 1)[0]
        self.assertNotIn("render()", select_acct_block)
        self.assertNotIn("showPage(", select_acct_block)
        accounts_header = show_block.split("\"Accounts\".equals(page)", 1)[1].split("if (messagePage() && archiveReady)", 1)[0]
        self.assertNotIn("showPage(", accounts_header)
        self.assertNotIn("render()", accounts_header)

        self.assertIn("prepareBalanceHistoryInBackground()", main)
        self.assertIn("dirtyAccountKeys", main)
        self.assertIn("dirtyCardKeys", main)
        self.assertIn("needBalanceHistory", main)
        self.assertIn("\":bank:\"", main)
        self.assertIn("\":card:\"", main)

        activity_block = main.split("private void activityScreen()", 1)[1].split("private boolean showBalance = true;", 1)[0]
        self.assertIn("payeeRulesForUi(", activity_block)
        self.assertNotIn("store.allPayeeRules()", activity_block)

        payment_block = main.split("private void showRedesignedPayment(", 1)[1].split("private void transactionActions(", 1)[0]
        self.assertIn("payeeRulesForUi(", payment_block)
        self.assertNotIn("new ArrayList<>(store.allPayeeRules()", payment_block)

        batch_block = main.split("private void applyFlowBatchWithUndo(", 1)[1].split("private void recordNotMeAlert(", 1)[0]
        self.assertNotIn("new ArrayList<>(store.allPayeeRules()", batch_block)

    def test_restored_entry_points_and_hardening(self):
        main = read("app/src/main/java/app/smsworkbench/MainActivity.java")
        for needle in (
            "openAccounts()",
            "openExpectedEmis()",
            "openOwedToMe()",
            "openWeeklyRecap()",
            "openRecurringCharges()",
            "openSearchAll()",
            "openOriginalMessages()",
            "\"Offers\"",
            "choose(STATEMENT_CSV, false)",
        ):
            self.assertIn(needle, main)

        app_tasks = read("app/src/main/java/app/smsworkbench/AppTasks.java")
        self.assertIn("executeBackgroundJob(", app_tasks)
        self.assertIn("AppTasks.executeBackgroundJob(", read("app/src/main/java/app/smsworkbench/ScheduledBackups.java"))
        self.assertIn("AppTasks.executeBackgroundJob(", read("app/src/main/java/app/smsworkbench/SmartAlertJob.java"))

        pin_view = read("app/src/main/java/app/smsworkbench/PinUnlockView.java")
        update_block = pin_view.split("private void update()", 1)[1].split("private TextView label(", 1)[0]
        self.assertIn("int entered = typed.length();", update_block)
        self.assertNotIn("int count = 1;", update_block)
        self.assertNotIn("length == ", update_block)

        gate = read("app/src/main/java/app/smsworkbench/GateActivity.java")
        lock_block = gate.split("void configureLock()", 1)[1].split("private EditText secretEntry(", 1)[0]
        self.assertIn("typed.length() < 6 || typed.length() > 12", lock_block)
        self.assertEqual(lock_block.count("WidgetUpdater.updateAll(this);"), 2)

    def test_stability_and_api26_regression_guards(self):
        wait_receiver = read("app/src/main/java/app/smsworkbench/WaitListReceiver.java")
        on_receive = wait_receiver.split("public void onReceive(", 1)[1].split("private static void handleAction(", 1)[0]
        self.assertIn("goAsync()", on_receive)
        self.assertIn("BroadcastWork.execute(", on_receive)
        self.assertNotIn("WaitListStore.", on_receive)

        trip = read("app/src/main/java/app/smsworkbench/TripActivity.java")
        manual_block = trip.split("private void manualExpense(", 1)[1].split("private void addToWaitListAsync(", 1)[0]
        self.assertNotIn("WaitListStore.", manual_block)
        self.assertIn("addToWaitListAsync(", manual_block)

        store = read("app/src/main/java/app/smsworkbench/WorkbenchStore.java")
        rebuild_block = store.split("int rebuildParsedIndex(", 1)[1].split("private Map<String, SpendingLedger.WorkbenchStoreFlowOverride>", 1)[0]
        self.assertIn("clearPageCache();", rebuild_block)
        self.assertNotIn("pageCache.clear();", rebuild_block)

        config = read("app/src/main/java/app/smsworkbench/MoneyWidgetConfigActivity.java")
        self.assertIn("AppTasks.execute(this::loadCards)", config)

        self.assertNotIn("readAllBytes()", read("app/src/main/java/app/smsworkbench/AutoCategorizer.java"))
        for cls in ("CardPaymentPlan.java", "MindfulProgrammeActivity.java"):
            self.assertNotRegex(read("app/src/main/java/app/smsworkbench/" + cls), r"(?<!Collectors)\.toList\(")
        for cls in ("MindfulProgrammeActivity.java", "ParsingCoverageActivity.java"):
            src = read("app/src/main/java/app/smsworkbench/" + cls)
            self.assertIn("SDK_INT>=28", src.replace(" ", ""))

        main = read("app/src/main/java/app/smsworkbench/MainActivity.java")
        check_buy = main.split("private void checkBeforeYouBuy()", 1)[1].split("private record PauseSheetPrep", 1)[0]
        self.assertIn("readFinancialMessagesInRange(", check_buy)
        for needle in (
            "withFullArchive(() -> dailyScreen().budgets())",
            "withFullArchive(() -> dailyScreen().reminders())",
            "withFullArchive(() -> dailyScreen().search())",
            "withFullArchive(() -> dailyScreen().originalMessages())",
            "withFullArchive(() -> dailyScreen().manageCategories())",
        ):
            self.assertIn(needle, main)
        daily_screen = read("app/src/main/java/app/smsworkbench/DailyScreen.java")
        results_block = daily_screen.split("void results(DailyLedger.Query query, int page)", 1)[1].split("void edit(Ledger.Message message)", 1)[0]
        self.assertIn("host.runOffMain(", results_block)

        pro_billing = read("app/src/store/java/app/smsworkbench/ProBilling.java")
        self.assertIn("BillingResponseCode.OK", pro_billing)

    def test_java_main_thread_safety_suite_passes(self):
        excluded = {
            "MoneyWidget.java",
            "FinancialProjection.java",
            "HomeSummaryController.java",
            "DailyJournalRepository.java",
            "LedgerQueryRepository.java",
            "JournalMutationCoordinator.java",
        }
        java_files = sorted(str(p) for p in Path("app/src/main/java/app/smsworkbench").rglob("*.java"))
        pure_files = [
            p for p in java_files
            if Path(p).name not in excluded
            and "import android" not in Path(p).read_text(encoding="utf-8")
        ]
        pure_files.append("checks/MainThreadSafetyCheck.java")
        out_dir = Path("build/main_thread_safety_check")
        out_dir.mkdir(parents=True, exist_ok=True)
        compile_res = subprocess.run(
            ["javac", "-encoding", "UTF-8", "-d", str(out_dir), *pure_files],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(compile_res.returncode, 0, compile_res.stderr)
        run_res = subprocess.run(
            ["java", "-ea", "-cp", str(out_dir), "app.smsworkbench.MainThreadSafetyCheck"],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(run_res.returncode, 0, run_res.stdout + "\n" + run_res.stderr)
        self.assertIn("ALL PASSED", run_res.stdout)


if __name__ == "__main__":
    unittest.main()
