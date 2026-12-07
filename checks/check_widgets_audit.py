"""Static audit verifying RemoteViews compliance, 48dp touch targets, zero background polling, and privacy."""

import glob
import os
import re
import unittest
import xml.etree.ElementTree as ET

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
ALLOWED_REMOTEVIEWS = {
    "FrameLayout", "LinearLayout", "RelativeLayout", "GridLayout",
    "TextView", "ImageView", "Button", "ImageButton", "ProgressBar",
    "ViewFlipper", "ListView", "GridView", "StackView",
}
PURE_JAVA_FILES = [
    "WidgetType.java",
    "WidgetStateRepository.java",
    "CommitmentModels.java",
    "CommitmentEngine.java",
    "CardLiabilityCalculator.java",
    "DoubleDeductionResolver.java",
    "RolloverCalculator.java",
    "CommitmentMatcher.java",
    "domain/journal/JournalDiff.java",
    "core/executors/AppExecutors.java",
    "core/executors/TaskQueueRunner.java",
    "core/security/PinHash.java",
    "core/security/PinThrottle.java",
    "core/logging/SafeLog.java",
    "core/format/MoneyFormat.java",
    "core/format/MoneyMasking.java",
    "domain/text/OtpCode.java",
    "domain/text/SmsNumbers.java",
    "SalaryDetector.java",
    "CommitmentsSnapshotCodec.java",
    "NeedsYouResolver.java",
    "ManualCash.java",
]
REDESIGNED_LAYOUTS = [
    "card_programme_widget.xml",
    "card_programme_widget_ring.xml",
    "card_programme_widget_compact.xml",
    "widget_pace_wide.xml",
    "widget_pace_ring.xml",
    "widget_quick_pace.xml",
    "widget_needs_you.xml",
    "widget_pause.xml",
    "widget_waiting_list.xml",
    "widget_saved_waiting.xml",
    "widget_plan.xml",
    "widget_plan_compact.xml",
    "widget_coming_up.xml",
    "widget_countdown.xml",
    "widget_this_month.xml",
    "widget_category_limit.xml",
    "widget_label_spending.xml",
    "widget_week_streak.xml",
    "widget_log_cash.xml",
]


def parse_dp(raw: str | None) -> int:
    if not raw:
        return 0
    m = re.match(r"^\s*(\d+)dp\s*$", raw)
    return int(m.group(1)) if m else 0


class WidgetAuditTest(unittest.TestCase):
    def test_all_widget_providers_disable_periodic_polling(self):
        xml_files = sorted(glob.glob(os.path.join("app", "src", "main", "res", "xml", "*.xml")))
        checked = 0
        for path in xml_files:
            root = ET.parse(path).getroot()
            if root.tag != "appwidget-provider":
                continue
            checked += 1
            period = root.attrib.get(ANDROID_NS + "updatePeriodMillis")
            self.assertEqual(period, "0", f"{path} must set updatePeriodMillis='0'")
        self.assertGreaterEqual(checked, 18)

    def test_widget_layouts_use_allowed_remoteviews_and_48dp_targets(self):
        for name in REDESIGNED_LAYOUTS:
            path = os.path.join("app", "src", "main", "res", "layout", name)
            self.assertTrue(os.path.exists(path), f"Missing layout {path}")
            root = ET.parse(path).getroot()
            for elem in root.iter():
                self.assertIn(elem.tag, ALLOWED_REMOTEVIEWS, f"Forbidden view {elem.tag} in {name}")
                clickable = elem.attrib.get(ANDROID_NS + "clickable") == "true" or elem.tag in {"Button", "ImageButton"}
                if clickable:
                    min_h = parse_dp(elem.attrib.get(ANDROID_NS + "minHeight"))
                    fixed_h = parse_dp(elem.attrib.get(ANDROID_NS + "layout_height"))
                    self.assertGreaterEqual(max(min_h, fixed_h), 48, f"Touch target < 48dp in {name}")

    def test_all_widget_receivers_non_exported(self):
        manifest = ET.parse(os.path.join("app", "src", "main", "AndroidManifest.xml")).getroot()
        widget_count = 0
        for recv in manifest.findall("./application/receiver"):
            actions = [a.attrib.get(ANDROID_NS + "name", "") for a in recv.findall("intent-filter/action")]
            if "android.appwidget.action.APPWIDGET_UPDATE" in actions:
                widget_count += 1
                self.assertEqual(recv.attrib.get(ANDROID_NS + "exported"), "false")
        self.assertGreaterEqual(widget_count, 18)

    def test_pure_java_widget_classes_have_no_android_or_network_imports(self):
        forbidden = ["import android.", "import androidx.", "java.net.", "HttpURLConnection", "okhttp", "retrofit"]
        for fname in PURE_JAVA_FILES:
            path = os.path.join("app", "src", "main", "java", "app", "smsworkbench", fname)
            with open(path, encoding="utf-8") as fh:
                content = fh.read()
            for token in forbidden:
                self.assertNotIn(token, content, f"Forbidden '{token}' in {fname}")

    def test_no_error_red_in_widget_layouts_or_renderers(self):
        red_tokens = ["#FF0000", "#E53935", "#D32F2F", "0xffff9399", "0xFFFF9399"]
        files = [os.path.join("app", "src", "main", "res", "layout", n) for n in REDESIGNED_LAYOUTS]
        files += glob.glob(os.path.join("app", "src", "main", "java", "app", "smsworkbench", "*Widget*.java"))
        for path in files:
            with open(path, encoding="utf-8") as fh:
                content = fh.read()
            for red in red_tokens:
                self.assertNotIn(red, content, f"Unexpected red token {red} in {path}")


if __name__ == "__main__":
    unittest.main()
