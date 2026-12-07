import unittest
from unittest.mock import patch
from server.report_server import ask_model, category_result, review_input
from server.report_server import report_input, unpack_report


class ReportCheck(unittest.TestCase):
    def test_accept_month_and_category_totals(self):
        data = report_input({"month": "2026-11", "categories": {"Food": "485.50"}})
        self.assertEqual(data["currency"], "INR")

    def test_accept_ranked_report_inputs(self):
        result = report_input({"month": "2026-11", "categories": {"Groceries": "485.50", "Insurance": "2000"},
                               "counts": {"Groceries": 2, "Insurance": 1}, "previous_total": "2500"})
        self.assertEqual(result["counts"]["Groceries"], 2)
        self.assertEqual(result["previous_total"], "2500")
        with self.assertRaises(ValueError):
            report_input({"month": "2026-11", "categories": {"Food": "485.50"}, "counts": {"Other": 2}})

    def test_accept_split_report_with_unique_expense_count(self):
        data = {"month": "2026-11", "categories": {"Groceries": "1500", "Household": "500"},
                "counts": {"Groceries": 1, "Household": 1}, "expense_count": 1, "spending_basis": "personal_share"}
        result = report_input(data)
        self.assertEqual(result["expense_count"], 1)
        self.assertEqual(result["spending_basis"], "personal_share")
        with self.assertRaises(ValueError):
            report_input({**data, "expense_count": 3})

    def test_reject_sms_and_invalid_totals(self):
        for data in (
            {"month": "2026-11", "categories": {"Food": "485.50"}, "sms": "private"},
            {"month": "2026-13", "categories": {"Food": "485.50"}},
            {"month": "2026-11", "categories": {"Food": "1e7"}},
            {"month": "2026-11", "categories": {"Merchant name": "300"}},
        ):
            with self.subTest(data=data), self.assertRaises(ValueError):
                report_input(data)

    def test_review_limits_and_supported_categories(self):
        request = review_input({"batch": "aabbccdd-eee", "count": 2, "prompt": "Batch aabbccdd-eee. Return JSON."})
        result = category_result(request, '{"batch":"aabbccdd-eee","categories":{"1":"Transport","2":"Other","3":"Food"}}')
        self.assertEqual(result["categories"], {"1": "Transport"})
        with self.assertRaises(ValueError):
            category_result(request, '{"batch":"aabbccdd-fff","categories":{}}')

    def test_ollama_routes_to_loopback(self):
        with patch.dict("os.environ", {"SMS_MODEL_PROVIDER": "ollama", "OLLAMA_MODEL": "local-model"}):
            with patch("server.report_server.post_json", return_value={"message": {"content": "{}"}}) as request:
                self.assertEqual(ask_model("Return JSON", "Example", json_output=True), "{}")
                url, body = request.call_args.args
                self.assertEqual(url, "http://127.0.0.1:11434/api/chat")
                self.assertEqual(body["format"], "json")

    def test_extract_assistant_report(self):
        data = {"status": "completed", "output": [
            {"type": "reasoning"},
            {"type": "message", "role": "assistant",
             "content": [{"type": "output_text", "text": "Reduce discretionary spending."}]},
        ]}
        self.assertEqual(unpack_report(data), "Reduce discretionary spending.")

    def test_handler_socket_timeout_exceeds_upstream_timeout(self):
        from pathlib import Path
        import re
        src = Path("server/report_server.py").read_text(encoding="utf-8")
        client_t = int(re.search(r"self\.request\.settimeout\((\d+)\)", src)[1])
        upstream_t = int(re.search(r"urlopen\(request,\s*timeout=(\d+)\)", src)[1])
        self.assertGreater(client_t, upstream_t)
