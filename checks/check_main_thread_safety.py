"""Audit and JVM regression checks for lock-free UI reads and background binder preparation."""

import subprocess
import unittest
from pathlib import Path


def read(rel: str) -> str:
    return Path(rel).read_text(encoding="utf-8")


class MainThreadSafetyCheck(unittest.TestCase):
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

        plan_binder = read("app/src/main/java/app/smsworkbench/PlanScreenBinder.java")
        self.assertIn("record Prepared(", plan_binder)
        self.assertIn("static String quickSubtitle(", plan_binder)
        self.assertIn("static Prepared prepare(", plan_binder)

        activity_binder = read("app/src/main/java/app/smsworkbench/ActivityScreenBinder.java")
        self.assertIn("record Prepared(", activity_binder)
        self.assertIn("static Prepared prepare(", activity_binder)

    def test_main_activity_avoids_main_thread_heavy_calls_and_stale_captures(self):
        main = read("app/src/main/java/app/smsworkbench/MainActivity.java")
        self.assertNotIn("PlanScreenBinder.subtitleFor(", main)
        self.assertIn("PlanScreenBinder.quickSubtitle(", main)
        self.assertIn("preparePlanInBackground()", main)
        self.assertIn("prepareActivityInBackground()", main)

        needs_block = main.split("private boolean hasUnresolvedNeedsYou()", 1)[1].split("private void todayShellScreen()", 1)[0]
        self.assertIn("AlertHistory.hasUnreadCached(", needs_block)
        self.assertNotIn("AlertHistory.read(", needs_block)

        plan_block = main.split("private void planShellScreen()", 1)[1].split("private void insightsScreen()", 1)[0]
        self.assertIn("payeeRulesForUi(", plan_block)
        self.assertNotIn("store.allPayeeRules()", plan_block)

        activity_block = main.split("private void activityScreen()", 1)[1].split("private boolean showBalance = true;", 1)[0]
        self.assertIn("payeeRulesForUi(", activity_block)
        self.assertNotIn("store.allPayeeRules()", activity_block)

        payment_block = main.split("private void showRedesignedPayment(", 1)[1].split("private void transactionActions(", 1)[0]
        self.assertIn("payeeRulesForUi(", payment_block)
        self.assertNotIn("new ArrayList<>(store.allPayeeRules()", payment_block)

        batch_block = main.split("private void applyFlowBatchWithUndo(", 1)[1].split("private void recordNotMeAlert(", 1)[0]
        self.assertNotIn("new ArrayList<>(store.allPayeeRules()", batch_block)

    def test_java_main_thread_safety_suite_passes(self):
        excluded = {
            "CardPaydayWidget.java",
            "CreditCardWidget.java",
            "DailySpendingWidget.java",
            "UpiPaydayWidget.java",
            "FinancialProjection.java",
            "HomeSummaryController.java",
        }
        java_files = sorted(str(p) for p in Path("app/src/main/java/app/smsworkbench").glob("*.java"))
        pure_files = [
            p for p in java_files
            if Path(p).name not in excluded
            and "import android" not in Path(p).read_text(encoding="utf-8")
        ]
        pure_files.append("checks/MainThreadSafetyCheck.java")
        out_dir = Path("checks/out/main_thread_safety_check")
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
