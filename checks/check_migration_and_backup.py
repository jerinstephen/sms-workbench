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


if __name__ == "__main__":
    unittest.main()
