package app.smsworkbench;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.*;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

@Database(
    entities = {
        WorkbenchDatabase.Part.class,
        WorkbenchDatabase.OverrideRow.class,
        WorkbenchDatabase.TransactionRow.class,
        WorkbenchDatabase.HomeSummaryRow.class,
        WorkbenchDatabase.PayeeRuleRow.class,
        WorkbenchDatabase.TransactionAllocationRow.class,
        WorkbenchDatabase.PauseItemRow.class,
        WorkbenchDatabase.DailyPaceRow.class,
        WorkbenchDatabase.ParsingRuleRow.class
    },
    views = {WorkbenchDatabase.SpendTransactionRow.class},
    version = 12,
    exportSchema = true
)
public abstract class WorkbenchDatabase extends RoomDatabase {
    @Entity(tableName = "user_parsing_rules")
    public static class ParsingRuleRow {
        @PrimaryKey @NonNull public String id="";
        @NonNull public String sender="";
        @NonNull public String template="";
        @NonNull public String kind="";
        @ColumnInfo(name="active_after") public long activeAfter;
    }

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
        @Index(value = {"is_financial", "category", "timestamp", "fingerprint"}, orders = {Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.ASC}),
        @Index(value = {"is_financial", "flow_type", "timestamp"}, orders = {Index.Order.ASC, Index.Order.ASC, Index.Order.DESC}),
        @Index(value = {"is_financial", "account_label", "timestamp", "fingerprint"}, orders = {Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.ASC})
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
        @NonNull @ColumnInfo(name = "flow_type") public String flowType = FlowType.EXCLUDED.name();
        @NonNull @ColumnInfo(name = "flow_type_source") public String flowTypeSource = FlowTypeSource.AUTO.name();
        @ColumnInfo(name = "paired_transaction_id") public String pairedTransactionId;
        @ColumnInfo(name = "effective_spend_paise") public long effectiveSpendPaise;
        @ColumnInfo(name = "held_until") public Long heldUntil;
        @ColumnInfo(name = "note") public String note;
        @ColumnInfo(name = "trip_tag") public String tripTag;
        @NonNull @ColumnInfo(name = "source") public String source = "SMS";
        @ColumnInfo(name = "account_label") public String accountLabel;
    }

    @Entity(tableName = "payee_rules")
    public static class PayeeRuleRow {
        @PrimaryKey @NonNull @ColumnInfo(name = "payee_key") public String payeeKey = "";
        @NonNull @ColumnInfo(name = "flow_type") public String flowType = FlowType.SPEND.name();
        public String category;
        @ColumnInfo(name = "created_at") public long createdAt;
    }

    @Entity(
        tableName = "transaction_allocations",
        primaryKeys = {"fingerprint", "category"},
        indices = {@Index(value = {"flow_type", "timestamp", "category"}, orders = {Index.Order.ASC, Index.Order.DESC, Index.Order.ASC})}
    )
    public static class TransactionAllocationRow {
        @NonNull public String fingerprint = "";
        @NonNull public String category = "";
        @ColumnInfo(name = "amount_paise") public long amountPaise;
        public long timestamp;
        @NonNull @ColumnInfo(name = "flow_type") public String flowType = FlowType.SPEND.name();
        @ColumnInfo(name = "held_until") public Long heldUntil;
    }

    @Entity(tableName = "pause_items")
    public static class PauseItemRow {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String name = "";
        @ColumnInfo(name = "amount_paise") public long amountPaise;
        @ColumnInfo(name = "created_at") public long createdAt;
        @ColumnInfo(name = "remind_at") public long remindAt;
        @NonNull public String status = "WAITING";
    }

    @Entity(tableName = "daily_pace")
    public static class DailyPaceRow {
        @PrimaryKey @NonNull public String date = "";
        @ColumnInfo(name = "pace_paise") public long pacePaise;
    }

    @DatabaseView(
        viewName = "spend_transactions",
        value = "SELECT fingerprint, timestamp, amount, direction, method, bank, account_suffix, merchant, merchant_display, category, category_source, confidence, is_financial, parser_version, rules_version, balance_paise, balance_daily_report, credit_card, flow_type, flow_type_source, paired_transaction_id, effective_spend_paise, held_until, note, trip_tag FROM transactions WHERE is_financial = 1 AND flow_type = 'SPEND' AND effective_spend_paise > 0"
    )
    public static class SpendTransactionRow {
        @NonNull public String fingerprint = "";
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
        @NonNull @ColumnInfo(name = "flow_type") public String flowType = FlowType.SPEND.name();
        @NonNull @ColumnInfo(name = "flow_type_source") public String flowTypeSource = FlowTypeSource.AUTO.name();
        @ColumnInfo(name = "paired_transaction_id") public String pairedTransactionId;
        @ColumnInfo(name = "effective_spend_paise") public long effectiveSpendPaise;
        @ColumnInfo(name = "held_until") public Long heldUntil;
        @ColumnInfo(name = "note") public String note;
        @ColumnInfo(name = "trip_tag") public String tripTag;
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
        @Query("SELECT * FROM user_parsing_rules ORDER BY id") List<ParsingRuleRow> parsingRules();
        @Insert(onConflict=OnConflictStrategy.REPLACE) void saveParsingRule(ParsingRuleRow row);
        @Query("DELETE FROM user_parsing_rules") void clearParsingRules();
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
        @Query("SELECT merchant, COUNT(*) AS txCount, SUM(effective_spend_paise) AS totalPaise FROM spend_transactions WHERE timestamp >= :start AND timestamp < :end AND merchant IS NOT NULL AND merchant != '' GROUP BY merchant ORDER BY totalPaise DESC LIMIT :limit") List<MerchantSum> topMerchants(long start, long end, int limit);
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
        @Query("SELECT fingerprint FROM transactions WHERE is_financial = 1 AND account_label = :accountLabel AND direction IN ('DEBIT', 'CREDIT', 'REFUND', 'TRANSFER') ORDER BY timestamp DESC, fingerprint ASC LIMIT :limit")
        List<String> recentAccountFingerprints(String accountLabel, int limit);
        @Query("SELECT p.owner, p.payload FROM parts p INNER JOIN transactions t ON p.owner = ('sms:' || t.fingerprint) WHERE t.is_financial = 1 ORDER BY t.timestamp DESC, t.fingerprint ASC, p.part ASC")
        android.database.Cursor financialSmsChunks();
        @Query("SELECT COALESCE(MIN(last_ts), 0) FROM (SELECT MAX(timestamp) AS last_ts FROM transactions WHERE is_financial = 1 AND balance_paise IS NOT NULL AND bank IS NOT NULL GROUP BY account_label)")
        long earliestLatestBankBalanceMs();
        @Query("SELECT p.owner, p.payload FROM parts p INNER JOIN transactions t ON p.owner = ('sms:' || t.fingerprint) WHERE t.is_financial = 1 AND (t.balance_paise IS NOT NULL OR t.credit_card = 1 OR t.direction IN ('BILL', 'TRANSFER') OR t.timestamp >= :sinceMs OR (t.account_suffix IS NOT NULL AND t.account_label IS NULL)) ORDER BY t.timestamp DESC, t.fingerprint ASC, p.part ASC")
        android.database.Cursor balanceCardSmsChunks(long sinceMs);
        @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE is_financial = 1 AND parser_version != :pv LIMIT 1)")
        boolean hasStaleFinancialParser(int pv);
        @Query("SELECT fingerprint, timestamp, bank, account_label AS accountLabel, balance_paise AS balancePaise, balance_daily_report AS balanceDailyReport, direction FROM transactions WHERE is_financial = 1 AND balance_paise IS NOT NULL AND bank IS NOT NULL ORDER BY timestamp ASC, fingerprint ASC")
        List<BalanceSnapshotMeta> balanceSnapshotMetas();
        @Query("SELECT fingerprint, timestamp, direction, bank, account_label AS accountLabel, credit_card AS creditCard FROM transactions WHERE is_financial = 1 AND bank IS NOT NULL AND direction IN ('DEBIT', 'CREDIT', 'REFUND', 'TRANSFER') AND timestamp >= :minSinceMs AND (credit_card = 0 OR direction = 'TRANSFER') ORDER BY timestamp DESC, fingerprint ASC")
        List<BankMovementMeta> bankMovementMetasSince(long minSinceMs);
        @Query("SELECT fingerprint, timestamp, amount, direction, bank, account_suffix AS accountSuffix, credit_card AS creditCard, flow_type AS flowType, effective_spend_paise AS effectiveSpendPaise, merchant FROM transactions WHERE is_financial = 1 AND bank IS NOT NULL AND (credit_card = 1 OR (account_suffix IS NOT NULL AND direction IN ('BILL', 'TRANSFER', 'REFUND'))) ORDER BY timestamp DESC, fingerprint ASC")
        List<CardTxMeta> cardTransactionMetas();
        @Query("SELECT * FROM transactions WHERE fingerprint IN (:fps)")
        List<TransactionRow> transactionsFor(List<String> fps);
        @Query("SELECT fingerprint FROM transactions WHERE is_financial = 1 AND merchant = :merchantKey AND timestamp >= :sinceMs")
        List<String> financialFingerprintsForMerchantSince(String merchantKey, long sinceMs);
        @Query("SELECT DISTINCT bank, account_suffix AS accountSuffix FROM transactions WHERE is_financial = 1 AND credit_card = 1 AND bank IS NOT NULL AND account_suffix IS NOT NULL AND account_suffix != ''")
        List<CreditCardPair> knownCreditCardAccounts();
    }

    @Dao
    public interface SpendingDao {
        @Query("SELECT COALESCE(SUM(effective_spend_paise), 0) FROM spend_transactions WHERE timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs)")
        long sumSpendBetween(long startMs, long endMs, long nowMs);

        @Query("SELECT COUNT(*) FROM spend_transactions WHERE timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs)")
        int countSpendBetween(long startMs, long endMs, long nowMs);

        @Query("SELECT category, SUM(amount_paise) AS totalPaise, COUNT(DISTINCT fingerprint) AS txCount FROM transaction_allocations WHERE flow_type = 'SPEND' AND timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs) GROUP BY category ORDER BY totalPaise DESC")
        List<CategorySum> categorySumsBetween(long startMs, long endMs, long nowMs);

        // transactions.timestamp is the parsed payment time. Allocation timestamps
        // are receipt times and can be months later for delayed alerts.
        @Query("SELECT a.fingerprint, a.amount_paise AS paise, t.merchant_display AS merchant "
            + "FROM transactions t CROSS JOIN transaction_allocations a ON a.fingerprint=t.fingerprint "
            + "WHERE t.timestamp>=:start AND t.timestamp<:end AND a.category=:category "
            + "AND a.flow_type='SPEND' AND a.amount_paise>0 AND (a.held_until IS NULL OR a.held_until<=:nowMs) "
            + "ORDER BY a.timestamp DESC")
        List<CategoryCandidate> categoryCandidates(String category, long start, long end, long nowMs);

        @Query("SELECT merchant, COUNT(*) AS txCount, SUM(effective_spend_paise) AS totalPaise FROM spend_transactions WHERE timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs) AND merchant IS NOT NULL AND merchant != '' GROUP BY merchant ORDER BY totalPaise DESC LIMIT :limit")
        List<MerchantSum> topMerchantsBetween(long startMs, long endMs, long nowMs, int limit);

        @Query("SELECT COALESCE(SUM(effective_spend_paise), 0) FROM spend_transactions WHERE merchant = :merchant AND timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs)")
        long merchantTotalBetween(String merchant, long startMs, long endMs, long nowMs);

        @Query("SELECT method, credit_card AS creditCard, SUM(effective_spend_paise) AS totalPaise, COUNT(*) AS txCount FROM spend_transactions WHERE timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs) GROUP BY method, credit_card")
        List<MethodSum> methodSumsBetween(long startMs, long endMs, long nowMs);

        @Query("SELECT * FROM spend_transactions WHERE timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs) ORDER BY timestamp DESC, fingerprint ASC")
        List<SpendTransactionRow> spendRowsBetween(long startMs, long endMs, long nowMs);

        @Query("SELECT * FROM spend_transactions WHERE timestamp >= :start AND timestamp < :end "
            + "AND (held_until IS NULL OR held_until <= :now) "
            + "ORDER BY effective_spend_paise DESC, timestamp DESC, fingerprint ASC LIMIT :limit")
        List<SpendTransactionRow> largestPayments(long start, long end, long now, int limit);

        @Query("SELECT timestamp FROM spend_transactions WHERE timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs)")
        List<Long> spendTimestampsBetween(long startMs, long endMs, long nowMs);

        @Query("SELECT * FROM transactions WHERE is_financial = 1 AND timestamp >= :startMs AND timestamp < :endMs ORDER BY timestamp DESC, fingerprint ASC")
        List<TransactionRow> financialRangeOrdered(long startMs, long endMs);

        @Query("SELECT * FROM transactions WHERE is_financial = 1 AND flow_type IN (:flows) AND timestamp >= :startMs AND timestamp < :endMs ORDER BY timestamp DESC, fingerprint ASC")
        List<TransactionRow> activityRowsByFlow(long startMs, long endMs, List<String> flows);

        @Query("SELECT timestamp FROM transactions WHERE fingerprint = :fp LIMIT 1")
        Long timestampFor(String fp);

        @Query("SELECT fingerprint FROM spend_transactions WHERE timestamp >= :startMs AND timestamp < :endMs AND (held_until IS NULL OR held_until <= :nowMs)")
        List<String> spendFingerprintsBetween(long startMs, long endMs, long nowMs);

        @Query("SELECT timestamp FROM spend_transactions WHERE held_until IS NULL OR held_until <= :nowMs")
        List<Long> spendTimestamps(long nowMs);

        @Query("SELECT EXISTS(SELECT 1 FROM spend_transactions WHERE held_until IS NULL OR held_until <= :nowMs LIMIT 1)")
        boolean hasAnySpend(long nowMs);

        @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE is_financial = 1 AND timestamp < :beforeMs LIMIT 1)")
        boolean hasFinancialBefore(long beforeMs);

        @Query("SELECT * FROM transactions WHERE flow_type_source = 'USER'")
        List<TransactionRow> userFlowRows();

        @Query("SELECT * FROM payee_rules ORDER BY created_at DESC")
        List<PayeeRuleRow> allPayeeRules();

        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void upsertPayeeRule(PayeeRuleRow row);

        @Query("DELETE FROM payee_rules WHERE payee_key = :payeeKey")
        void deletePayeeRule(String payeeKey);

        @Query("DELETE FROM payee_rules")
        void clearPayeeRules();

        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void saveAllocations(List<TransactionAllocationRow> rows);

        @Query("DELETE FROM transaction_allocations WHERE fingerprint = :fp")
        void deleteAllocationsFor(String fp);

        @Query("DELETE FROM transaction_allocations WHERE fingerprint IN (:fps)")
        void deleteAllocationsForBatch(List<String> fps);

        @Query("DELETE FROM transaction_allocations")
        void clearAllocations();

        @Query("SELECT * FROM pause_items ORDER BY created_at DESC")
        List<PauseItemRow> allPauseItems();

        @Query("SELECT * FROM pause_items WHERE status = 'WAITING' ORDER BY remind_at ASC")
        List<PauseItemRow> waitingPauseItems();

        @Query("SELECT COALESCE(SUM(amount_paise), 0) FROM pause_items WHERE status = 'SKIPPED'")
        long sumSkippedPausePaise();

        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void upsertPauseItem(PauseItemRow row);

        @Query("SELECT * FROM daily_pace WHERE date = :date LIMIT 1")
        DailyPaceRow dailyPace(String date);

        @Query("SELECT * FROM daily_pace WHERE date >= :startDate AND date <= :endDate ORDER BY date ASC")
        List<DailyPaceRow> dailyPaceRange(String startDate, String endDate);

        @Insert(onConflict = OnConflictStrategy.REPLACE)
        void upsertDailyPace(DailyPaceRow row);
    }

    public static class CategoryCandidate {
        public String fingerprint;
        public long paise;
        public String merchant;
    }

    public static class CategorySum {
        public String category;
        public long totalPaise;
        public int txCount;
    }

    public static class MethodSum {
        public String method;
        public boolean creditCard;
        public long totalPaise;
        public int txCount;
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

    public static class BalanceSnapshotMeta {
        @NonNull public String fingerprint = "";
        public long timestamp;
        public String bank;
        public String accountLabel;
        public long balancePaise;
        public boolean balanceDailyReport;
        @NonNull public String direction = "";
    }

    public static class BankMovementMeta {
        @NonNull public String fingerprint = "";
        public long timestamp;
        @NonNull public String direction = "";
        public String bank;
        public String accountLabel;
        public boolean creditCard;
    }

    public static class CardTxMeta {
        @NonNull public String fingerprint = "";
        public long timestamp;
        public long amount;
        @NonNull public String direction = "";
        public String bank;
        public String accountSuffix;
        public boolean creditCard;
        @NonNull public String flowType = "";
        public long effectiveSpendPaise;
        public String merchant;
    }

    public static class CreditCardPair {
        public String bank;
        public String accountSuffix;
    }

    abstract Parts parts();
    abstract SpendingDao spending();
    private static WorkbenchDatabase instance;

    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `parsed_sms` (`fingerprint` TEXT NOT NULL, `date` INTEGER NOT NULL, `type` INTEGER NOT NULL, `financial` INTEGER NOT NULL, `parserVersion` INTEGER NOT NULL, `rulesVersion` INTEGER NOT NULL, `kind` INTEGER NOT NULL, `amountPaise` INTEGER NOT NULL, `method` TEXT NOT NULL, `bank` TEXT, `cardLast4` TEXT, `creditCard` INTEGER NOT NULL, `category` TEXT, `merchant` TEXT, `balancePaise` INTEGER, `balanceDailyReport` INTEGER NOT NULL, PRIMARY KEY(`fingerprint`))");
        }
    };

    static final Migration MIGRATION_2_3 = new Migration(2, 3) {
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
            WorkbenchDatabase.class, "workbench.sqlite").addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12
            ).build();
        return instance;
    }

    static final Migration MIGRATION_11_12 = new Migration(11, 12) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `account_label` TEXT");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_is_financial_account_label_timestamp_fingerprint` ON `transactions` (`is_financial`, `account_label`, `timestamp` DESC, `fingerprint` ASC)");
        }
    };

    static final Migration MIGRATION_8_9 = new Migration(8, 9) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `daily_pace` (`date` TEXT NOT NULL, `pace_paise` INTEGER NOT NULL, PRIMARY KEY(`date`))");
        }
    };

    static final Migration MIGRATION_10_11 = new Migration(10,11) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `user_parsing_rules` (`id` TEXT NOT NULL, `sender` TEXT NOT NULL, `template` TEXT NOT NULL, `kind` TEXT NOT NULL, `active_after` INTEGER NOT NULL, PRIMARY KEY(`id`))");
        }
    };

    static final Migration MIGRATION_9_10 = new Migration(9, 10) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'SMS'");
        }
    };

    static final Migration MIGRATION_7_8 = new Migration(7, 8) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `flow_type` TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `flow_type_source` TEXT NOT NULL DEFAULT 'AUTO'");
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `paired_transaction_id` TEXT");
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `effective_spend_paise` INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `held_until` INTEGER");
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `note` TEXT");
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `trip_tag` TEXT");
            db.execSQL("UPDATE `transactions` SET `flow_type` = 'EXCLUDED', `flow_type_source` = 'USER', `effective_spend_paise` = 0 WHERE `direction` = 'DEBIT' AND `category` = 'Exclude from spending'");
            db.execSQL("UPDATE `transactions` SET `flow_type` = 'SPEND', `flow_type_source` = 'AUTO', `effective_spend_paise` = `amount` WHERE `is_financial` = 1 AND `direction` = 'DEBIT' AND `flow_type` = ''");
            db.execSQL("UPDATE `transactions` SET `flow_type` = 'INCOME', `flow_type_source` = 'AUTO', `effective_spend_paise` = 0 WHERE `is_financial` = 1 AND `direction` IN ('CREDIT', 'REFUND') AND `flow_type` = ''");
            db.execSQL("UPDATE `transactions` SET `flow_type` = 'TRANSFER', `flow_type_source` = 'AUTO', `effective_spend_paise` = 0 WHERE `is_financial` = 1 AND `direction` = 'TRANSFER' AND `flow_type` = ''");
            db.execSQL("UPDATE `transactions` SET `flow_type` = 'EXCLUDED', `flow_type_source` = 'AUTO', `effective_spend_paise` = 0 WHERE `flow_type` = ''");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_is_financial_flow_type_timestamp` ON `transactions` (`is_financial`, `flow_type`, `timestamp` DESC)");
            db.execSQL("CREATE TABLE IF NOT EXISTS `payee_rules` (`payee_key` TEXT NOT NULL, `flow_type` TEXT NOT NULL, `category` TEXT, `created_at` INTEGER NOT NULL, PRIMARY KEY(`payee_key`))");
            db.execSQL("CREATE TABLE IF NOT EXISTS `transaction_allocations` (`fingerprint` TEXT NOT NULL, `category` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `flow_type` TEXT NOT NULL, `held_until` INTEGER, PRIMARY KEY(`fingerprint`, `category`))");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_allocations_flow_type_timestamp_category` ON `transaction_allocations` (`flow_type`, `timestamp` DESC, `category`)");
            db.execSQL("INSERT OR IGNORE INTO `transaction_allocations` (`fingerprint`, `category`, `amount_paise`, `timestamp`, `flow_type`, `held_until`) SELECT `fingerprint`, COALESCE(NULLIF(`category`, ''), 'Other'), `effective_spend_paise`, `timestamp`, `flow_type`, `held_until` FROM `transactions` WHERE `is_financial` = 1 AND `flow_type` = 'SPEND' AND `effective_spend_paise` > 0");
            db.execSQL("CREATE TABLE IF NOT EXISTS `pause_items` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `amount_paise` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `remind_at` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))");
            db.execSQL("CREATE VIEW `spend_transactions` AS SELECT fingerprint, timestamp, amount, direction, method, bank, account_suffix, merchant, merchant_display, category, category_source, confidence, is_financial, parser_version, rules_version, balance_paise, balance_daily_report, credit_card, flow_type, flow_type_source, paired_transaction_id, effective_spend_paise, held_until, note, trip_tag FROM transactions WHERE is_financial = 1 AND flow_type = 'SPEND' AND effective_spend_paise > 0");
        }
    };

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
