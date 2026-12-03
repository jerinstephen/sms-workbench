"""Checks that button and title string resources follow Init Caps (Rule 1)."""

import os
import re
import unittest
import xml.etree.ElementTree as ET

VALUES_FILES = [
    os.path.join("app", "src", "main", "res", "values", "styles.xml"),
    os.path.join("app", "src", "main", "res", "values", "widget.xml"),
]

SMALL_WORDS = {"a", "an", "and", "as", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "vs", "with"}
PROPER_OR_UNIT = {"SMS", "UPI", "OTP", "PIN", "EMI", "MTD", "INR", "HDFC", "ICICI", "SBI", "AMOLED", "FASTag"}

TITLE_OR_BUTTON_NAMES = {
    "app_name", "check_buy_short", "check_buy_long",
    "widget_label", "widget_add", "widget_daily_label", "widget_daily_add",
    "widget_card_label", "widget_upi_label", "widget_cc_label", "widget_cc_add",
    "widget_category_label", "widget_outlook_label", "payday_label",
    "widget_hide_amounts", "widget_pace_ring_label", "widget_quick_pace_label",
    "widget_pause_label", "widget_waiting_label", "widget_saved_label",
    "widget_coming_up_label", "widget_needs_you_label", "widget_log_cash_label",
    "widget_countdown_label", "widget_label_spending_label", "widget_week_streak_label",
    "widget_spent_today", "widget_latest_bill", "widget_today", "widget_yesterday",
    "widget_comparison", "widget_today_categories", "widget_unclear",
    "widget_spending_label", "widget_income_label", "widget_outstanding",
    "widget_refresh", "widget_view_deductions",
}


def find_lowercase_title_words(text: str) -> list[str]:
    bad = []
    words = re.findall(r"[A-Za-z][A-Za-z0-9'’-]*", text)
    for idx, word in enumerate(words):
        if word in PROPER_OR_UNIT or word.isupper():
            continue
        if idx == 0 or word.lower() not in SMALL_WORDS:
            if word[0].islower():
                bad.append(word)
    return bad


class CasingCheck(unittest.TestCase):
    def test_title_and_button_strings_use_init_caps(self):
        violations = []
        for path in VALUES_FILES:
            tree = ET.parse(path)
            for elem in tree.getroot().findall("string"):
                name = elem.attrib.get("name", "")
                if name not in TITLE_OR_BUTTON_NAMES:
                    continue
                bad = find_lowercase_title_words((elem.text or "").strip())
                if bad:
                    violations.append(f"{path}:{name} -> {bad} in '{elem.text}'")
        self.assertEqual(violations, [], "Lowercase title/button words found:\n" + "\n".join(violations))


if __name__ == "__main__":
    unittest.main()
