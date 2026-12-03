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
if __name__=='__main__': unittest.main()
