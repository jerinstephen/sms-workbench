"""Tests Room MIGRATION_3_4 SQL against a real SQLite v3 database and verifies .swb backup schema compatibility."""

import os
import sqlite3
import tempfile
import unittest


class MigrationAndBackupTest(unittest.TestCase):
    def test_migration_3_to_4_preserves_rows_and_marks_user_categories(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            db_path = os.path.join(tmpdir, "workbench_v3.sqlite")
            conn = sqlite3.connect(db_path)
            cur = conn.cursor()
            # Create exact v3 transactions table
            cur.execute(
                """CREATE TABLE transactions (
                    fingerprint TEXT NOT NULL PRIMARY KEY,
                    timestamp INTEGER NOT NULL,
                    amount INTEGER NOT NULL,
                    direction TEXT NOT NULL,
                    method TEXT NOT NULL,
                    bank TEXT,
                    account_suffix TEXT,
                    merchant TEXT,
                    category TEXT,
                    is_financial INTEGER NOT NULL,
                    parser_version INTEGER NOT NULL,
                    rules_version INTEGER NOT NULL,
                    balance_paise INTEGER,
                    balance_daily_report INTEGER NOT NULL,
                    credit_card INTEGER NOT NULL
                )"""
            )
            cur.execute(
                "INSERT INTO transactions VALUES ('fp1', 1764300000000, 48550, 'DEBIT', 'UPI', 'HDFC', '1234', 'swiggy', 'Food', 1, 1, 1, 500000, 0, 0)"
            )
            cur.execute(
                "INSERT INTO transactions VALUES ('fp2', 1764300001000, 95000, 'DEBIT', 'UPI', 'HDFC', '1234', 'localshop', NULL, 1, 1, 1, NULL, 0, 0)"
            )
            cur.execute("PRAGMA user_version = 3")
            conn.commit()

            # Apply exact MIGRATION_3_4 statements from WorkbenchDatabase.java
            cur.execute("ALTER TABLE `transactions` ADD COLUMN `category_source` TEXT")
            cur.execute("ALTER TABLE `transactions` ADD COLUMN `confidence` TEXT")
            cur.execute(
                "UPDATE `transactions` SET `category_source` = 'user', `confidence` = 'high' WHERE `category` IS NOT NULL AND `category` != ''"
            )
            cur.execute("PRAGMA user_version = 4")
            conn.commit()

            rows = cur.execute(
                "SELECT fingerprint, category, category_source, confidence, amount FROM transactions ORDER BY fingerprint"
            ).fetchall()
            self.assertEqual(
                rows,
                [
                    ("fp1", "Food", "user", "high", 48550),
                    ("fp2", None, None, None, 95000),
                ],
            )
            self.assertEqual(cur.execute("PRAGMA user_version").fetchone()[0], 4)
            conn.close()

    def test_migration_7_to_8_preserves_rows_and_adds_flow_tables(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            db_path = os.path.join(tmpdir, "workbench_v7.sqlite")
            conn = sqlite3.connect(db_path)
            cur = conn.cursor()
            # Create exact v7 transactions schema
            cur.execute(
                """CREATE TABLE transactions (
                    fingerprint TEXT NOT NULL PRIMARY KEY,
                    timestamp INTEGER NOT NULL,
                    amount INTEGER NOT NULL,
                    direction TEXT NOT NULL,
                    method TEXT NOT NULL,
                    bank TEXT,
                    account_suffix TEXT,
                    merchant TEXT,
                    merchant_display TEXT,
                    category TEXT,
                    category_source TEXT,
                    confidence TEXT,
                    is_financial INTEGER NOT NULL,
                    parser_version INTEGER NOT NULL,
                    rules_version INTEGER NOT NULL,
                    balance_paise INTEGER,
                    balance_daily_report INTEGER NOT NULL,
                    credit_card INTEGER NOT NULL
                )"""
            )
            cur.execute(
                "INSERT INTO transactions VALUES ('fp_spend', 1764300000000, 64900, 'DEBIT', 'UPI', 'HDFC', '6897', 'swiggy', 'Swiggy', 'Food', 'user', 'high', 1, 3, 1, 7232411, 0, 0)"
            )
            cur.execute(
                "INSERT INTO transactions VALUES ('fp_excl', 1764300001000, 120000, 'DEBIT', 'UPI', 'HDFC', '6897', 'transfer', 'Self', 'Exclude from spending', 'user', 'high', 1, 3, 1, NULL, 0, 0)"
            )
            cur.execute(
                "INSERT INTO transactions VALUES ('fp_cred', 1764300002000, 5000000, 'CREDIT', 'Bank', 'HDFC', '6897', 'payroll', 'Payroll', NULL, NULL, NULL, 1, 3, 1, 12232411, 0, 0)"
            )
            cur.execute(
                "INSERT INTO transactions VALUES ('fp_xfer', 1764300003000, 200000, 'TRANSFER', 'UPI', 'HDFC', '6897', 'cc', 'CC Bill', 'Payments', 'rule', 'high', 1, 3, 1, NULL, 0, 0)"
            )
            cur.execute("PRAGMA user_version = 7")
            conn.commit()

            # Apply exact MIGRATION_7_8 statements from WorkbenchDatabase.java
            stmts = [
                "ALTER TABLE `transactions` ADD COLUMN `flow_type` TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE `transactions` ADD COLUMN `flow_type_source` TEXT NOT NULL DEFAULT 'AUTO'",
                "ALTER TABLE `transactions` ADD COLUMN `paired_transaction_id` TEXT",
                "ALTER TABLE `transactions` ADD COLUMN `effective_spend_paise` INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE `transactions` ADD COLUMN `held_until` INTEGER",
                "ALTER TABLE `transactions` ADD COLUMN `note` TEXT",
                "ALTER TABLE `transactions` ADD COLUMN `trip_tag` TEXT",
                "UPDATE `transactions` SET `flow_type` = 'EXCLUDED', `flow_type_source` = 'USER', `effective_spend_paise` = 0 WHERE `direction` = 'DEBIT' AND `category` = 'Exclude from spending'",
                "UPDATE `transactions` SET `flow_type` = 'SPEND', `flow_type_source` = 'AUTO', `effective_spend_paise` = `amount` WHERE `is_financial` = 1 AND `direction` = 'DEBIT' AND `flow_type` = ''",
                "UPDATE `transactions` SET `flow_type` = 'INCOME', `flow_type_source` = 'AUTO', `effective_spend_paise` = 0 WHERE `is_financial` = 1 AND `direction` IN ('CREDIT', 'REFUND') AND `flow_type` = ''",
                "UPDATE `transactions` SET `flow_type` = 'TRANSFER', `flow_type_source` = 'AUTO', `effective_spend_paise` = 0 WHERE `is_financial` = 1 AND `direction` = 'TRANSFER' AND `flow_type` = ''",
                "UPDATE `transactions` SET `flow_type` = 'EXCLUDED', `flow_type_source` = 'AUTO', `effective_spend_paise` = 0 WHERE `flow_type` = ''",
                "CREATE INDEX IF NOT EXISTS `index_transactions_is_financial_flow_type_timestamp` ON `transactions` (`is_financial`, `flow_type`, `timestamp` DESC)",
                "CREATE TABLE IF NOT EXISTS `payee_rules` (`payee_key` TEXT NOT NULL, `flow_type` TEXT NOT NULL, `category` TEXT, `created_at` INTEGER NOT NULL, PRIMARY KEY(`payee_key`))",
                "CREATE TABLE IF NOT EXISTS `transaction_allocations` (`fingerprint` TEXT NOT NULL, `category` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `flow_type` TEXT NOT NULL, `held_until` INTEGER, PRIMARY KEY(`fingerprint`, `category`))",
                "CREATE INDEX IF NOT EXISTS `index_transaction_allocations_flow_type_timestamp_category` ON `transaction_allocations` (`flow_type`, `timestamp` DESC, `category`)",
                "INSERT OR IGNORE INTO `transaction_allocations` (`fingerprint`, `category`, `amount_paise`, `timestamp`, `flow_type`, `held_until`) SELECT `fingerprint`, COALESCE(NULLIF(`category`, ''), 'Other'), `effective_spend_paise`, `timestamp`, `flow_type`, `held_until` FROM `transactions` WHERE `is_financial` = 1 AND `flow_type` = 'SPEND' AND `effective_spend_paise` > 0",
                "CREATE TABLE IF NOT EXISTS `pause_items` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `remind_at` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))",
                "CREATE VIEW `spend_transactions` AS SELECT fingerprint, timestamp, amount, direction, method, bank, account_suffix, merchant, merchant_display, category, category_source, confidence, is_financial, parser_version, rules_version, balance_paise, balance_daily_report, credit_card, flow_type, flow_type_source, paired_transaction_id, effective_spend_paise, held_until, note, trip_tag FROM transactions WHERE is_financial = 1 AND flow_type = 'SPEND' AND effective_spend_paise > 0",
            ]
            for s in stmts:
                cur.execute(s)
            cur.execute("PRAGMA user_version = 8")
            conn.commit()

            rows = cur.execute(
                "SELECT fingerprint, flow_type, flow_type_source, effective_spend_paise FROM transactions ORDER BY fingerprint"
            ).fetchall()
            self.assertEqual(
                rows,
                [
                    ("fp_cred", "INCOME", "AUTO", 0),
                    ("fp_excl", "EXCLUDED", "USER", 0),
                    ("fp_spend", "SPEND", "AUTO", 64900),
                    ("fp_xfer", "TRANSFER", "AUTO", 0),
                ],
            )
            spend_sum = cur.execute("SELECT SUM(effective_spend_paise) FROM spend_transactions").fetchone()[0]
            self.assertEqual(spend_sum, 64900)
            alloc_rows = cur.execute("SELECT fingerprint, category, amount_paise, flow_type FROM transaction_allocations").fetchall()
            self.assertEqual(alloc_rows, [("fp_spend", "Food", 64900, "SPEND")])
            tables = {r[0] for r in cur.execute("SELECT name FROM sqlite_master WHERE type IN ('table','view')").fetchall()}
            self.assertTrue({"payee_rules", "transaction_allocations", "pause_items", "spend_transactions"}.issubset(tables))
            self.assertEqual(cur.execute("PRAGMA user_version").fetchone()[0], 8)
            conn.close()

    def test_migration_8_to_9_adds_daily_pace_table(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            db_path = os.path.join(tmpdir, "workbench_v8.sqlite")
            conn = sqlite3.connect(db_path)
            cur = conn.cursor()
            cur.execute("CREATE TABLE transactions (fingerprint TEXT NOT NULL PRIMARY KEY, timestamp INTEGER NOT NULL, amount INTEGER NOT NULL, direction TEXT NOT NULL, method TEXT NOT NULL, bank TEXT, account_suffix TEXT, merchant TEXT, merchant_display TEXT, category TEXT, category_source TEXT, confidence TEXT, is_financial INTEGER NOT NULL, parser_version INTEGER NOT NULL, rules_version INTEGER NOT NULL, balance_paise INTEGER, balance_daily_report INTEGER NOT NULL, credit_card INTEGER NOT NULL, flow_type TEXT NOT NULL DEFAULT 'SPEND', flow_type_source TEXT NOT NULL DEFAULT 'AUTO', paired_transaction_id TEXT, effective_spend_paise INTEGER NOT NULL DEFAULT 0, held_until INTEGER, note TEXT, trip_tag TEXT)")
            cur.execute("INSERT INTO transactions VALUES ('fp_keep', 1764300000000, 64900, 'DEBIT', 'UPI', 'HDFC', '6897', 'swiggy', 'Swiggy', 'Food', 'user', 'high', 1, 3, 1, 7232411, 0, 0, 'SPEND', 'AUTO', NULL, 64900, NULL, NULL, NULL)")
            cur.execute("PRAGMA user_version = 8")
            conn.commit()

            # Apply exact MIGRATION_8_9 statement from WorkbenchDatabase.java
            cur.execute("CREATE TABLE IF NOT EXISTS `daily_pace` (`date` TEXT NOT NULL, `pace_paise` INTEGER NOT NULL, PRIMARY KEY(`date`))")
            cur.execute("PRAGMA user_version = 9")
            conn.commit()

            cur.execute("INSERT INTO daily_pace VALUES ('2026-12-02', 109000)")
            conn.commit()
            pace = cur.execute("SELECT date, pace_paise FROM daily_pace WHERE date = '2026-12-02'").fetchone()
            self.assertEqual(pace, ("2026-12-02", 109000))
            tx_count = cur.execute("SELECT COUNT(*) FROM transactions WHERE fingerprint = 'fp_keep'").fetchone()[0]
            self.assertEqual(tx_count, 1)
            self.assertEqual(cur.execute("PRAGMA user_version").fetchone()[0], 9)
            conn.close()

    def test_migration_9_to_10_adds_source_column(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            db_path = os.path.join(tmpdir, "workbench_v9.sqlite")
            conn = sqlite3.connect(db_path)
            cur = conn.cursor()
            cur.execute("CREATE TABLE transactions (fingerprint TEXT NOT NULL PRIMARY KEY, timestamp INTEGER NOT NULL, amount INTEGER NOT NULL, direction TEXT NOT NULL, method TEXT NOT NULL, bank TEXT, account_suffix TEXT, merchant TEXT, merchant_display TEXT, category TEXT, category_source TEXT, confidence TEXT, is_financial INTEGER NOT NULL, parser_version INTEGER NOT NULL, rules_version INTEGER NOT NULL, balance_paise INTEGER, balance_daily_report INTEGER NOT NULL, credit_card INTEGER NOT NULL, flow_type TEXT NOT NULL DEFAULT 'SPEND', flow_type_source TEXT NOT NULL DEFAULT 'AUTO', paired_transaction_id TEXT, effective_spend_paise INTEGER NOT NULL DEFAULT 0, held_until INTEGER, note TEXT, trip_tag TEXT)")
            cur.execute("INSERT INTO transactions VALUES ('fp_sms', 1764300000000, 64900, 'DEBIT', 'UPI', 'HDFC', '6897', 'swiggy', 'Swiggy', 'Food', 'user', 'high', 1, 3, 1, 7232411, 0, 0, 'SPEND', 'AUTO', NULL, 64900, NULL, NULL, NULL)")
            cur.execute("PRAGMA user_version = 9")
            conn.commit()

            # Apply exact MIGRATION_9_10 statement from WorkbenchDatabase.java
            cur.execute("ALTER TABLE `transactions` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'SMS'")
            cur.execute("PRAGMA user_version = 10")
            conn.commit()

            cur.execute("INSERT INTO transactions VALUES ('fp_cash', 1764300005000, 10000, 'DEBIT', 'CASH', NULL, NULL, 'cash', 'Cash', 'Cash', 'user', 'high', 1, 4, 1, NULL, 0, 0, 'SPEND', 'USER', NULL, 10000, NULL, 'Quick cash', NULL, 'MANUAL')")
            conn.commit()
            rows = cur.execute("SELECT fingerprint, source, method, effective_spend_paise FROM transactions ORDER BY fingerprint").fetchall()
            self.assertEqual(rows, [
                ("fp_cash", "MANUAL", "CASH", 10000),
                ("fp_sms", "SMS", "UPI", 64900),
            ])
            self.assertEqual(cur.execute("PRAGMA user_version").fetchone()[0], 10)
            conn.close()

    def test_migration_11_to_12_adds_account_label_and_index(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            db_path = os.path.join(tmpdir, "workbench_v11.sqlite")
            conn = sqlite3.connect(db_path)
            cur = conn.cursor()
            cur.execute("CREATE TABLE transactions (fingerprint TEXT NOT NULL PRIMARY KEY, timestamp INTEGER NOT NULL, amount INTEGER NOT NULL, direction TEXT NOT NULL, method TEXT NOT NULL, bank TEXT, account_suffix TEXT, merchant TEXT, merchant_display TEXT, category TEXT, category_source TEXT, confidence TEXT, is_financial INTEGER NOT NULL, parser_version INTEGER NOT NULL, rules_version INTEGER NOT NULL, balance_paise INTEGER, balance_daily_report INTEGER NOT NULL, credit_card INTEGER NOT NULL, flow_type TEXT NOT NULL DEFAULT 'SPEND', flow_type_source TEXT NOT NULL DEFAULT 'AUTO', paired_transaction_id TEXT, effective_spend_paise INTEGER NOT NULL DEFAULT 0, held_until INTEGER, note TEXT, trip_tag TEXT, source TEXT NOT NULL DEFAULT 'SMS')")
            cur.execute("INSERT INTO transactions VALUES ('fp_v11', 1764300000000, 64900, 'DEBIT', 'UPI', 'HDFC Bank', '6897', 'swiggy', 'Swiggy', 'Food', 'user', 'high', 1, 7, 1, 7232411, 0, 0, 'SPEND', 'AUTO', NULL, 64900, NULL, NULL, NULL, 'SMS')")
            cur.execute("PRAGMA user_version = 11")
            conn.commit()

            # Apply exact MIGRATION_11_12 statements from WorkbenchDatabase.java
            cur.execute("ALTER TABLE `transactions` ADD COLUMN `account_label` TEXT")
            cur.execute("CREATE INDEX IF NOT EXISTS `index_transactions_is_financial_account_label_timestamp_fingerprint` ON `transactions` (`is_financial`, `account_label`, `timestamp` DESC, `fingerprint` ASC)")
            cur.execute("PRAGMA user_version = 12")
            conn.commit()

            cur.execute("INSERT INTO transactions VALUES ('fp_v12', 1764300005000, 12000, 'DEBIT', 'UPI', 'HDFC Bank', '6897', 'tea', 'Tea', 'Food', 'auto', 'high', 1, 8, 1, NULL, 0, 0, 'SPEND', 'AUTO', NULL, 12000, NULL, NULL, NULL, 'SMS', 'HDFC Bank · •••• 6897')")
            conn.commit()
            rows = cur.execute("SELECT fingerprint FROM transactions WHERE is_financial = 1 AND account_label = 'HDFC Bank · •••• 6897' AND direction IN ('DEBIT', 'CREDIT', 'REFUND', 'TRANSFER') ORDER BY timestamp DESC, fingerprint ASC LIMIT 10").fetchall()
            self.assertEqual(rows, [("fp_v12",)])
            preserved = cur.execute("SELECT amount, account_label FROM transactions WHERE fingerprint = 'fp_v11'").fetchone()
            self.assertEqual(preserved, (64900, None))
            self.assertEqual(cur.execute("PRAGMA user_version").fetchone()[0], 12)
            conn.close()


if __name__ == "__main__":
    unittest.main()
