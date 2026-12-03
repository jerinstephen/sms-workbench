package app.smsworkbench;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.*;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

@Database(entities = {WorkbenchDatabase.Part.class, WorkbenchDatabase.OverrideRow.class, WorkbenchDatabase.TransactionRow.class, WorkbenchDatabase.HomeSummaryRow.class}, version = 7, exportSchema = false)
public abstract class WorkbenchDatabase extends RoomDatabase {
    @Entity(tableName = "parts", primaryKeys = {"owner", "part"})
    public static class Part {
        @NonNull public String owner = "";
        public int part;
        @NonNull public byte[] payload = new byte[0];
    }

    @Entity(tableName = "expense_overrides", primaryKeys = {"tripId", "expenseId"})
    public static class OverrideRow {
        @NonNull public String tripId = "";
        @NonNull public String expenseId = "";
        @NonNull public byte[] payload = new byte[0];
    }

    @Entity(tableName = "transactions", indices = {
        @Index("timestamp"), @Index("category"), @Index("merchant"), @Index("is_financial"),
        @Index(value = {"timestamp", "fingerprint"}, orders = {Index.Order.DESC, Index.Order.ASC}),
        @Index(value = {"is_financial", "timestamp", "fingerprint"}, orders = {Index.Order.ASC, Index.Order.DESC, Index.Order.ASC}),
        @Index(value = {"is_financial", "category", "timestamp", "fingerprint"}, orders = {Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.ASC})
    })
    public static class TransactionRow {
        @PrimaryKey @NonNull public String fingerprint = "";
        public long timestamp;
        public long amount;
        @NonNull public String direction = "";
        @NonNull public String method = "";
        public String bank;
        @ColumnInfo(name = "account_suffix") public String accountSuffix;
        public String merchant;
        @ColumnInfo(name = "merchant_display") public String merchantDisplay;
        public String category;
        @ColumnInfo(name = "category_source") public String categorySource;
        public String confidence;
        @ColumnInfo(name = "is_financial") public boolean isFinancial;
        @ColumnInfo(name = "parser_version") public int parserVersion;
        @ColumnInfo(name = "rules_version") public int rulesVersion;
        @ColumnInfo(name = "balance_paise") public Long balancePaise;
        @ColumnInfo(name = "balance_daily_report") public boolean balanceDailyReport;
        @ColumnInfo(name = "credit_card") public boolean creditCard;
    }

    @Entity(tableName = "home_summary")
    public static class HomeSummaryRow {
        @PrimaryKey public int id = 1;
        @ColumnInfo(name = "schema_version") public int schemaVersion;
        @ColumnInfo(name = "data_revision") public long dataRevision;
        @ColumnInfo(name = "inbox_revision") public long inboxRevision;
        @ColumnInfo(name = "parser_version") public int parserVersion;
        @ColumnInfo(name = "rules_version") public int rulesVersion;
        @ColumnInfo(name = "computed_at") public long computedAt;
        @ColumnInfo(name = "checksum") public long checksum;
        @NonNull public byte[] payload = new byte[0];
    }

