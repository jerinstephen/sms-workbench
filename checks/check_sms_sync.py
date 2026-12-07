"""Audit and JVM regression checks for SMS sync progress, lock ordering, and UI state guards."""

import subprocess
import unittest
from pathlib import Path


def read(rel: str) -> str:
    return Path(rel).read_text(encoding="utf-8")


class SmsSyncCheck(unittest.TestCase):
    def test_phone_inbox_reports_before_skips_and_prefilters(self):
        scanner = read("app/src/main/java/app/smsworkbench/PhoneInboxScanner.java")
        phone = read("app/src/main/java/app/smsworkbench/PhoneInbox.java")
        self.assertIn("progress.onProgress(0, total, Collections.emptyList());", scanner)
        progress_pos = scanner.index("progress.onProgress(seen, total")
        filter_pos = scanner.index("BankSmsScope.mightInclude")
        self.assertGreater(progress_pos, 0)
        self.assertGreater(filter_pos, progress_pos, "Progress must update before filtering skips non-bank SMS")
        self.assertIn("PhoneInboxScanner.scan(", phone)

    def test_store_sync_does_not_hold_lock_during_scan(self):
        store = read("app/src/main/java/app/smsworkbench/WorkbenchStore.java")
        self.assertIn("SMS_SYNC_LOCK", store)
        sync_block = store.split("WorkbenchData syncNewSms(PhoneInbox.Progress progress)", 1)[1].split("WorkbenchData mergeIncoming", 1)[0]
        self.assertIn("synchronized (SMS_SYNC_LOCK)", sync_block)
        # Ensure PhoneInbox.read runs inside SMS_SYNC_LOCK before the LOCK write block.
        scan_pos = sync_block.index("PhoneInbox.read(")
        write_lock_pos = sync_block.index("synchronized (LOCK)", sync_block.index("readDeletedOnly()"))
        self.assertLess(scan_pos, write_lock_pos)

    def test_main_activity_guards_reentry_and_hides_welcome_during_import(self):
        main = read("app/src/main/java/app/smsworkbench/MainActivity.java")
        binder = read("app/src/main/java/app/smsworkbench/TodayScreenBinder.java")
        self.assertIn("smsExecutor", main)
        connect_block = main.split("private void connectSms()", 1)[1].split("new AlertDialog.Builder", 1)[0]
        self.assertIn("if (importingSms)", connect_block)
        recent_block = main.split("private void refreshRecentSms()", 1)[1].split("runBackground", 1)[0]
        self.assertIn("importingSms", recent_block)
        sync_block = main.split("private void syncSms()", 1)[1].split("private PaydayPlan.Today homePlan;", 1)[0]
        self.assertIn("if (importingSms) return;", sync_block)
        self.assertIn("smsExecutor.execute", sync_block)
        # Generic background tasks must not clobber importingSms belonging to smsExecutor.
        enqueue_block = main.split("private <T> void enqueueTask(", 1)[1].split("private void drainTaskQueue()", 1)[0]
        self.assertNotIn("importingSms = false", enqueue_block)
        self.assertIn("if (importingSms)", binder)
        self.assertIn("emptyCard.setVisibility(View.GONE);", binder)

    def test_java_scanner_suite_passes(self):
        excluded = {
            "CardPaydayWidget.java",
            "CreditCardWidget.java",
            "DailySpendingWidget.java",
            "UpiPaydayWidget.java",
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
        pure_files.append("checks/PhoneInboxScanCheck.java")
        out_dir = Path("build/sms_sync_check")
        out_dir.mkdir(parents=True, exist_ok=True)
        compile_res = subprocess.run(
            ["javac", "-encoding", "UTF-8", "-d", str(out_dir), *pure_files],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(compile_res.returncode, 0, compile_res.stderr)
        run_res = subprocess.run(
            ["java", "-ea", "-cp", str(out_dir), "app.smsworkbench.PhoneInboxScanCheck"],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(run_res.returncode, 0, run_res.stdout + "\n" + run_res.stderr)
        self.assertIn("ALL PASSED", run_res.stdout)


if __name__ == "__main__":
    unittest.main()
