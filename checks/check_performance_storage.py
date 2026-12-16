import re, sqlite3, unittest
from pathlib import Path
class PerformanceStorageCheck(unittest.TestCase):
    def test_migration_and_pagination_query_plans(self):
        source=Path('app/src/main/java/app/smsworkbench/WorkbenchDatabase.java').read_text(encoding='utf-8')
        block=source.split('MIGRATION_6_7 =',1)[1].split('static synchronized',1)[0]
        sql=re.findall(r'db.execSQL\("([^"\n]+)"\)',block)
        self.assertEqual(len(sql),3)
        db=sqlite3.connect(':memory:')
        db.execute('CREATE TABLE transactions(fingerprint TEXT PRIMARY KEY, timestamp INTEGER NOT NULL, is_financial INTEGER NOT NULL, category TEXT)')
        for statement in sql: db.execute(statement)
        for statement in sql: db.execute(statement) # Idempotent recovery.
        for query in ['SELECT fingerprint FROM transactions ORDER BY timestamp DESC, fingerprint ASC LIMIT 40 OFFSET 100',
                      'SELECT fingerprint FROM transactions WHERE is_financial=1 ORDER BY timestamp DESC, fingerprint ASC LIMIT 40 OFFSET 100',
                      "SELECT fingerprint FROM transactions WHERE is_financial=1 AND category='Food' AND timestamp>=0 AND timestamp<999 ORDER BY timestamp DESC, fingerprint ASC LIMIT 40 OFFSET 100"]:
            plan=' '.join(str(row) for row in db.execute('EXPLAIN QUERY PLAN '+query))
            self.assertIn('INDEX',plan)
            self.assertNotIn('TEMP B-TREE',plan)

    def test_category_candidates_use_payment_time_and_keep_delayed_alerts(self):
        source = Path('app/src/main/java/app/smsworkbench/WorkbenchDatabase.java').read_text(encoding='utf-8')
        block = source.split('List<CategoryCandidate> categoryCandidates', 1)[0].rsplit('@Query(', 1)[1]
        query = ''.join(re.findall(r'"([^"]*)"', block))
        db = sqlite3.connect(':memory:')
        db.executescript("""
            CREATE TABLE transactions(fingerprint TEXT PRIMARY KEY, timestamp INTEGER, merchant_display TEXT);
            CREATE INDEX tx_time ON transactions(timestamp);
            CREATE TABLE transaction_allocations(fingerprint TEXT, category TEXT, timestamp INTEGER,
                flow_type TEXT, amount_paise INTEGER, held_until INTEGER, PRIMARY KEY(fingerprint,category));
            CREATE INDEX allocations ON transaction_allocations(flow_type, timestamp DESC, category);
            INSERT INTO transactions VALUES('late',10,'Shop'),('future',20,'Shop'),('held',11,'Shop');
            INSERT INTO transaction_allocations VALUES('late','Food',10000,'SPEND',123,NULL),
                ('late','Travel',10000,'SPEND',456,NULL),('future','Food',20,'SPEND',1,NULL),
                ('held','Food',11,'SPEND',55,99);
        """)
        args = dict(start=10, end=20, category='Food', nowMs=50)
        self.assertEqual(db.execute(query, args).fetchall(), [('late', 123, 'Shop')])
        plan = ' '.join(row[3] for row in db.execute('EXPLAIN QUERY PLAN ' + query, args))
        self.assertIn('tx_time', plan)
        self.assertNotIn('SCAN a', plan)

if __name__=='__main__': unittest.main()