    @Dao
    public interface Parts {
        @Query("SELECT owner, payload FROM parts WHERE owner GLOB 'sms:*' ORDER BY owner, part")
        android.database.Cursor smsChunks();
        @Insert void insert(Part value);
        @Insert(onConflict = OnConflictStrategy.REPLACE) void save(OverrideRow row);
        @Query("SELECT * FROM expense_overrides WHERE tripId = :id") List<OverrideRow> overrides(String id);
        @Query("DELETE FROM expense_overrides WHERE tripId = :id AND expenseId = :expense") void clear(String id, String expense);
        @Query("DELETE FROM expense_overrides WHERE tripId = :id") void clearTrip(String id);
        @Query("DELETE FROM parts WHERE owner = :owner") void remove(String owner);
        @Query("SELECT * FROM parts WHERE owner = :owner ORDER BY part") List<Part> read(String owner);
        @Query("SELECT EXISTS(SELECT 1 FROM parts WHERE owner = :owner)") boolean exists(String owner);
        @Query("SELECT owner FROM parts WHERE part = 0 ORDER BY owner") List<String> owners();
        @Insert(onConflict = OnConflictStrategy.REPLACE) void saveTransactions(List<TransactionRow> rows);
        @Query("DELETE FROM transactions WHERE fingerprint = :fp") void deleteTransaction(String fp);
        @Query("DELETE FROM transactions") void clearTransactions();
        @Query("SELECT fingerprint FROM transactions WHERE is_financial = 1 ORDER BY timestamp DESC") List<String> financialFingerprints();
        @Query("SELECT * FROM transactions WHERE is_financial = 1 ORDER BY timestamp DESC") List<TransactionRow> financialRows();
        @Query("SELECT * FROM transactions WHERE is_financial = 1 AND timestamp >= :start AND timestamp < :end ORDER BY timestamp DESC") List<TransactionRow> financialRange(long start, long end);
        @Query("SELECT merchant, COUNT(*) AS txCount, SUM(amount) AS totalPaise FROM transactions WHERE is_financial = 1 AND direction = 'DEBIT' AND timestamp >= :start AND timestamp < :end AND merchant IS NOT NULL AND merchant != '' GROUP BY merchant ORDER BY totalPaise DESC LIMIT :limit") List<MerchantSum> topMerchants(long start, long end, int limit);
        @Query("SELECT COUNT(*) FROM transactions WHERE parser_version = :pv AND rules_version = :rv") int currentTransactionCount(int pv, int rv);
        @Query("SELECT COUNT(*) FROM transactions WHERE is_financial = 1 AND category_source IN ('merchant_list', 'keyword', 'auto')") int autoCategorizedCount();
        @Query("SELECT * FROM transactions WHERE category_source = 'user'") List<TransactionRow> userCategorizedRows();
        @Query("UPDATE transactions SET category = NULL, category_source = NULL, confidence = NULL WHERE category_source IN ('merchant_list', 'keyword', 'auto')") void clearAutoCategories();
        @Query("SELECT * FROM home_summary WHERE id = 1") HomeSummaryRow homeSummary();
        @Insert(onConflict = OnConflictStrategy.REPLACE) void saveHomeSummary(HomeSummaryRow row);
        @Query("DELETE FROM home_summary") void clearHomeSummary();
        @Query("SELECT COUNT(*) FROM transactions") int transactionCount();
        @Query("SELECT fingerprint FROM transactions ORDER BY timestamp DESC, fingerprint ASC LIMIT :limit OFFSET :offset")
        List<String> pagedFingerprints(int limit, int offset);
        @Query("SELECT fingerprint FROM transactions WHERE is_financial = 1 ORDER BY timestamp DESC, fingerprint ASC LIMIT :limit OFFSET :offset")
        List<String> pagedFinancialFingerprints(int limit, int offset);
        @Query("SELECT fingerprint FROM transactions WHERE is_financial = 1 AND category = :category AND timestamp >= :start AND timestamp < :end ORDER BY timestamp DESC, fingerprint ASC LIMIT :limit OFFSET :offset")
        List<String> pagedCategoryFingerprints(String category, long start, long end, int limit, int offset);
        @Query("SELECT fingerprint FROM transactions WHERE (merchant LIKE :pattern OR bank LIKE :pattern OR category LIKE :pattern) ORDER BY timestamp DESC, fingerprint ASC LIMIT :limit OFFSET :offset")
        List<String> searchFingerprints(String pattern, int limit, int offset);
        @Query("SELECT * FROM parts WHERE owner IN (:owners) ORDER BY owner, part")
        List<Part> readBatch(List<String> owners);
        @Query("SELECT fingerprint, merchant_display FROM transactions WHERE is_financial = 1 AND timestamp >= :start AND timestamp < :end AND merchant_display IS NOT NULL")
        List<MerchantDisplayRow> monthMerchantDisplay(long start, long end);
        @Query("SELECT fingerprint, merchant_display FROM transactions WHERE is_financial = 1 AND merchant_display IS NOT NULL")
        List<MerchantDisplayRow> allMerchantDisplay();
    }

    public static class MerchantDisplayRow {
        @NonNull public String fingerprint = "";
        @ColumnInfo(name = "merchant_display") public String merchantDisplay;
    }

    public static class MerchantSum {
        public String merchant;
        public int txCount;
        public long totalPaise;
    }

    abstract Parts parts();
    private static WorkbenchDatabase instance;

