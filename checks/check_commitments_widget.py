"""Acceptance and static UI/privacy checks for the Balance After Commitments widget and Deductions screen."""

import subprocess
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
ALLOWED_REMOTEVIEWS = {
    "FrameLayout", "LinearLayout", "RelativeLayout", "GridLayout",
    "TextView", "ImageView", "Button", "ImageButton",
}


def read(rel: str) -> str:
    return Path(rel).read_text(encoding="utf-8")


class CommitmentsWidgetTest(unittest.TestCase):
    def test_java_commitments_acceptance_suite_passes(self):
        excluded = {
            "CardPaydayWidget.java",
            "CreditCardWidget.java",
            "DailySpendingWidget.java",
            "UpiPaydayWidget.java",
            "FinancialProjection.java",
            "HomeSummaryController.java",
            "CommitmentsRepository.java",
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
        pure_files.append("checks/CommitmentsWidgetCheck.java")
        out_dir = Path("checks/out/commitments_widget_check")
        out_dir.mkdir(parents=True, exist_ok=True)
        compile_res = subprocess.run(
            ["javac", "-encoding", "UTF-8", "-d", str(out_dir), *pure_files],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(compile_res.returncode, 0, compile_res.stderr)
        run_res = subprocess.run(
            ["java", "-ea", "-cp", str(out_dir), "app.smsworkbench.CommitmentsWidgetCheck"],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(run_res.returncode, 0, run_res.stdout + "\n" + run_res.stderr)
        self.assertIn("ALL PASSED", run_res.stdout)

    def test_widget_layouts_are_simple_accessible_and_hide_salary(self):
        strings = {}
        for res_path in Path("app/src/main/res/values").glob("*.xml"):
            try:
                res_root = ET.fromstring(res_path.read_text(encoding="utf-8"))
                for s in res_root.findall("string"):
                    name = s.attrib.get("name", "")
                    if name:
                        strings[name] = "".join(s.itertext())
            except ET.ParseError:
                pass

        for rel in ("app/src/main/res/layout/widget_plan.xml", "app/src/main/res/layout/widget_plan_compact.xml"):
            xml_text = read(rel)
            root = ET.fromstring(xml_text)
            for elem in root.iter():
                self.assertIn(elem.tag, ALLOWED_REMOTEVIEWS, f"Forbidden view {elem.tag} in {rel}")
                self.assertNotEqual(elem.tag, "ProgressBar", f"No rings/progress bars allowed in {rel}")
                for attr in ("text", "contentDescription"):
                    val = elem.attrib.get(ANDROID_NS + attr, "")
                    resolved = strings.get(val[len("@string/"):], val) if val.startswith("@string/") else val
                    self.assertNotIn("salary", resolved.lower(), f"Salary copy must not appear in {rel}: {resolved}")
                    self.assertNotIn("payday", resolved.lower(), f"Payday copy must not appear in {rel}: {resolved}")
                if elem.attrib.get(ANDROID_NS + "clickable") == "true":
                    min_h = elem.attrib.get(ANDROID_NS + "minHeight", "0dp")
                    self.assertTrue(min_h.endswith("dp") and float(min_h[:-2]) >= 48.0,
                                    f"Clickable view {elem.attrib.get(ANDROID_NS + 'id')} must be >= 48dp in {rel}")

        renderer = read("app/src/main/java/app/smsworkbench/PlanWidgetRenderer.java")
        balance_section = renderer.split("static void updateBalanceWidget(", 1)[1].split("static RemoteViews buildComingUp(", 1)[0]
        self.assertNotIn("salary", balance_section.lower())
        self.assertNotIn("payday", balance_section.lower())
        self.assertIn("WidgetActionReceiver.ACTION_REFRESH_COMMITMENTS", balance_section)
        self.assertIn("WidgetType.ROUTE_DEDUCTIONS", balance_section)

    def test_existing_monthly_outlook_provider_preserved_and_non_polling(self):
        manifest = read("app/src/main/AndroidManifest.xml")
        self.assertIn("app.smsworkbench.MonthlyOutlookWidget", manifest)
        info = read("app/src/main/res/xml/monthly_outlook_info.xml")
        self.assertIn('android:updatePeriodMillis="0"', info)
        self.assertIn("horizontal|vertical", info)
        self.assertIn("@layout/widget_plan", info)
        self.assertIn("@layout/widget_plan_compact", info)

    def test_timing_doc_exists_and_deductions_screen_avoids_main_thread_db(self):
        doc = read("docs/commitment-timing-rules.md")
        self.assertIn("effectiveAt", doc)
        self.assertIn("Credit-Card", doc)
        binder = read("app/src/main/java/app/smsworkbench/DeductionsScreenBinder.java")
        self.assertNotIn("WorkbenchDatabase", binder)
        self.assertNotIn("SpendingLedger.build", binder)


if __name__ == "__main__":
    unittest.main()
