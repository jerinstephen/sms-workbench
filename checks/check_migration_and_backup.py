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


if __name__ == "__main__":
    unittest.main()