    private static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `parsed_sms` (`fingerprint` TEXT NOT NULL, `date` INTEGER NOT NULL, `type` INTEGER NOT NULL, `financial` INTEGER NOT NULL, `parserVersion` INTEGER NOT NULL, `rulesVersion` INTEGER NOT NULL, `kind` INTEGER NOT NULL, `amountPaise` INTEGER NOT NULL, `method` TEXT NOT NULL, `bank` TEXT, `cardLast4` TEXT, `creditCard` INTEGER NOT NULL, `category` TEXT, `merchant` TEXT, `balancePaise` INTEGER, `balanceDailyReport` INTEGER NOT NULL, PRIMARY KEY(`fingerprint`))");
        }
    };

    private static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("DROP TABLE IF EXISTS `parsed_sms`");
            db.execSQL("CREATE TABLE IF NOT EXISTS `transactions` (`fingerprint` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `amount` INTEGER NOT NULL, `direction` TEXT NOT NULL, `method` TEXT NOT NULL, `bank` TEXT, `account_suffix` TEXT, `merchant` TEXT, `category` TEXT, `is_financial` INTEGER NOT NULL, `parser_version` INTEGER NOT NULL, `rules_version` INTEGER NOT NULL, `balance_paise` INTEGER, `balance_daily_report` INTEGER NOT NULL, `credit_card` INTEGER NOT NULL, PRIMARY KEY(`fingerprint`))");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_timestamp` ON `transactions` (`timestamp`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_category` ON `transactions` (`category`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_merchant` ON `transactions` (`merchant`)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_is_financial` ON `transactions` (`is_financial`)");
        }
    };

    static final Migration MIGRATION_3_4 = new Migration(3, 4) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `category_source` TEXT");
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `confidence` TEXT");
            db.execSQL("UPDATE `transactions` SET `category_source` = 'user', `confidence` = 'high' WHERE `category` IS NOT NULL AND `category` != ''");
        }
    };

    static final Migration MIGRATION_4_5 = new Migration(4, 5) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `home_summary` (`id` INTEGER NOT NULL, `schema_version` INTEGER NOT NULL, `data_revision` INTEGER NOT NULL, `inbox_revision` INTEGER NOT NULL, `parser_version` INTEGER NOT NULL, `rules_version` INTEGER NOT NULL, `computed_at` INTEGER NOT NULL, `checksum` INTEGER NOT NULL, `payload` BLOB NOT NULL, PRIMARY KEY(`id`))");
        }
    };

    static final Migration MIGRATION_5_6 = new Migration(5, 6) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `merchant_display` TEXT");
        }
    };

    static final Migration MIGRATION_6_7 = new Migration(6, 7) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_timestamp_fingerprint ON transactions(timestamp DESC, fingerprint ASC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_is_financial_timestamp_fingerprint ON transactions(is_financial, timestamp DESC, fingerprint ASC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_is_financial_category_timestamp_fingerprint ON transactions(is_financial, category, timestamp DESC, fingerprint ASC)");
        }
    };

    static synchronized WorkbenchDatabase open(Context context) {
        if (instance == null) instance = Room.databaseBuilder(context.getApplicationContext(),
            WorkbenchDatabase.class, "workbench.sqlite").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7).build();
        return instance;
    }

    // Split payload so large inboxes and receipt images fit Android cursor windows.
    void put(String owner, byte[] clear) {
        parts().remove(owner);
        final int chunk = 128 * 1024;
        for (int offset = 0; offset < clear.length; offset += chunk) {
            var row = new Part();
            row.owner = owner;
            row.part = offset / chunk;
            row.payload = Arrays.copyOfRange(clear, offset, Math.min(clear.length, offset + chunk));
            parts().insert(row);
        }
    }

    static byte[] decodePayload(byte[] raw) throws Exception {
        return DeviceSecrets.encrypted(raw) ? DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY, raw) : raw;
    }

    byte[] get(String owner) throws Exception {
        var bytes = new ByteArrayOutputStream();
        int next = 0;
        for (var row : parts().read(owner)) {
            if (row.part != next++) throw new IOException("Incomplete database record.");
            bytes.write(row.payload);
        }
        return decodePayload(bytes.toByteArray());
    }
}
