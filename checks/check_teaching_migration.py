import re
import sqlite3
import unittest
from pathlib import Path

class TeachingMigrationCheck(unittest.TestCase):
    def test_actual_10_to_11_sql_preserves_data(self):
        source=Path("app/src/main/java/app/smsworkbench/WorkbenchDatabase.java").read_text(encoding="utf-8")
        block=source.split("MIGRATION_10_11 =",1)[1].split("static final Migration",1)[0]
        statements=re.findall(r'db.execSQL\("([^"\n]+)"\)',block)
        self.assertEqual(len(statements),1)
        db=sqlite3.connect(":memory:")
        db.execute("CREATE TABLE transactions(fingerprint TEXT PRIMARY KEY, amount INTEGER, category TEXT)")
        db.execute("INSERT INTO transactions VALUES ('kept',5830000,'User Category')")
        db.execute("CREATE TABLE pause_items(id TEXT PRIMARY KEY, amount_paise INTEGER)")
        db.execute("INSERT INTO pause_items VALUES ('waiting',849900)")
        for sql in statements: db.execute(sql)
        for sql in statements: db.execute(sql)
        self.assertEqual(db.execute("SELECT * FROM transactions").fetchall(),[("kept",5830000,"User Category")])
        self.assertEqual(db.execute("SELECT * FROM pause_items").fetchall(),[("waiting",849900)])
        db.execute("INSERT INTO user_parsing_rules VALUES ('r','HDFCBK','literal {amount}','EXPENSE',1234)")
        self.assertEqual(db.execute("SELECT active_after FROM user_parsing_rules").fetchone()[0],1234)

if __name__=="__main__": unittest.main()
