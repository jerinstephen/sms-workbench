package app.smsworkbench;

import androidx.room.migration.Migration;
import androidx.room.testing.MigrationTestHelper;
import androidx.sqlite.db.*;
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

/** Builds historical schemas with the actual migration chain and validates against Room's v12 export. */
public final class StorageMigrationTest {
    private static final Migration[] MIGRATIONS = {
        WorkbenchDatabase.MIGRATION_1_2, WorkbenchDatabase.MIGRATION_2_3,
        WorkbenchDatabase.MIGRATION_3_4, WorkbenchDatabase.MIGRATION_4_5,
        WorkbenchDatabase.MIGRATION_5_6, WorkbenchDatabase.MIGRATION_6_7,
        WorkbenchDatabase.MIGRATION_7_8, WorkbenchDatabase.MIGRATION_8_9,
        WorkbenchDatabase.MIGRATION_9_10, WorkbenchDatabase.MIGRATION_10_11,
        WorkbenchDatabase.MIGRATION_11_12
    };
    @Rule public final MigrationTestHelper helper = new MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), WorkbenchDatabase.class.getCanonicalName(),
        new FrameworkSQLiteOpenHelperFactory());

    @Test public void allHistoricalVersionsPreserveSyntheticData() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        for (int start = 1; start < 12; start++) {
            final int version = start;
            String name = "migration-review-" + version;
            context.deleteDatabase(name);
            var configuration = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(new SupportSQLiteOpenHelper.Callback(version) {
                    @Override public void onCreate(SupportSQLiteDatabase db) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `parts` (`owner` TEXT NOT NULL, `part` INTEGER NOT NULL, `payload` BLOB NOT NULL, PRIMARY KEY(`owner`, `part`))");
                        db.execSQL("CREATE TABLE IF NOT EXISTS `expense_overrides` (`tripId` TEXT NOT NULL, `expenseId` TEXT NOT NULL, `payload` BLOB NOT NULL, PRIMARY KEY(`tripId`, `expenseId`))");
                        db.execSQL("INSERT INTO parts VALUES ('sync/provider-id', 0, X'000000000000002A')");
                        db.execSQL("INSERT INTO expense_overrides VALUES ('synthetic-trip', 'synthetic-expense', X'010203')");
                        for (Migration migration : MIGRATIONS) {
                            if (migration.endVersion > version) break;
                            migration.migrate(db);
                        }
                        if (version >= 3) {
                            // Only historical mandatory columns: later fields use their migration defaults.
                            db.execSQL("INSERT INTO transactions (fingerprint,timestamp,amount,direction,method,is_financial,parser_version,rules_version,balance_daily_report,credit_card,category) VALUES ('synthetic',1000,12345,'DEBIT','UPI',1,1,1,0,0,'Food')");
                        }
                    }
                    @Override public void onUpgrade(SupportSQLiteDatabase db, int oldVersion, int newVersion) {
                        throw new AssertionError("Fixture unexpectedly upgraded");
                    }
                }).build();
            var initial = new FrameworkSQLiteOpenHelperFactory().create(configuration);
            initial.getWritableDatabase();
            initial.close();
            var upgraded = helper.runMigrationsAndValidate(name, 12, true, MIGRATIONS);
            try (var rows = upgraded.query("SELECT payload FROM parts WHERE owner='sync/provider-id'")) {
                assertTrue(rows.moveToFirst());
                assertEquals(42, java.nio.ByteBuffer.wrap(rows.getBlob(0)).getLong());
            }
            try (var rows = upgraded.query("SELECT payload FROM expense_overrides WHERE tripId='synthetic-trip'")) {
                assertTrue(rows.moveToFirst());
                assertArrayEquals(new byte[]{1,2,3}, rows.getBlob(0));
            }
            if (version >= 3) try (var rows = upgraded.query("SELECT amount, source, account_label FROM transactions WHERE fingerprint='synthetic'")) {
                assertTrue(rows.moveToFirst());
                assertEquals(12345, rows.getLong(0));
                assertEquals("SMS", rows.getString(1));
                assertNull(rows.getString(2));
            }
            upgraded.execSQL("INSERT INTO transactions (fingerprint,timestamp,amount,direction,method,is_financial,parser_version,rules_version,balance_daily_report,credit_card,flow_type,flow_type_source,effective_spend_paise,source,account_label) VALUES ('syn_acct',2000,50000,'DEBIT','UPI',1,8,1,0,0,'SPEND','AUTO',50000,'SMS','HDFC Bank · •••• 1234')");
            try (var acctRows = upgraded.query("SELECT fingerprint FROM transactions WHERE is_financial = 1 AND account_label = 'HDFC Bank · •••• 1234' AND direction IN ('DEBIT', 'CREDIT', 'REFUND', 'TRANSFER') ORDER BY timestamp DESC, fingerprint ASC LIMIT 10")) {
                assertTrue(acctRows.moveToFirst());
                assertEquals("syn_acct", acctRows.getString(0));
            }
            upgraded.execSQL("INSERT INTO user_parsing_rules VALUES ('rule1','HDFCBK','literal {amount}','EXPENSE',1234)");
            try(var rules=upgraded.query("SELECT active_after FROM user_parsing_rules WHERE id='rule1'")){assertTrue(rules.moveToFirst());assertEquals(1234,rules.getLong(0));}
            upgraded.close();
            context.deleteDatabase(name);
        }
    }
}
