package app.smsworkbench;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.util.*;

final class WorkbenchStore implements WidgetSpendingInsights.SpendSource {
    private static final Object LOCK = new Object();
    private static final Object REVISION_LOCK = new Object();
    // Serializes Android SMS provider scans independently of store read/write lock.
    private static final Object SMS_SYNC_LOCK = new Object();
    private static volatile PhoneInboxScanner.Progress activeUiSyncProgress;
    // All store instances serialize writes under LOCK. A successful write invalidates other snapshots.
    private static volatile long generation;
    private static volatile long inboxGeneration;
    private static volatile boolean revisionsLoaded;

    static long revision() { return generation; }
    static long inboxRevision() { return inboxGeneration; }

    record DirtyDelta(
            boolean globalReset,
            Set<java.time.YearMonth> months,
            boolean touchesBalances,
            boolean touchesCards,
            boolean touchesDaily,
            Set<String> accountKeys,
            Set<String> cardKeys
    ) {
        static final String ALL_ACCOUNTS_SENTINEL = "*";
        static final DirtyDelta NONE = new DirtyDelta(
            false, Collections.emptySet(), false, false, false, Collections.emptySet(), Collections.emptySet());
        static final DirtyDelta GLOBAL = new DirtyDelta(
            true, Collections.emptySet(), true, true, true, Collections.emptySet(), Collections.emptySet());

        DirtyDelta(boolean globalReset, Set<java.time.YearMonth> months,
                   boolean touchesBalances, boolean touchesCards, boolean touchesDaily) {
            this(
                globalReset,
                months,
                touchesBalances,
                touchesCards,
                touchesDaily,
                touchesBalances ? Collections.singleton(ALL_ACCOUNTS_SENTINEL) : Collections.emptySet(),
                touchesCards ? Collections.singleton(ALL_ACCOUNTS_SENTINEL) : Collections.emptySet()
            );
        }

        boolean isEmpty() {
            return !globalReset && months.isEmpty() && !touchesBalances && !touchesCards && !touchesDaily
                && accountKeys.isEmpty() && cardKeys.isEmpty();
        }

        DirtyDelta merge(DirtyDelta other) {
            if (other == null || other.isEmpty()) return this;
            if (this.isEmpty()) return other;
            if (this.globalReset || other.globalReset) return GLOBAL;
            var merged = new java.util.LinkedHashSet<java.time.YearMonth>(this.months);
            merged.addAll(other.months);
            var mergedAccounts = new java.util.LinkedHashSet<String>(this.accountKeys);
            mergedAccounts.addAll(other.accountKeys);
            var mergedCards = new java.util.LinkedHashSet<String>(this.cardKeys);
            mergedCards.addAll(other.cardKeys);
            return new DirtyDelta(
                false,
                Collections.unmodifiableSet(merged),
                this.touchesBalances || other.touchesBalances,
                this.touchesCards || other.touchesCards,
                this.touchesDaily || other.touchesDaily,
                Collections.unmodifiableSet(mergedAccounts),
                Collections.unmodifiableSet(mergedCards)
            );
        }
    }

    private record DeltaRecord(long revision, DirtyDelta delta) {}
    private static final int MAX_DELTA_HISTORY = 64;
    private static final java.util.ArrayDeque<DeltaRecord> DELTA_HISTORY = new java.util.ArrayDeque<>();

    static DirtyDelta dirtyDeltaSince(long fromRevision) {
        synchronized (REVISION_LOCK) {
            long current = generation;
            if (fromRevision == current) return DirtyDelta.NONE;
            if (fromRevision <= 0L || fromRevision > current || DELTA_HISTORY.isEmpty()) return DirtyDelta.GLOBAL;
            if (DELTA_HISTORY.peekFirst().revision() > fromRevision + 1L) return DirtyDelta.GLOBAL;
            boolean touchesBalances = false;
            boolean touchesCards = false;
            boolean touchesDaily = false;
            var months = new java.util.LinkedHashSet<java.time.YearMonth>();
            var accountKeys = new java.util.LinkedHashSet<String>();
            var cardKeys = new java.util.LinkedHashSet<String>();
            boolean matchedAny = false;
            for (var rec : DELTA_HISTORY) {
                if (rec.revision() <= fromRevision) continue;
                matchedAny = true;
                var d = rec.delta();
                if (d.globalReset()) return DirtyDelta.GLOBAL;
                months.addAll(d.months());
                touchesBalances |= d.touchesBalances();
                touchesCards |= d.touchesCards();
                touchesDaily |= d.touchesDaily();
                accountKeys.addAll(d.accountKeys());
                cardKeys.addAll(d.cardKeys());
            }
            if (!matchedAny) return DirtyDelta.GLOBAL;
            return new DirtyDelta(
                false,
                Collections.unmodifiableSet(months),
                touchesBalances,
                touchesCards,
                touchesDaily,
                Collections.unmodifiableSet(accountKeys),
                Collections.unmodifiableSet(cardKeys)
            );
        }
    }

    private static DirtyDelta deltaForMessages(Iterable<Ledger.Message> messages, java.time.ZoneId zone, boolean forceDaily) {
        return deltaForMessages(messages, null, zone, forceDaily);
    }

    private static DirtyDelta deltaForMessages(
            Iterable<Ledger.Message> messages,
            DailyLedger daily,
            java.time.ZoneId zone,
            boolean forceDaily
    ) {
        if (messages == null) return DirtyDelta.NONE;
        var months = new java.util.LinkedHashSet<java.time.YearMonth>();
        var accountKeys = new java.util.LinkedHashSet<String>();
        var cardKeys = new java.util.LinkedHashSet<String>();
        boolean touchesBalances = false;
        boolean touchesCards = false;
        boolean any = false;
        for (var m : messages) {
            if (m == null) continue;
            any = true;
            months.add(java.time.YearMonth.from(java.time.Instant.ofEpochMilli(m.date).atZone(zone)));
            if (BankBalances.bankFor(m) != null || FinanceSms.cardPayment(m.body)) {
                touchesBalances = true;
                String acctKey = BankBalances.accountKey(m, daily);
                accountKeys.add(acctKey != null ? acctKey : DirtyDelta.ALL_ACCOUNTS_SENTINEL);
            }
            if (CardAccounts.isCreditCard(m.body) || CardAccounts.hasBalanceNotice(m.body)
                    || (m.transaction() != null && TransactionParties.hasCardDetails(m.body))) {
                touchesCards = true;
                String issuer = BankBalances.bankFor(m);
                String last4 = TransactionParties.cardSuffix(m.body);
                cardKeys.add((issuer != null && !last4.isEmpty()) ? (issuer + "|" + last4) : DirtyDelta.ALL_ACCOUNTS_SENTINEL);
            }
        }
        if (!any) return DirtyDelta.NONE;
        return new DirtyDelta(
            false,
            Collections.unmodifiableSet(months),
            touchesBalances,
            touchesCards,
            forceDaily,
            Collections.unmodifiableSet(accountKeys),
            Collections.unmodifiableSet(cardKeys)
        );
    }

    private DirtyDelta deltaForDailyDiff(DailyLedger previous, DailyLedger next, java.time.ZoneId zone) {
        if (previous == next) return DirtyDelta.NONE;
        var allKeys = new java.util.HashSet<String>();
        if (previous != null) allKeys.addAll(previous.keys());
        if (next != null) allKeys.addAll(next.keys());
        var months = new java.util.LinkedHashSet<java.time.YearMonth>();
        var accountKeys = new java.util.LinkedHashSet<String>();
        var cardKeys = new java.util.LinkedHashSet<String>();
        boolean touchesBalances = false;
        boolean touchesCards = false;
        boolean touchesDaily = false;
        for (String key : allKeys) {
            String prevVal = previous == null ? "" : previous.get(key);
            String nextVal = next == null ? "" : next.get(key);
            if (java.util.Objects.equals(prevVal, nextVal)) continue;
            touchesDaily = true;
            if (key.startsWith("cardpayacct:")) {
                touchesBalances = true;
                touchesCards = true;
                String cKey = key.substring("cardpayacct:".length());
                cardKeys.add(!cKey.isEmpty() ? cKey : DirtyDelta.ALL_ACCOUNTS_SENTINEL);
                if (!prevVal.isEmpty()) accountKeys.add(prevVal.indexOf('|') > 0 ? prevVal : DirtyDelta.ALL_ACCOUNTS_SENTINEL);
                if (!nextVal.isEmpty()) accountKeys.add(nextVal.indexOf('|') > 0 ? nextVal : DirtyDelta.ALL_ACCOUNTS_SENTINEL);
                continue;
            }
            if ("self_ids".equals(key)) {
                touchesBalances = true;
                touchesCards = true;
                accountKeys.add(DirtyDelta.ALL_ACCOUNTS_SENTINEL);
                cardKeys.add(DirtyDelta.ALL_ACCOUNTS_SENTINEL);
                continue;
            }
            if (key.startsWith("merchant:") || key.startsWith("merchantdate:")
                    || key.startsWith("payeerule:") || key.startsWith("review:")
                    || key.startsWith("hidecat:")) {
                return DirtyDelta.GLOBAL;
            }
            if (key.startsWith("budget:")) {
                int colon = key.indexOf(':', "budget:".length());
                String ymRaw = colon > 0 ? key.substring("budget:".length(), colon) : key.substring("budget:".length());
                try {
                    months.add(java.time.YearMonth.parse(ymRaw));
                    continue;
                } catch (Exception ignored) {}
            }
            int sep = key.indexOf(':');
            if (sep > 0) {
                String prefix = key.substring(0, sep);
                String rest = key.substring(sep + 1);
                if ("category".equals(prefix) || "note".equals(prefix) || "tags".equals(prefix)
                        || "triptag".equals(prefix) || "split".equals(prefix) || "people".equals(prefix)
                        || "exclude".equals(prefix) || "method".equals(prefix) || "flow".equals(prefix)
                        || "flowsrc".equals(prefix) || "flowpair".equals(prefix) || "flowdismiss".equals(prefix)
                        || "needsdismiss".equals(prefix)) {
                    if ("flow".equals(prefix) || "flowsrc".equals(prefix) || "flowpair".equals(prefix)
                            || "split".equals(prefix) || "method".equals(prefix) || "exclude".equals(prefix)) {
                        touchesBalances = true;
                        touchesCards = true;
                        accountKeys.add(DirtyDelta.ALL_ACCOUNTS_SENTINEL);
                        cardKeys.add(DirtyDelta.ALL_ACCOUNTS_SENTINEL);
                    }
                    Long ts = db.spending().timestampFor(rest);
                    if (ts != null) {
                        months.add(java.time.YearMonth.from(java.time.Instant.ofEpochMilli(ts).atZone(zone)));
                    } else {
                        return DirtyDelta.GLOBAL;
                    }
                }
            }
        }
        if (!touchesDaily) return DirtyDelta.NONE;
        return new DirtyDelta(
            false,
            Collections.unmodifiableSet(months),
            touchesBalances,
            touchesCards,
            true,
            Collections.unmodifiableSet(accountKeys),
            Collections.unmodifiableSet(cardKeys)
        );
    }

    private static void ensureRevisionsLoaded(Context context) {
        if (revisionsLoaded) return;
        synchronized (REVISION_LOCK) {
            if (revisionsLoaded) return;
            var prefs = context.getApplicationContext().getSharedPreferences("workbench_revisions", Context.MODE_PRIVATE);
            generation = prefs.getLong("generation", 0L);
            inboxGeneration = prefs.getLong("inbox_generation", 0L);
            revisionsLoaded = true;
        }
    }

    private void bumpRevisions(boolean inboxChanged) {
        bumpRevisions(inboxChanged, DirtyDelta.GLOBAL);
    }

    private void bumpRevisions(boolean inboxChanged, DirtyDelta delta) {
        synchronized (REVISION_LOCK) {
            if (inboxChanged) inboxGeneration++;
            generation++;
            DirtyDelta effective = delta == null ? DirtyDelta.GLOBAL : delta;
            if (!effective.isEmpty()) {
                DELTA_HISTORY.addLast(new DeltaRecord(generation, effective));
                while (DELTA_HISTORY.size() > MAX_DELTA_HISTORY) DELTA_HISTORY.removeFirst();
            }
            context.getApplicationContext().getSharedPreferences("workbench_revisions", Context.MODE_PRIVATE).edit()
                .putLong("generation", generation)
                .putLong("inbox_generation", inboxGeneration)
                .commit();
        }
    }
    private List<Ledger.Message> indexedSource;
    private Map<String, Ledger.Message> indexedMessages;
    private Archive.State indexedState;
    private Set<Ledger.Message> archivedObjects;
    boolean tripHadCurrentSnapshot;
    private long savedGeneration = -1;
    private WorkbenchData savedTripData;
    private final Context context;
    private final WorkbenchDatabase db;
    private final WorkbenchTripStorage tripStorage;
    private final AtomicFile inbox;
    private final AtomicFile legacyTrips;

    WorkbenchStore(Context context) {
        this.context = context.getApplicationContext();
        ensureRevisionsLoaded(this.context);
        db = WorkbenchDatabase.open(context);
        tripStorage = new WorkbenchTripStorage(context);
        inbox = new AtomicFile(new File(context.getFilesDir(), "inbox.bin"));
        legacyTrips = new AtomicFile(new File(context.getFilesDir(), "trips.bin"));
    }

    interface MigrationProgress {
        void onProgress(int processed, int total);
        boolean isPaused();
    }

    private static WorkbenchDatabase.TransactionRow toEntity(ParsedSmsIndex.Row r) {
        var e = new WorkbenchDatabase.TransactionRow();
        e.fingerprint = r.fingerprint();
        e.timestamp = r.date();
        e.amount = r.amountPaise();
        e.direction = r.kind() == 1 ? "DEBIT" : r.kind() == 2 ? "CREDIT" : r.kind() == 3 ? "REFUND" : r.kind() == 4 ? "TRANSFER" : r.kind() == 5 ? "BILL" : "";
        e.method = r.method();
        e.bank = r.bank();
        e.accountSuffix = r.cardLast4();
        e.merchant = r.merchant();
        e.merchantDisplay = r.merchantDisplay();
        e.category = r.category();
        e.categorySource = r.categorySource();
        e.confidence = r.confidence();
        e.isFinancial = r.financial();
        e.parserVersion = r.parserVersion();
        e.rulesVersion = r.rulesVersion();
        e.balancePaise = r.balancePaise();
        e.balanceDailyReport = r.balanceDailyReport();
        e.creditCard = r.creditCard();
        e.flowType = r.flowType();
        e.flowTypeSource = r.flowTypeSource();
        e.pairedTransactionId = r.pairedTransactionId();
        e.effectiveSpendPaise = r.effectiveSpendPaise();
        e.heldUntil = r.heldUntil();
        e.note = r.note();
        e.tripTag = r.tripTag();
        e.source = r.type() == ManualCash.TYPE ? ManualCash.SOURCE_MANUAL : "SMS";
        e.accountLabel = r.accountLabel();
        return e;
    }

    boolean needsPlainMigration() {
        return !context.getSharedPreferences("workbench_migration", Context.MODE_PRIVATE).getBoolean("plain_done", false);
    }

    void migrateLegacyEncryptedToPlain(MigrationProgress progress) throws Exception {
        var prefs = context.getSharedPreferences("workbench_migration", Context.MODE_PRIVATE);
        if (prefs.getBoolean("plain_done", false)) return;
        List<String> owners;
        synchronized (LOCK) {
            owners = db.parts().owners();
        }
        int total = owners.size();
        int batchSize = 250;
        for (int start = 0; start < total; start += batchSize) {
            while (progress != null && progress.isPaused()) {
                try { Thread.sleep(150); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            }
            final int batchStart = start;
            final int batchEnd = Math.min(total, start + batchSize);
            synchronized (LOCK) {
                db.runInTransaction(() -> {
                    for (int i = batchStart; i < batchEnd; i++) {
                        String owner = owners.get(i);
                        var parts = db.parts().read(owner);
                        if (parts.isEmpty()) continue;
                        var bytes = new ByteArrayOutputStream();
                        for (var row : parts) bytes.write(row.payload);
                        byte[] raw = bytes.toByteArray();
                        if (!DeviceSecrets.encrypted(raw)) continue;
                        byte[] clear = DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY, raw);
                        if (owner.startsWith("sms:") && Archive.decodeRows(clear).messages().size() != 1) {
                            throw new IOException("Row verification failed for " + owner);
                        }
                        db.put(owner, clear);
                        if (!Arrays.equals(db.get(owner), clear)) {
                            throw new IOException("Plain write verification failed for " + owner);
                        }
                    }
                    return null;
                });
            }
            if (progress != null) progress.onProgress(batchEnd, total);
        }
        prefs.edit().putBoolean("plain_done", true).apply();
    }

    boolean autoCategorizeEnabled() {
        return new NotificationPreferences(context).feature("auto_categorize", true);
    }

    int autoCategorizedCount() {
        return db.parts().autoCategorizedCount();
    }

    void clearAutoCategories() {
        synchronized (LOCK) {
            db.parts().clearAutoCategories();
        }
    }

    boolean parsedIndexNeedsRebuild(DailyLedger daily, FinanceAdjustments adjusted, int messageCount) {
        int rulesVer = ParsedSmsIndex.rulesVersion(daily, adjusted, autoCategorizeEnabled());
        return db.parts().currentTransactionCount(ParsedSmsIndex.PARSER_VERSION, rulesVer) != messageCount;
    }

    boolean hasFreshTransactionIndex(DailyLedger daily, FinanceAdjustments adjusted) {
        int txCount = db.parts().transactionCount();
        if (txCount <= 0) return false;
        int rulesVer = ParsedSmsIndex.rulesVersion(daily, adjusted, autoCategorizeEnabled());
        return db.parts().currentTransactionCount(ParsedSmsIndex.PARSER_VERSION, rulesVer) == txCount;
    }

    private Map<String, String> dictionary() {
        try {
            return AutoCategorizer.loadDictionary(context.getAssets().open("merchants.json"));
        } catch (Exception failure) { SafeLog.failure("WorkbenchStore-site-165", failure);
            return AutoCategorizer.loadDictionary(null);
        }
    }

    int rebuildParsedIndex(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjusted, java.time.ZoneId zone) {
        boolean autoEnabled = autoCategorizeEnabled();
        int rulesVer = ParsedSmsIndex.rulesVersion(daily, adjusted, autoEnabled);
        var dictionary = dictionary();
        long nowMs = System.currentTimeMillis();
        synchronized (LOCK) {
            db.runInTransaction(() -> {
                var userRows = new HashMap<String, WorkbenchDatabase.TransactionRow>();
                for (var u : db.parts().userCategorizedRows()) userRows.put(u.fingerprint, u);
                var userFlows = loadPersistedUserFlowsLocked();
                var dbRules = loadPayeeRulesLocked();
                var ledger = SpendingLedger.build(messages, daily, adjusted, dbRules, userFlows, dictionary, autoEnabled, zone, nowMs);
                syncPayeeRulesToRoomLocked(daily, dbRules);

                db.parts().clearTransactions();
                db.spending().clearAllocations();
                var batch = new ArrayList<WorkbenchDatabase.TransactionRow>(250);
                var allocBatch = new ArrayList<WorkbenchDatabase.TransactionAllocationRow>(250);
                for (var m : messages) {
                    var resolved = ledger.rowFor(m.fingerprint());
                    var entity = toEntity(ParsedSmsIndex.parse(m, daily, adjusted, zone,
                        ParsedSmsIndex.PARSER_VERSION, rulesVer, dictionary, autoEnabled, resolved));
                    var preserved = userRows.get(entity.fingerprint);
                    if (preserved != null && preserved.category != null && !preserved.category.isEmpty()) {
                        entity.category = preserved.category;
                        entity.categorySource = AutoCategorizer.SOURCE_USER;
                        entity.confidence = AutoCategorizer.CONF_HIGH;
                    }
                    batch.add(entity);
                    if (resolved != null && resolved.flowType() == FlowType.SPEND && resolved.effectiveSpendPaise() > 0L) {
                        addAllocationRows(allocBatch, resolved);
                    }
                    if (batch.size() >= 250) {
                        db.parts().saveTransactions(batch);
                        batch.clear();
                    }
                    if (allocBatch.size() >= 250) {
                        db.spending().saveAllocations(allocBatch);
                        allocBatch.clear();
                    }
                }
                if (!batch.isEmpty()) db.parts().saveTransactions(batch);
                if (!allocBatch.isEmpty()) db.spending().saveAllocations(allocBatch);
                return null;
            });
            clearPageCache();
        }
        return messages.size();
    }

    private Map<String, SpendingLedger.WorkbenchStoreFlowOverride> loadPersistedUserFlowsLocked() {
        var map = new HashMap<String, SpendingLedger.WorkbenchStoreFlowOverride>();
        for (var u : db.spending().userFlowRows()) {
            FlowType ft = FlowType.fromStored(u.flowType, null);
            if (ft != null) {
                map.put(u.fingerprint, new SpendingLedger.WorkbenchStoreFlowOverride(ft, FlowTypeSource.USER, u.pairedTransactionId));
            }
        }
        return map;
    }

    private Map<String, PayeeRule> loadPayeeRulesLocked() {
        var map = new LinkedHashMap<String, PayeeRule>();
        for (var r : db.spending().allPayeeRules()) {
            FlowType ft = FlowType.fromStored(r.flowType, null);
            if (ft != null) map.put(r.payeeKey, new PayeeRule(r.payeeKey, ft, r.category, r.createdAt));
        }
        PAYEE_RULE_CACHE.replace(map);
        return map;
    }

    private void syncPayeeRulesToRoomLocked(DailyLedger daily, Map<String, PayeeRule> existingRoomRules) {
        if (daily == null) return;
        var dailyRules = PayeeRule.fromDaily(daily);
        for (var rule : dailyRules.values()) {
            var old = existingRoomRules.get(rule.payeeKey());
            if (old == null || old.flowType() != rule.flowType() || !Objects.equals(old.category(), rule.category())) {
                var row = new WorkbenchDatabase.PayeeRuleRow();
                row.payeeKey = rule.payeeKey();
                row.flowType = rule.flowType().name();
                row.category = rule.category();
                row.createdAt = rule.createdAt();
                db.spending().upsertPayeeRule(row);
                existingRoomRules.put(rule.payeeKey(), rule);
            }
        }
        PAYEE_RULE_CACHE.replace(existingRoomRules);
    }

    private static void addAllocationRows(List<WorkbenchDatabase.TransactionAllocationRow> out, SpendingLedger.ResolvedRow resolved) {
        for (var e : resolved.categoryPaise().entrySet()) {
            if (e.getValue() <= 0L) continue;
            var ar = new WorkbenchDatabase.TransactionAllocationRow();
            ar.fingerprint = resolved.message().fingerprint();
            ar.category = e.getKey();
            ar.amountPaise = e.getValue();
            ar.timestamp = resolved.message().date;
            ar.flowType = resolved.flowType().name();
            ar.heldUntil = resolved.heldUntilMs();
            out.add(ar);
        }
    }

    // ---- Canonical SpendingDao Queries (single SQL source of truth) ----

    @Override public long spendTotalBetween(long startMs, long endMs) {
        return db.spending().sumSpendBetween(startMs, endMs, System.currentTimeMillis());
    }

    int spendCountBetween(long startMs, long endMs) {
        return db.spending().countSpendBetween(startMs, endMs, System.currentTimeMillis());
    }

    Map<String, java.math.BigDecimal> spendCategoryTotals(java.time.YearMonth month, java.time.ZoneId zone) {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        return spendCategoryTotalsBetween(start, end);
    }

    @Override public Map<String, java.math.BigDecimal> spendCategoryTotalsBetween(long startMs, long endMs) {
        var out = new java.util.TreeMap<String, java.math.BigDecimal>();
        for (var row : db.spending().categorySumsBetween(startMs, endMs, System.currentTimeMillis())) {
            out.put(row.category, CategorySplit.rupees(row.totalPaise));
        }
        return out;
    }

    record MonthSpendSummary(
            Map<String, java.math.BigDecimal> totals,
            Map<String, Integer> categoryCounts,
            int expenseCount
    ) {}

    MonthSpendSummary monthSpendSummary(java.time.YearMonth month, java.time.ZoneId zone) {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long nowMs = System.currentTimeMillis();
        var totals = new java.util.TreeMap<String, java.math.BigDecimal>();
        var counts = new java.util.TreeMap<String, Integer>();
        for (var row : db.spending().categorySumsBetween(start, end, nowMs)) {
            if (row.category == null || row.totalPaise <= 0L) continue;
            totals.put(row.category, CategorySplit.rupees(row.totalPaise));
            counts.put(row.category, row.txCount);
        }
        int expenseCount = db.spending().countSpendBetween(start, end, nowMs);
        return new MonthSpendSummary(
            Collections.unmodifiableMap(totals),
            Collections.unmodifiableMap(counts),
            expenseCount
        );
    }

    List<Long> spendTimestamps(long nowMs) {
        return db.spending().spendTimestamps(nowMs);
    }

    boolean hasAnySpend(long nowMs) {
        return db.spending().hasAnySpend(nowMs);
    }

    boolean hasFinancialBefore(long beforeMs) {
        return db.spending().hasFinancialBefore(beforeMs);
    }

    boolean monthHasPersonalShares(java.time.YearMonth month, java.time.ZoneId zone) throws Exception {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        if (!db.parts().exists("sms-index")) return false;
        var fps = db.spending().spendFingerprintsBetween(start, end, System.currentTimeMillis());
        if (fps.isEmpty()) return false;
        for (int i = 0; i < fps.size(); i += 400) {
            var slice = fps.subList(i, Math.min(fps.size(), i + 400));
            for (var m : decodeMessagesForFingerprints(slice)) {
                if (m.hasPeople()) return true;
            }
        }
        return false;
    }

    List<WorkbenchDatabase.MerchantSum> spendTopMerchants(long startMs, long endMs, int limit) {
        return db.spending().topMerchantsBetween(startMs, endMs, System.currentTimeMillis(), limit);
    }

    long spendMerchantTotal(String merchant, long startMs, long endMs) {
        return db.spending().merchantTotalBetween(merchant, startMs, endMs, System.currentTimeMillis());
    }

    DailyWidgetTotals spendDailyMethodTotals(java.time.LocalDate day, java.time.ZoneId zone) {
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var card = java.math.BigDecimal.ZERO;
        var upi = java.math.BigDecimal.ZERO;
        for (var row : db.spending().methodSumsBetween(start, end, System.currentTimeMillis())) {
            var amt = CategorySplit.rupees(row.totalPaise);
            if (row.creditCard || Trip.Method.CARD.name().equals(row.method)) card = card.add(amt);
            else if (Trip.Method.UPI.name().equals(row.method)) upi = upi.add(amt);
        }
        return new DailyWidgetTotals(card, upi);
    }

    Set<java.time.LocalDate> spendDaysBetween(long startMs, long endMs, java.time.ZoneId zone) {
        var days = new HashSet<java.time.LocalDate>();
        for (long ts : db.spending().spendTimestampsBetween(startMs, endMs, System.currentTimeMillis())) {
            days.add(java.time.Instant.ofEpochMilli(ts).atZone(zone).toLocalDate());
        }
        return days;
    }

    Map<String, PayeeRule> allPayeeRules() {
        var cachedCopy = PAYEE_RULE_CACHE.peekCopy();
        if (cachedCopy != null) return cachedCopy;
        // Check before acquiring LOCK: import/index writes may hold it for seconds.
        if (android.os.Looper.getMainLooper() == android.os.Looper.myLooper()) return Collections.emptyMap();
        synchronized (LOCK) {
            var syncedCopy = PAYEE_RULE_CACHE.peekCopy();
            return syncedCopy != null ? syncedCopy : new LinkedHashMap<>(loadPayeeRulesLocked());
        }
    }

    Map<String, PayeeRule> payeeRulesForUi(DailyLedger daily) {
        return PAYEE_RULE_CACHE.peekCopyOrDaily(daily);
    }

    void savePayeeRule(PayeeRule rule) {
        if (rule == null || rule.payeeKey().isEmpty() || rule.flowType() == FlowType.NOT_ME) return;
        synchronized (LOCK) {
            var row = new WorkbenchDatabase.PayeeRuleRow();
            row.payeeKey = rule.payeeKey();
            row.flowType = rule.flowType().name();
            row.category = rule.category();
            row.createdAt = rule.createdAt();
            db.spending().upsertPayeeRule(row);
            if (!PAYEE_RULE_CACHE.isReady()) loadPayeeRulesLocked();
            else PAYEE_RULE_CACHE.upsert(rule);
        }
    }

    void deletePayeeRule(String payeeKey) {
        if (payeeKey == null || payeeKey.isEmpty()) return;
        synchronized (LOCK) {
            String norm = PayeeRule.normalizeKey(payeeKey);
            db.spending().deletePayeeRule(norm);
            PAYEE_RULE_CACHE.remove(norm);
        }
    }

    record FlowUndoSnapshot(DailyLedger previousDaily, List<PayeeRule> previousRules, List<WorkbenchDatabase.TransactionRow> previousUserFlowRows) {}

    DailyLedger applyFlowChange(
            List<Ledger.Message> targetMessages,
            FlowType newFlow,
            String pairedFingerprint,
            PayeeRule optionalRule,
            java.time.ZoneId zone
    ) throws Exception {
        synchronized (LOCK) {
            byte[] raw = db.get("daily");
            DailyLedger current = raw == null ? DailyLedger.EMPTY : DailyLedger.decode(raw);
            DailyLedger next = current;
            long now = System.currentTimeMillis();
            for (var m : targetMessages) {
                String fp = m.fingerprint();
                next = next.with("flow:" + fp, newFlow.name())
                    .with("flowsrc:" + fp, FlowTypeSource.USER.name())
                    .with("flowdismiss:" + fp, newFlow == FlowType.SPEND ? "1" : "");
                if (pairedFingerprint != null && !pairedFingerprint.isEmpty() && targetMessages.size() == 1) {
                    next = next.with("flowpair:" + fp, pairedFingerprint)
                        .with("flow:" + pairedFingerprint, FlowType.TRANSFER.name())
                        .with("flowsrc:" + pairedFingerprint, FlowTypeSource.USER.name())
                        .with("flowpair:" + pairedFingerprint, fp);
                } else if (newFlow != FlowType.TRANSFER) {
                    String oldPair = next.get("flowpair:" + fp);
                    next = next.with("flowpair:" + fp, "");
                    if (!oldPair.isEmpty()) {
                        next = next.with("flowpair:" + oldPair, "")
                            .with("flow:" + oldPair, "")
                            .with("flowsrc:" + oldPair, "");
                    }
                }
            }
            if (optionalRule != null && newFlow != FlowType.NOT_ME && !optionalRule.payeeKey().isEmpty()) {
                next = PayeeRule.writeToDaily(next, optionalRule);
            }
            final DailyLedger finalDaily = next;
            db.runInTransaction(() -> {
                db.put("daily", finalDaily.encode());
                db.put("summary/dirty", new byte[]{1});
                db.put("summary/all", new byte[]{1});
                if (optionalRule != null && newFlow != FlowType.NOT_ME && !optionalRule.payeeKey().isEmpty()) {
                    var row = new WorkbenchDatabase.PayeeRuleRow();
                    row.payeeKey = optionalRule.payeeKey();
                    row.flowType = optionalRule.flowType().name();
                    row.category = optionalRule.category();
                    row.createdAt = optionalRule.createdAt() > 0 ? optionalRule.createdAt() : now;
                    db.spending().upsertPayeeRule(row);
                }
                return null;
            });
            if (cached != null) cached = new WorkbenchData(cached.inbox(), cached.trips(), finalDaily);
            var full = cached != null ? cached : readLocked();
            rebuildParsedIndex(full.inbox().messages(), finalDaily, full.adjustments(), zone);
            DirtyDelta flowDelta;
            if (optionalRule != null && newFlow != FlowType.NOT_ME && !optionalRule.payeeKey().isEmpty()) {
                flowDelta = DirtyDelta.GLOBAL;
            } else {
                var months = new java.util.LinkedHashSet<java.time.YearMonth>();
                for (var m : targetMessages) {
                    months.add(java.time.YearMonth.from(java.time.Instant.ofEpochMilli(m.date).atZone(zone)));
                }
                if (pairedFingerprint != null && !pairedFingerprint.isEmpty()) {
                    Long pairedTs = db.spending().timestampFor(pairedFingerprint);
                    if (pairedTs != null) months.add(java.time.YearMonth.from(java.time.Instant.ofEpochMilli(pairedTs).atZone(zone)));
                }
                flowDelta = new DirtyDelta(false, Collections.unmodifiableSet(months), true, true, true);
            }
            bumpRevisions(false, flowDelta);
            CommitmentsRepository.invalidateMemory();
            SpendingWidget.refresh(context);
            return finalDaily;
        }
    }

    DailyLedger restoreDailyAndSync(DailyLedger previousDaily, List<PayeeRule> previousRules, java.time.ZoneId zone) throws Exception {
        synchronized (LOCK) {
            var restoredRules = new LinkedHashMap<String, PayeeRule>();
            db.runInTransaction(() -> {
                db.put("daily", previousDaily.encode());
                db.put("summary/dirty", new byte[]{1});
                db.put("summary/all", new byte[]{1});
                db.spending().clearPayeeRules();
                if (previousRules != null) {
                    for (var r : previousRules) {
                        var row = new WorkbenchDatabase.PayeeRuleRow();
                        row.payeeKey = r.payeeKey();
                        row.flowType = r.flowType().name();
                        row.category = r.category();
                        row.createdAt = r.createdAt();
                        db.spending().upsertPayeeRule(row);
                        restoredRules.put(r.payeeKey(), r);
                    }
                }
                return null;
            });
            PAYEE_RULE_CACHE.replace(restoredRules);
            if (cached != null) cached = new WorkbenchData(cached.inbox(), cached.trips(), previousDaily);
            var full = cached != null ? cached : readLocked();
            rebuildParsedIndex(full.inbox().messages(), previousDaily, full.adjustments(), zone);
            bumpRevisions(false, DirtyDelta.GLOBAL);
            CommitmentsRepository.invalidateMemory();
            SpendingWidget.refresh(context);
            return previousDaily;
        }
    }

    List<Ledger.Message> financialMessages(List<Ledger.Message> allMessages, DailyLedger daily, FinanceAdjustments adjusted, java.time.ZoneId zone) {
        var fps = new HashSet<>(db.parts().financialFingerprints());
        if ((fps.isEmpty() || db.parts().transactionCount() != allMessages.size()) && !allMessages.isEmpty()) {
            return ParsedSmsIndex.filterFinancial(allMessages);
        }
        var out = new ArrayList<Ledger.Message>(fps.size());
        for (var m : allMessages) {
            if (fps.contains(m.fingerprint())) out.add(m);
        }
        return out;
    }

    List<ParsedSmsIndex.Row> derivedFinancialRows(List<Ledger.Message> allMessages, DailyLedger daily, FinanceAdjustments adjusted, java.time.ZoneId zone) {
        var dbRows = db.parts().financialRows();
        if (!dbRows.isEmpty()) {
            var displayByFp = new HashMap<String, String>(dbRows.size() * 2);
            var out = new ArrayList<ParsedSmsIndex.Row>(dbRows.size());
            for (var e : dbRows) {
                int kind = "DEBIT".equals(e.direction) ? 1 : "CREDIT".equals(e.direction) ? 2 : "REFUND".equals(e.direction) ? 3 : "TRANSFER".equals(e.direction) ? 4 : "BILL".equals(e.direction) ? 5 : 0;
                out.add(new ParsedSmsIndex.Row(e.fingerprint, e.timestamp, 1, e.isFinancial, e.parserVersion, e.rulesVersion,
                    kind, e.amount, e.method, e.bank, e.accountSuffix, e.creditCard, e.category, e.merchant, e.balancePaise, e.balanceDailyReport,
                    e.categorySource, e.confidence, e.merchantDisplay,
                    e.flowType, e.flowTypeSource, e.pairedTransactionId, e.effectiveSpendPaise, e.heldUntil, e.note, e.tripTag, e.accountLabel));
                if (e.merchantDisplay != null) displayByFp.put(e.fingerprint, e.merchantDisplay);
            }
            if (!displayByFp.isEmpty()) {
                for (var m : allMessages) {
                    String md = displayByFp.get(m.fingerprint());
                    if (md != null) m.cacheMerchant(md);
                }
            }
            return out;
        }
        var out = new ArrayList<ParsedSmsIndex.Row>();
        int rulesVer = ParsedSmsIndex.rulesVersion(daily, adjusted);
        for (var m : allMessages) {
            if (ParsedSmsIndex.isFinancial(m)) {
                out.add(ParsedSmsIndex.parse(m, daily, adjusted, zone, ParsedSmsIndex.PARSER_VERSION, rulesVer));
            }
        }
        return out;
    }

    WorkbenchData read() throws Exception {
        synchronized (LOCK) { return readLocked(); }
    }

    WorkbenchData readForTrip() throws Exception {
        synchronized (LOCK) {
            savedTripData = readLocked();
            savedGeneration = generation;
            return savedTripData;
        }
    }

    List<Trip> tripDirectory() throws Exception {
        synchronized (LOCK) {
            return db.parts().exists("order") ? readTrips() : readLocked().trips();
        }
    }

    private static WorkbenchData cached;
    private static FinanceState cachedFinanceState;
    private static long cachedFinanceRevision = -1;
    private static final PayeeRuleSnapshot PAYEE_RULE_CACHE = new PayeeRuleSnapshot();
    private static final Object PAGE_CACHE_LOCK = new Object();
    private static long pageCacheEpoch = 0;
    private static final int PAGE_CACHE_MAX = 12;
    private static final LinkedHashMap<String, List<Ledger.Message>> pageCache =
        new LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, List<Ledger.Message>> eldest) {
                return size() > PAGE_CACHE_MAX;
            }
        };

    static WorkbenchData peekCached() {
        synchronized (LOCK) {
            return cached;
        }
    }

    static void clearCacheForBenchmark() {
        synchronized (LOCK) {
            cached = null;
            cachedFinanceState = null;
            cachedFinanceRevision = -1;
            PAYEE_RULE_CACHE.clear();
            clearPageCache();
        }
    }

    static void clearPageCache() {
        synchronized (PAGE_CACHE_LOCK) {
            pageCache.clear();
            pageCacheEpoch++;
        }
    }

    @Override public boolean hasTransactionIndex() {
        return db.parts().transactionCount() > 0;
    }

    Map<String, String> monthMerchantDisplayMap(long startMs, long endMs) {
        var rows = db.parts().monthMerchantDisplay(startMs, endMs);
        var map = new HashMap<String, String>(rows.size() * 2 + 1);
        for (var r : rows) map.put(r.fingerprint, r.merchantDisplay);
        return map;
    }

    void warmMonthMerchants(List<Ledger.Message> messages, long startMs, long endMs) {
        var map = monthMerchantDisplayMap(startMs, endMs);
        if (map.isEmpty()) return;
        for (var m : messages) {
            if (m.date < startMs || m.date >= endMs) continue;
            String md = map.get(m.fingerprint());
            if (md != null) m.cacheMerchant(md);
        }
    }

    void warmAllMerchants(List<Ledger.Message> messages) {
        var rows = db.parts().allMerchantDisplay();
        if (rows.isEmpty()) return;
        var map = new HashMap<String, String>(rows.size() * 2 + 1);
        for (var r : rows) map.put(r.fingerprint, r.merchantDisplay);
        for (var m : messages) {
            String md = map.get(m.fingerprint());
            if (md != null) m.cacheMerchant(md);
        }
    }

    List<Ledger.Message> readMessagePage(int offset, int limit) throws Exception {
        return readPaged("all:" + offset + ":" + limit, () -> db.parts().pagedFingerprints(limit, offset), offset, limit, false);
    }

    Ledger.Message readMessageByFingerprint(String fp) {
        if (fp == null || fp.isEmpty()) return null;
        synchronized (LOCK) {
            try {
                var parts = db.parts().readBatch(Collections.singletonList("sms:" + fp));
                if (parts == null || parts.isEmpty()) return null;
                var bos = new ByteArrayOutputStream();
                for (var p : parts) bos.write(p.payload);
                byte[] clear = WorkbenchDatabase.decodePayload(bos.toByteArray());
                var msgs = Archive.decodeRows(clear).messages();
                return msgs.isEmpty() ? null : msgs.get(0);
            } catch (Exception failure) {
                SafeLog.failure("WorkbenchStore-read-message", failure);
                return null;
            }
        }
    }

    List<Ledger.Message> readFinancialPage(int offset, int limit) throws Exception {
        return readPaged("fin:" + offset + ":" + limit, () -> db.parts().pagedFinancialFingerprints(limit, offset), offset, limit, true);
    }

    List<Ledger.Message> readCategoryPage(String category, long start, long end, int offset, int limit) throws Exception {
        String key = "cat:" + category + ":" + start + ":" + end + ":" + offset + ":" + limit;
        return readPaged(key, () -> db.parts().pagedCategoryFingerprints(category, start, end, limit, offset), offset, limit, true);
    }

    List<Ledger.Message> searchMessagesPage(String query, int offset, int limit) throws Exception {
        String pattern = "%" + query.trim() + "%";
        String key = "search:" + pattern + ":" + offset + ":" + limit;
        return readPaged(key, () -> db.parts().searchFingerprints(pattern, limit, offset), offset, limit, false);
    }

    private interface FingerprintQuery { List<String> run(); }

    private List<Ledger.Message> readPaged(String cacheKey, FingerprintQuery query, int offset, int limit, boolean financialOnly) throws Exception {
        if (offset < 0 || limit < 1 || limit > 500) throw new IllegalArgumentException("Invalid message page.");
        final long epoch;
        synchronized (PAGE_CACHE_LOCK) {
            var hit = pageCache.get(cacheKey);
            if (hit != null) return hit;
            epoch = pageCacheEpoch;
        }
        // Migration is allowed once; ordinary pages never sort the full archive or block on sync LOCK.
        if (!db.parts().exists("sms-index")) {
            synchronized (LOCK) {
                if (!db.parts().exists("sms-index")) readLocked();
            }
        }
        var fps = query.run();
        var immutable = fps.isEmpty()
            ? Collections.<Ledger.Message>emptyList()
            : Collections.unmodifiableList(decodeMessagesForFingerprints(fps));
        synchronized (PAGE_CACHE_LOCK) {
            if (epoch == pageCacheEpoch) pageCache.put(cacheKey, immutable);
        }
        return immutable;
    }

    List<Ledger.Message> readFinancialMessagesInRange(long startMs, long endMs) throws Exception {
        if (!db.parts().exists("sms-index")) {
            synchronized (LOCK) {
                if (!db.parts().exists("sms-index")) readLocked();
            }
        }
        var rows = db.spending().financialRangeOrdered(startMs, endMs);
        if (rows.isEmpty()) return Collections.emptyList();
        var fps = new ArrayList<String>(rows.size());
        for (var r : rows) fps.add(r.fingerprint);
        return decodeMessagesForFingerprints(fps);
    }

    Map<String, List<Ledger.Message>> readRecentAccountMessages(List<BankBalances.History> balances, int limitPerAccount) throws Exception {
        if (balances == null || balances.isEmpty() || limitPerAccount <= 0 || !db.parts().exists("sms-index")) {
            return Collections.emptyMap();
        }
        var fpsByLabel = new LinkedHashMap<String, List<String>>(balances.size());
        var uniqueFps = new LinkedHashSet<String>();
        for (var history : balances) {
            var latest = history.latest();
            String label = latest.bank() + " · •••• " + latest.account();
            if (fpsByLabel.containsKey(label)) continue;
            var fps = db.parts().recentAccountFingerprints(label, limitPerAccount);
            fpsByLabel.put(label, fps);
            uniqueFps.addAll(fps);
        }
        if (uniqueFps.isEmpty()) return Collections.emptyMap();
        var decoded = decodeMessagesForFingerprints(new ArrayList<>(uniqueFps));
        var byFp = new HashMap<String, Ledger.Message>(decoded.size() * 2 + 1);
        for (var msg : decoded) byFp.put(msg.fingerprint(), msg);
        var out = new HashMap<String, List<Ledger.Message>>(fpsByLabel.size() * 2 + 1);
        fpsByLabel.forEach((label, fps) -> {
            if (fps.isEmpty()) return;
            var list = new ArrayList<Ledger.Message>(fps.size());
            for (String fp : fps) {
                var msg = byFp.get(fp);
                if (msg != null) list.add(msg);
            }
            if (!list.isEmpty()) out.put(label, Collections.unmodifiableList(list));
        });
        return out;
    }

    private List<Ledger.Message> decodeMessagesForFingerprints(List<String> fps) throws Exception {
        if (fps == null || fps.isEmpty()) return Collections.emptyList();
        var result = new ArrayList<Ledger.Message>(fps.size());
        for (int offset = 0; offset < fps.size(); offset += 400) {
            var batch = fps.subList(offset, Math.min(fps.size(), offset + 400));
            var owners = new ArrayList<String>(batch.size());
            for (String fp : batch) owners.add("sms:" + fp);
            var parts = db.parts().readBatch(owners);
            var byOwner = new HashMap<String, ByteArrayOutputStream>(batch.size() * 2);
            for (var p : parts) {
                byOwner.computeIfAbsent(p.owner, k -> new ByteArrayOutputStream()).write(p.payload);
            }
            for (String fp : batch) {
                var bos = byOwner.get("sms:" + fp);
                if (bos == null) continue;
                byte[] clear = WorkbenchDatabase.decodePayload(bos.toByteArray());
                var msgs = Archive.decodeRows(clear).messages();
                if (!msgs.isEmpty()) result.add(msgs.get(0));
            }
        }
        return result;
    }

    private static List<Ledger.Message> decodeChunksCursor(android.database.Cursor cursor) throws Exception {
        var result = new ArrayList<Ledger.Message>();
        try (cursor) {
            boolean more = cursor.moveToFirst();
            while (more) {
                String owner = cursor.getString(0);
                var bytes = new ByteArrayOutputStream();
                do {
                    bytes.write(cursor.getBlob(1));
                    more = cursor.moveToNext();
                } while (more && owner.equals(cursor.getString(0)));
                byte[] clear = WorkbenchDatabase.decodePayload(bytes.toByteArray());
                var msgs = Archive.decodeRows(clear).messages();
                if (!msgs.isEmpty()) result.add(msgs.get(0));
            }
        }
        return result;
    }

    <T> T withSnapshot(java.util.concurrent.Callable<T> projection) throws Exception {
        synchronized (LOCK) { return projection.call(); }
    }

    Set<java.time.YearMonth> changedSummaryMonths() throws Exception {
        if (db.parts().exists("summary/all")) return null;
        var months = new HashSet<java.time.YearMonth>();
        if (db.parts().exists("summary/months")) {
            String raw = new String(db.get("summary/months"), java.nio.charset.StandardCharsets.UTF_8);
            for (String month : raw.split(",")) if (!month.isEmpty()) months.add(java.time.YearMonth.parse(month));
        }
        return months;
    }

    record FinanceState(WorkbenchData data, int messageCount) {}

    record WeeklyAllowanceState(WeeklyAllowance.Snapshot snapshot, long revision,
                                List<Ledger.Message> pending, boolean includesReceipt) {}

    WeeklyAllowanceState weeklyAllowance(List<Ledger.Message> receipts, Ledger.Message incoming,
                                          java.time.ZoneId zone, long nowMs) throws Exception {
        var today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        WorkbenchData data;
        long capturedRev;
        Map<String, PayeeRule> dbRules;
        Map<String, SpendingLedger.WorkbenchStoreFlowOverride> persistedFlows;
        Map<String, String> dict;
        boolean autoEnabled;
        Map<String, java.math.BigDecimal> precomputedTotals = null;
        synchronized (LOCK) {
            if (!db.parts().exists("sms-index")) readLocked();
            var journal = DailyLedger.decode(db.get("daily"));
            capturedRev = revision();
            if (WeeklyAllowance.amount(journal).signum() <= 0)
                return new WeeklyAllowanceState(WeeklyAllowance.from(journal, today, Collections.emptyMap()), capturedRev, List.of(), false);
            data = readFinanceState().data();
            capturedRev = revision();
            dbRules = PAYEE_RULE_CACHE.peekCopy();
            if (dbRules == null) dbRules = loadPayeeRulesLocked();
            persistedFlows = loadPersistedUserFlowsLocked();
            dict = dictionary();
            autoEnabled = autoCategorizeEnabled();
            var quickPending = WeeklyAllowance.pending(data.inbox(), receipts, zone, nowMs);
            if (incoming == null && quickPending.isEmpty()) {
                long first = WeeklyAllowance.start(today).atStartOfDay(zone).toInstant().toEpochMilli();
                precomputedTotals = spendCategoryTotalsBetween(first, nowMs + 1);
            }
        }
        var pending = WeeklyAllowance.pending(data.inbox(), receipts, zone, nowMs);
        if (precomputedTotals != null && pending.isEmpty()) {
            return new WeeklyAllowanceState(WeeklyAllowance.from(data.daily(), today, precomputedTotals), capturedRev, pending, false);
        }
        var messages = new ArrayList<>(data.inbox().messages());
        messages.addAll(pending);
        var spending = SpendingLedger.build(messages, data.daily(), data.adjustments(), dbRules,
            persistedFlows, dict, autoEnabled, zone, nowMs);
        var snapshot = WeeklyAllowance.from(data.daily(), spending, zone, nowMs);
        var row = incoming == null ? null : spending.rowFor(incoming.fingerprint());
        long first = snapshot.start().atStartOfDay(zone).toInstant().toEpochMilli();
        boolean included = row != null && row.countsAsSpend(nowMs) && incoming.date >= first && incoming.date <= nowMs
            && WeeklyAllowance.included(data.daily(), row.categoryPaise().entrySet().stream().collect(
                java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> CategorySplit.rupees(e.getValue())))).signum() > 0;
        return new WeeklyAllowanceState(snapshot, capturedRev, pending, included);
    }

    FinanceState readFinanceState() throws Exception {
        DailyLedger journal;
        int count;
        long snapRev;
        synchronized (LOCK) {
            TeachingRuleStore.load(db);
            if (cachedFinanceState != null && cachedFinanceRevision == revision()
                    && !parsedIndexNeedsRebuild(cachedFinanceState.data().daily(), cachedFinanceState.data().adjustments(), cachedFinanceState.messageCount()))
                return cachedFinanceState;
            if (!db.parts().exists("sms-index")) readLocked();
            journal = DailyLedger.decode(db.get("daily"));
            int expected;
            try (var index = new DataInputStream(new ByteArrayInputStream(db.get("sms-index")))) { expected = index.readInt(); }
            if (db.parts().transactionCount() != expected) {
                var full = readLocked();
                rebuildParsedIndex(full.inbox().messages(), full.daily(), full.adjustments(), java.time.ZoneId.systemDefault());
            }
            count = db.parts().transactionCount();
            snapRev = revision();
        }
        var rows = decodeChunksCursor(db.parts().financialSmsChunks());
        var snapshot = new WorkbenchData(new Archive.State(rows, readDeletedOnly()), readTrips(), journal);
        synchronized (LOCK) {
            if (snapRev != revision()) return readFinanceState();
            if (parsedIndexNeedsRebuild(journal, snapshot.adjustments(), count)) {
                var full = readLocked();
                rebuildParsedIndex(full.inbox().messages(), full.daily(), full.adjustments(), java.time.ZoneId.systemDefault());
                return readFinanceState();
            }
            cachedFinanceState = new FinanceState(snapshot, count);
            cachedFinanceRevision = snapRev;
            return cachedFinanceState;
        }
    }

    record BalanceCardSource(long revision, List<Ledger.Message> financialMessages,
                             DailyLedger daily, FinanceAdjustments adjustments) {}

    /**
     * Lock-free indexed Accounts/Balances projection: reads cleartext SQLite metadata and batch-decrypts
     * only the small subset of messages needed for notices, recent card charges, daily reports, and
     * post-snapshot bank movements. Returns null when index is absent or parser-stale.
     */
    HomeSummaryController.BalanceCardProjection readFastBalanceCardProjection(java.time.ZoneId zone) throws Exception {
        FinanceState mem = cachedFinanceState;
        long rev = revision();
        if (mem != null && cachedFinanceRevision == rev) {
            var data = mem.data();
            var rows = data.inbox().messages();
            var journal = data.daily();
            var adjusted = data.adjustments();
            return new HomeSummaryController.BalanceCardProjection(
                rev, journal, adjusted,
                BankBalances.history(rows, zone, journal),
                CardAccounts.index(rows, zone, adjusted, journal));
        }
        if (!db.parts().exists("sms-index") || db.parts().transactionCount() == 0
                || db.parts().hasStaleFinancialParser(ParsedSmsIndex.PARSER_VERSION)) {
            return null;
        }
        long t0 = System.nanoTime();
        long snapRev = revision();
        var journal = DailyLedger.decode(db.get("daily"));
        var deleted = readDeletedOnly();
        var trips = db.parts().exists("order") ? readTrips() : Collections.<Trip>emptyList();
        var payeeRules = PayeeRule.fromDaily(journal);

        var bankMetas = db.parts().balanceSnapshotMetas();
        var cardMetas = db.parts().cardTransactionMetas();

        var bankDecodeFps = new LinkedHashSet<String>();
        var cardDecodeFps = new LinkedHashSet<String>();
        var adjDecodeFps = new LinkedHashSet<String>();

        collectAdjustmentFingerprints(journal, trips, adjDecodeFps);
        var bankSeeds = collectBankSelection(bankMetas, deleted, journal, bankDecodeFps);
        var cardGroups = groupCardMetas(cardMetas, deleted);
        collectCardRound1Selection(cardGroups, cardDecodeFps);

        var allFps = new LinkedHashSet<String>(bankDecodeFps.size() + cardDecodeFps.size() + adjDecodeFps.size());
        allFps.addAll(bankDecodeFps);
        allFps.addAll(cardDecodeFps);
        allFps.addAll(adjDecodeFps);

        var decodedByFp = decodeFingerprintsMap(allFps);
        var cardDecoded = collectMessagesFor(cardDecodeFps, decodedByFp);
        var adjList = collectMessagesFor(allFps, decodedByFp);
        FinanceAdjustments adjusted = buildAdjustments(adjList, deleted, trips, journal);

        var initialCards = CardAccounts.indexIndexed(Collections.emptyList(), cardDecoded, zone, adjusted, journal);
        var round2Fps = collectCardRound2Selection(cardGroups, initialCards, cardDecodeFps);
        if (!round2Fps.isEmpty()) {
            var extraDecoded = decodeFingerprintsMap(round2Fps);
            decodedByFp.putAll(extraDecoded);
            cardDecodeFps.addAll(round2Fps);
            cardDecoded = collectMessagesFor(cardDecodeFps, decodedByFp);
            adjList = collectMessagesFor(decodedByFp.keySet(), decodedByFp);
            adjusted = buildAdjustments(adjList, deleted, trips, journal);
        }

        var bankDecoded = collectMessagesFor(bankDecodeFps, decodedByFp);
        var olderCardDebits = buildOlderCardDebits(cardGroups, decodedByFp, journal, payeeRules);
        var balances = BankBalances.historyIndexed(bankSeeds, bankDecoded, zone, journal);
        var cards = CardAccounts.indexIndexed(olderCardDebits, cardDecoded, zone, adjusted, journal);

        long t1 = System.nanoTime();
        android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
            "balance_card_indexed bank_meta=%d card_meta=%d decoded_blobs=%d total_ms=%.1f",
            bankMetas.size(), cardMetas.size(), decodedByFp.size(), (t1 - t0) / 1e6));
        if (snapRev != revision()) return null;
        return new HomeSummaryController.BalanceCardProjection(snapRev, journal, adjusted, balances, cards);
    }

    private List<BankBalances.IndexedSnapshot> collectBankSelection(
            List<WorkbenchDatabase.BalanceSnapshotMeta> bankMetas,
            Set<String> deleted,
            DailyLedger journal,
            Set<String> bankDecodeFps
    ) {
        if (bankMetas.isEmpty()) return Collections.emptyList();
        var seeds = new ArrayList<BankBalances.IndexedSnapshot>(bankMetas.size());
        var perAcctMaxTs = new HashMap<String, Long>();
        var perLabelMaxTs = new HashMap<String, Long>();
        var perBankMinLatest = new HashMap<String, Long>();
        var snapshotBanks = new HashSet<String>();
        long overallMinLatest = Long.MAX_VALUE;
        for (var m : bankMetas) {
            if (deleted.contains(m.fingerprint) || m.bank == null) continue;
            String suffix = suffixFromAccountLabel(m.accountLabel);
            seeds.add(new BankBalances.IndexedSnapshot(
                m.fingerprint, m.bank, suffix, CategorySplit.rupees(m.balancePaise), m.timestamp, m.balanceDailyReport));
            snapshotBanks.add(m.bank);
            String key = m.bank + "|" + suffix;
            perAcctMaxTs.merge(key, m.timestamp, Math::max);
            if (m.accountLabel != null && !m.accountLabel.isEmpty()) {
                perLabelMaxTs.merge(m.accountLabel, m.timestamp, Math::max);
            }
        }
        if (seeds.isEmpty()) return Collections.emptyList();
        for (var entry : perAcctMaxTs.entrySet()) {
            long ts = entry.getValue();
            if (ts < overallMinLatest) overallMinLatest = ts;
            int sep = entry.getKey().indexOf('|');
            if (sep > 0) perBankMinLatest.merge(entry.getKey().substring(0, sep), ts, Math::min);
        }
        boolean decodeAllSnapshots = seeds.size() <= 250;
        for (var s : seeds) {
            long maxTs = perAcctMaxTs.getOrDefault(s.bank() + "|" + s.suffix(), 0L);
            if (decodeAllSnapshots || s.dailyReport() || s.received() >= Math.max(0L, maxTs - 2L * 86_400_000L)) {
                bankDecodeFps.add(s.fingerprint());
            }
        }
        long minSinceMs = overallMinLatest == Long.MAX_VALUE ? 0L : Math.max(0L, overallMinLatest - 3L * 86_400_000L);
        boolean hasCardPayLink = false;
        for (String key : journal.keys()) {
            if (key.startsWith("cardpayacct:")) { hasCardPayLink = true; break; }
        }
        for (var mv : db.parts().bankMovementMetasSince(minSinceMs)) {
            if (deleted.contains(mv.fingerprint) || mv.bank == null || !snapshotBanks.contains(mv.bank)) continue;
            if (mv.accountLabel != null && !mv.accountLabel.isEmpty()) {
                Long labelMax = perLabelMaxTs.get(mv.accountLabel);
                if (labelMax != null && mv.timestamp >= Math.max(0L, labelMax - 3L * 86_400_000L)) {
                    bankDecodeFps.add(mv.fingerprint);
                }
            } else {
                long bankSince = Math.max(0L, perBankMinLatest.getOrDefault(mv.bank, Long.MAX_VALUE) - 3L * 86_400_000L);
                boolean relevantTransfer = hasCardPayLink && "TRANSFER".equals(mv.direction) && mv.timestamp >= minSinceMs;
                if ((!mv.creditCard && mv.timestamp >= bankSince) || relevantTransfer) {
                    bankDecodeFps.add(mv.fingerprint);
                }
            }
        }
        return seeds;
    }

    private static Map<CardAccounts.Id, List<WorkbenchDatabase.CardTxMeta>> groupCardMetas(
            List<WorkbenchDatabase.CardTxMeta> cardMetas,
            Set<String> deleted
    ) {
        var byCard = new LinkedHashMap<CardAccounts.Id, List<WorkbenchDatabase.CardTxMeta>>();
        for (var m : cardMetas) {
            if (deleted.contains(m.fingerprint) || m.bank == null) continue;
            String suffix = m.accountSuffix == null ? "" : m.accountSuffix;
            byCard.computeIfAbsent(new CardAccounts.Id(m.bank, suffix), ignored -> new ArrayList<>()).add(m);
        }
        return byCard;
    }

    private static void collectCardRound1Selection(
            Map<CardAccounts.Id, List<WorkbenchDatabase.CardTxMeta>> byCard,
            Set<String> cardDecodeFps
    ) {
        for (var list : byCard.values()) {
            int debits = 0;
            int bills = 0;
            for (var m : list) {
                if ("TRANSFER".equals(m.direction) || "REFUND".equals(m.direction)) {
                    cardDecodeFps.add(m.fingerprint);
                } else if ("DEBIT".equals(m.direction)) {
                    if (debits < 20) {
                        cardDecodeFps.add(m.fingerprint);
                        debits++;
                    }
                } else if (bills < 10) {
                    cardDecodeFps.add(m.fingerprint);
                    bills++;
                }
            }
        }
    }

    private static Set<String> collectCardRound2Selection(
            Map<CardAccounts.Id, List<WorkbenchDatabase.CardTxMeta>> byCard,
            List<CardAccounts.Account> round1Accounts,
            Set<String> alreadySelected
    ) {
        var byId = new HashMap<CardAccounts.Id, CardAccounts.Account>(round1Accounts.size());
        for (var acc : round1Accounts) byId.put(acc.id(), acc);
        var round2 = new LinkedHashSet<String>();
        for (var entry : byCard.entrySet()) {
            var acc = byId.get(entry.getKey());
            var list = entry.getValue();
            boolean needMoreRecent = acc == null || acc.recent().size() < 10;
            boolean needStatement = acc == null || (acc.statement() == null && acc.available() == null && acc.outstanding() == null);
            long minEventTs = 0L;
            boolean needCycleEvents = false;
            if (acc != null && acc.statement() != null) {
                long stmtDate = acc.statement().source().date;
                long floorTs = stmtDate - 35L * 86_400_000L;
                if (acc.available() == null || acc.available().source().date < floorTs) {
                    needCycleEvents = true;
                    minEventTs = floorTs;
                }
            }
            int addedDebits = 0;
            int addedBills = 0;
            for (var m : list) {
                if (alreadySelected.contains(m.fingerprint)) continue;
                if ("DEBIT".equals(m.direction)) {
                    if ((needMoreRecent && addedDebits < 30)
                            || (needCycleEvents && m.timestamp >= minEventTs && addedDebits < 80)) {
                        round2.add(m.fingerprint);
                        addedDebits++;
                    }
                } else if (!"TRANSFER".equals(m.direction) && !"REFUND".equals(m.direction)) {
                    if (needStatement && addedBills < 20) {
                        round2.add(m.fingerprint);
                        addedBills++;
                    }
                }
            }
        }
        return round2;
    }

    private static List<CardAccounts.IndexedCardDebit> buildOlderCardDebits(
            Map<CardAccounts.Id, List<WorkbenchDatabase.CardTxMeta>> byCard,
            Map<String, Ledger.Message> decodedByFp,
            DailyLedger journal,
            Map<String, PayeeRule> payeeRules
    ) {
        var older = new ArrayList<CardAccounts.IndexedCardDebit>();
        for (var entry : byCard.entrySet()) {
            var id = entry.getKey();
            for (var m : entry.getValue()) {
                if (!"DEBIT".equals(m.direction) || decodedByFp.containsKey(m.fingerprint)) continue;
                boolean counts = countsAsSpendFromIndex(m, journal, payeeRules);
                older.add(new CardAccounts.IndexedCardDebit(
                    m.fingerprint, m.timestamp, CategorySplit.rupees(m.amount), id, m.creditCard, counts));
            }
        }
        return older;
    }

    private static boolean countsAsSpendFromIndex(
            WorkbenchDatabase.CardTxMeta m,
            DailyLedger journal,
            Map<String, PayeeRule> payeeRules
    ) {
        if (journal != null) {
            String explicitFlow = journal.get("flow:" + m.fingerprint);
            String explicitSrc = journal.get("flowsrc:" + m.fingerprint);
            if (!explicitFlow.isEmpty() && FlowTypeSource.USER.name().equals(explicitSrc)) {
                FlowType parsed = FlowType.fromStored(explicitFlow, null);
                if (parsed != null) return parsed.countsAsSpend();
            }
            if (Ledger.EXCLUDED.equals(journal.get("category:" + m.fingerprint))) return false;
            if (!journal.get("flowpair:" + m.fingerprint).isEmpty()) return false;
            if (payeeRules != null && !payeeRules.isEmpty() && m.merchant != null && !m.merchant.isEmpty()) {
                PayeeRule rule = payeeRules.get(PayeeRule.normalizeKey(m.merchant));
                if (rule != null && rule.flowType() != FlowType.NOT_ME) {
                    return rule.flowType().countsAsSpend();
                }
            }
        }
        return FlowType.SPEND.name().equals(m.flowType);
    }

    private static void collectAdjustmentFingerprints(DailyLedger journal, List<Trip> trips, Set<String> out) {
        if (journal != null) {
            for (String key : journal.confirmedReviews()) {
                String[] ids = key.split(":");
                if (ids.length == 4) {
                    if (!ids[2].isEmpty()) out.add(ids[2]);
                    if (!ids[3].isEmpty()) out.add(ids[3]);
                }
            }
        }
        if (trips != null) {
            for (var trip : trips) {
                var rec = trip.reconciliation();
                rec.duplicates().forEach((dup, primary) -> {
                    if (dup != null && !dup.isEmpty()) out.add(dup);
                    if (primary != null && !primary.isEmpty()) out.add(primary);
                });
                rec.refunds().values().forEach(refund -> {
                    if (refund.purchase() != null && !refund.purchase().isEmpty()) out.add(refund.purchase());
                });
            }
        }
    }

    private static FinanceAdjustments buildAdjustments(
            List<Ledger.Message> messages,
            Set<String> deleted,
            List<Trip> trips,
            DailyLedger journal
    ) {
        try {
            return new WorkbenchData(new Archive.State(messages, deleted), trips, journal).adjustments();
        } catch (IllegalArgumentException invalid) {
            SafeLog.failure("WorkbenchStore-fast-adjustments", invalid);
            return FinanceAdjustments.EMPTY;
        }
    }

    private Map<String, Ledger.Message> decodeFingerprintsMap(Collection<String> fingerprints) throws Exception {
        if (fingerprints == null || fingerprints.isEmpty()) return new LinkedHashMap<>();
        var owners = new ArrayList<String>(fingerprints.size());
        for (String fp : fingerprints) {
            if (fp != null && !fp.isEmpty()) owners.add("sms:" + fp);
        }
        var out = new LinkedHashMap<String, Ledger.Message>(owners.size());
        final int batchSize = 200;
        for (int i = 0; i < owners.size(); i += batchSize) {
            var chunk = owners.subList(i, Math.min(owners.size(), i + batchSize));
            var parts = db.parts().readBatch(chunk);
            int idx = 0;
            while (idx < parts.size()) {
                String owner = parts.get(idx).owner;
                var bytes = new ByteArrayOutputStream();
                while (idx < parts.size() && owner.equals(parts.get(idx).owner)) {
                    bytes.write(parts.get(idx).payload);
                    idx++;
                }
                byte[] clear = WorkbenchDatabase.decodePayload(bytes.toByteArray());
                var msgs = Archive.decodeRows(clear).messages();
                if (!msgs.isEmpty()) {
                    Ledger.Message msg = msgs.get(0);
                    out.put(msg.fingerprint(), msg);
                }
            }
        }
        return out;
    }

    private static List<Ledger.Message> collectMessagesFor(Collection<String> fps, Map<String, Ledger.Message> byFp) {
        var list = new ArrayList<Ledger.Message>(fps.size());
        for (String fp : fps) {
            Ledger.Message m = byFp.get(fp);
            if (m != null) list.add(m);
        }
        return list;
    }

    private static String suffixFromAccountLabel(String accountLabel) {
        if (accountLabel == null) return "";
        int marker = accountLabel.lastIndexOf(" •••• ");
        return marker >= 0 ? accountLabel.substring(marker + " •••• ".length()) : "";
    }

    /** Lock-free WAL financial slice for fast Accounts cold fallback without waiting on summary LOCK. */
    BalanceCardSource readBalanceCardSource() throws Exception {
        FinanceState mem = cachedFinanceState;
        long rev = revision();
        if (mem != null && cachedFinanceRevision == rev) {
            return new BalanceCardSource(rev, mem.data().inbox().messages(), mem.data().daily(), mem.data().adjustments());
        }
        if (!db.parts().exists("sms-index")) {
            var state = readFinanceState().data();
            return new BalanceCardSource(revision(), state.inbox().messages(), state.daily(), state.adjustments());
        }
        long snapRev = revision();
        var journal = DailyLedger.decode(db.get("daily"));
        var deleted = readDeletedOnly();
        List<Ledger.Message> rows;
        if (db.parts().transactionCount() > 0) {
            long earliestLatest = db.parts().earliestLatestBankBalanceMs();
            long sinceMs = earliestLatest > 0 ? Math.max(0L, earliestLatest - 3L * 86_400_000L) : 0L;
            rows = decodeChunksCursor(db.parts().balanceCardSmsChunks(sinceMs));
        } else {
            rows = decodeChunksCursor(db.parts().financialSmsChunks());
        }
        var trips = db.parts().exists("order") ? readTrips() : Collections.<Trip>emptyList();
        var snapshot = new WorkbenchData(new Archive.State(rows, deleted), trips, journal);
        return new BalanceCardSource(snapRev, rows, journal, snapshot.adjustments());
    }

    HomeActionSummary readHomeActions(long revision) {
        try {
            var actions = HomeActionSummary.decode(db.get("home/actions"));
            return actions.revision() == revision ? actions : HomeActionSummary.EMPTY;
        } catch (Exception unavailable) { return HomeActionSummary.EMPTY; }
    }

    void saveHomeActions(HomeActionSummary actions) throws Exception {
        synchronized (LOCK) {
            if (actions.revision() != generation) return;
            var encoded = actions.encode();
            db.runInTransaction(() -> db.put("home/actions", encoded));
        }
    }

    boolean summaryNeedsRefresh() { return db.parts().exists("summary/dirty"); }

    HomeSummaryCodec.Summary readHomeSummary() {
        try {
            var row = db.parts().homeSummary();
            if (row == null) return null;
            if (row.schemaVersion != HomeSummaryCodec.SCHEMA_VERSION || row.payload.length == 0) {
                db.parts().clearHomeSummary();
                return null;
            }
            if (HomeSummaryCodec.crc32(row.payload) != row.checksum) {
                db.parts().clearHomeSummary();
                return null;
            }
            return HomeSummaryCodec.decode(row.payload);
        } catch (Exception corrupted) {
            try { db.parts().clearHomeSummary(); } catch (Exception failure) { SafeLog.failure("WorkbenchStore-site-767", failure);}
            return null;
        }
    }

    void saveHomeSummary(HomeSummaryCodec.Summary summary) {
        try {
            byte[] payload = HomeSummaryCodec.encode(summary);
            var row = new WorkbenchDatabase.HomeSummaryRow();
            row.id = 1;
            row.schemaVersion = summary.schemaVersion();
            row.dataRevision = summary.dataRevision();
            row.inboxRevision = summary.inboxRevision();
            row.parserVersion = summary.parserVersion();
            row.rulesVersion = summary.rulesVersion();
            row.computedAt = summary.computedAt();
            row.checksum = HomeSummaryCodec.crc32(payload);
            row.payload = payload;
            synchronized (LOCK) {
                if (summary.dataRevision() != generation || summary.inboxRevision() != inboxGeneration) return;
                db.runInTransaction(() -> {
                    db.parts().saveHomeSummary(row);
                    db.parts().remove("summary/dirty");
                    db.parts().remove("summary/months");
                    db.parts().remove("summary/all");
                });
            }
        } catch (Exception failure) { SafeLog.failure("WorkbenchStore-site-794", failure);
            // Summary write failure is non-fatal; cold start falls back to full read.
        }
    }

    HomeSummaryCodec.Summary computeHomeSummary(
        int messageCount,
        int autoCategorizedCount,
        DailyLedger daily,
        FinanceAdjustments adjusted,
        java.time.ZoneId zone,
        java.util.Map<java.time.YearMonth, java.util.Map<String, java.math.BigDecimal>> totals,
        java.util.Map<java.time.YearMonth, MonthAnalytics> analytics,
        java.util.List<BankBalances.History> balances,
        java.util.List<CardAccounts.Account> cards,
        PaydayPlan.Today plan
    ) {
        int rulesVer = ParsedSmsIndex.rulesVersion(daily, adjusted, autoCategorizeEnabled());
        return new HomeSummaryCodec.Summary(
            HomeSummaryCodec.SCHEMA_VERSION,
            generation,
            inboxGeneration,
            ParsedSmsIndex.PARSER_VERSION,
            rulesVer,
            System.currentTimeMillis(),
            java.time.LocalDate.now(zone),
            messageCount,
            autoCategorizedCount,
            daily,
            adjusted,
            totals,
            analytics,
            balances,
            cards,
            plan
        );
    }

    private WorkbenchData readLocked() throws Exception {
        TeachingRuleStore.load(db);
        if (cached != null) return cached;
        if (!db.parts().exists("order")) {
            var legacy = readLegacy();
            db.runInTransaction(() -> {
                writeSections(null, legacy);
                var recovered = readDatabase();
                if (!equivalent(legacy, recovered))
                    throw new IOException("Database migration verification failed.");
                return recovered;
            });
        }
        return cached = readDatabase();
    }

    private WorkbenchData readLegacy() throws Exception {
        byte[] payload = readOptional(inbox);
        if (payload != null && DeviceSecrets.encrypted(payload)) payload = DeviceSecrets.decrypt(DeviceSecrets.INBOX_KEY, payload);
        var old = payload == null ? new WorkbenchData(new Archive.State(Collections.emptyList(), Collections.emptySet()),
            Collections.emptyList()) : WorkbenchData.decode(payload);
        if (payload != null && WorkbenchData.combined(payload)) return old;
        byte[] tripBytes = readOptional(legacyTrips);
        var trips = tripBytes == null ? Collections.<Trip>emptyList() : TripBook.decode(DeviceSecrets.decrypt("workbench-trips-v1", tripBytes));
        return new WorkbenchData(old.inbox(), trips);
    }

    private static byte[] readOptional(AtomicFile file) throws IOException {
        try (var input = file.openRead()) { return Archive.readBounded(input); }
        catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) throw missing;
            return null;
        }
    }

    WorkbenchData appendStatement(List<Ledger.Message> entries) throws Exception {
        synchronized (LOCK) {
            var previous=readLocked();
            var refs=new java.util.HashSet<String>();
            for(var m:previous.inbox().messages()) if(m.type==StatementCsv.TYPE && m.transaction()!=null)
                refs.add(m.body.split("\n",-1)[3]);
            var fresh=new ArrayList<Ledger.Message>();
            for(var m:entries) if(refs.add(m.body.split("\n",-1)[3])) fresh.add(m);
            var combined=Archive.merge(previous.inbox(),new Archive.State(fresh,Collections.emptySet()));
            return write(previous,new WorkbenchData(combined,previous.trips(),previous.daily()));
        }
    }

    private Set<String> readDeletedOnly() {
        try {
            if (cached != null) return cached.inbox().deleted();
            if (db.parts().exists("sms-deleted")) {
                return Archive.decodeState(db.get("sms-deleted")).deleted();
            }
        } catch (Exception failure) { SafeLog.failure("WorkbenchStore-site-885", failure);}
        return Collections.emptySet();
    }

    WorkbenchData syncNewSms() throws Exception { return syncNewSms(null); }

    WorkbenchData syncNewSms(PhoneInbox.Progress progress) throws Exception {
        if (!PhoneSmsConsent.canRead(context)) return cached;
        final boolean isUiSync = progress != null;
        if (isUiSync) activeUiSyncProgress = progress;
        try {
            synchronized (SMS_SYNC_LOCK) {
                if (!PhoneSmsConsent.canRead(context)) return cached;
                long last;
                Set<String> deleted;
                synchronized (LOCK) {
                    var prefs = context.getSharedPreferences("phone_sms", Context.MODE_PRIVATE);
                    // Commit Room first; a crash before clearing prefs safely repeats migration.
                    if (!db.parts().exists("sync/provider-id") && prefs.contains("last_provider_id")) {
                        long legacy = prefs.getLong("last_provider_id", -1);
                        db.runInTransaction(() -> { saveProviderId(legacy); return null; });
                    }
                    last = db.parts().exists("sync/provider-id")
                        ? new DataInputStream(new ByteArrayInputStream(db.get("sync/provider-id"))).readLong()
                        : -1L;
                    if (prefs.contains("last_provider_id") && !prefs.edit().remove("last_provider_id").commit())
                        throw new IOException("Could not finish checkpoint migration.");
                    deleted = cached != null ? cached.inbox().deleted() : readDeletedOnly();
                }
                long[] highest = {last};
                PhoneInbox.Progress effectiveProgress = new PhoneInbox.Progress() {
                    @Override public void onProgress(int processed, int total, List<Ledger.Message> snapshot) {
                        if (progress != null) {
                            progress.onProgress(processed, total, snapshot);
                        } else {
                            var ui = activeUiSyncProgress;
                            if (ui != null) ui.onProgress(processed, total, snapshot);
                        }
                    }
                    @Override public boolean isPaused() {
                        if (progress != null) return progress.isPaused();
                        var ui = activeUiSyncProgress;
                        return ui != null && ui.isPaused();
                    }
                    @Override public void onStage(String stage) {
                        if (progress != null) {
                            progress.onStage(stage);
                        } else {
                            var ui = activeUiSyncProgress;
                            if (ui != null) ui.onStage(stage);
                        }
                    }
                };
                var latest = PhoneInbox.read(context.getContentResolver(), Integer.MAX_VALUE, deleted, last, highest, effectiveProgress);
                if (highest[0] == last) return cached;
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("SMS sync stopped.");
                effectiveProgress.onStage("Saving Bank Alerts");
                synchronized (LOCK) {
                    // Cancellation may arrive in the stage callback or while waiting for LOCK.
                    checkSyncInterrupted();
                    long currentLast = db.parts().exists("sync/provider-id")
                        ? new DataInputStream(new ByteArrayInputStream(db.get("sync/provider-id"))).readLong()
                        : -1L;
                    long nextHighest = Math.max(currentLast, highest[0]);
                    if (latest.isEmpty()) {
                        db.runInTransaction(() -> { saveProviderId(nextHighest); return null; });
                        return cached;
                    }
                    var old = readLocked();
                    var state = Archive.merge(old.inbox(), new Archive.State(latest, Collections.emptySet()));
                    if (state.messages().size() == old.inbox().messages().size()) {
                        db.runInTransaction(() -> { saveProviderId(nextHighest); return old; });
                        return old;
                    }
                    return write(old, new WorkbenchData(state, old.trips(), old.daily()), nextHighest, BuildConfig.FINANCE_ONLY, effectiveProgress);
                }
            }
        } finally {
            if (isUiSync && activeUiSyncProgress == progress) activeUiSyncProgress = null;
        }
    }

    WorkbenchData mergeIncoming(List<Ledger.Message> incoming) throws Exception {
        synchronized (LOCK) {
            var old = readLocked();
            var state = Archive.merge(old.inbox(),new Archive.State(incoming,Collections.emptySet()));
            if (state.messages().size() == old.inbox().messages().size()) return old;
            return write(old,new WorkbenchData(state,old.trips(),old.daily()));
        }
    }

    WorkbenchData addManualCashExpense(long amountPaise, String category, String note, java.time.ZoneId zone) throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            long now = System.currentTimeMillis();
            var entry = ManualCash.createMessage(amountPaise, category, note, now);
            String fp = entry.fingerprint();
            String cleanCat = ManualCash.category(entry);
            String cleanNote = ManualCash.note(entry);
            var combined = Archive.merge(previous.inbox(), new Archive.State(Collections.singletonList(entry), Collections.emptySet()));
            var nextDaily = previous.daily()
                .with("flow:" + fp, FlowType.SPEND.name())
                .with("flowsrc:" + fp, FlowTypeSource.USER.name())
                .with("category:" + fp, cleanCat);
            if (!cleanNote.isEmpty()) nextDaily = nextDaily.with("note:" + fp, cleanNote);
            return write(previous, new WorkbenchData(combined, previous.trips(), nextDaily));
        }
    }

    WorkbenchData deleteManualEntry(String fingerprint) throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            var kept = new ArrayList<Ledger.Message>(previous.inbox().messages().size());
            boolean removed = false;
            for (var m : previous.inbox().messages()) {
                if (ManualCash.isManual(m) && fingerprint.equals(m.fingerprint())) {
                    removed = true;
                } else {
                    kept.add(m);
                }
            }
            if (!removed) return previous;
            var nextState = new Archive.State(kept, previous.inbox().deleted());
            return write(previous, new WorkbenchData(nextState, previous.trips(), previous.daily().withMessageDetailsFor(kept)));
        }
    }

    WorkbenchData putInbox(Archive.State state) throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            return write(previous, new WorkbenchData(state, previous.trips(), previous.daily()));
        }
    }

    WorkbenchData putTrip(Trip trip, List<Ledger.Message> discovered) throws Exception {
        synchronized (LOCK) {
            tripHadCurrentSnapshot = savedGeneration == generation;
            var previous = tripHadCurrentSnapshot ? savedTripData : readLocked();
            var trips = new ArrayList<>(previous.trips());
            int index = -1;
            for (int i = 0; i < trips.size(); i++) if (trips.get(i).id().equals(trip.id())) { index = i; break; }
            if (index < 0) trips.add(0, trip);
            else trips.set(index, trip);

            var referenced = new HashSet<>(trip.choices().keySet());
            var links = trip.reconciliation();
            referenced.addAll(links.duplicates().keySet());
            referenced.addAll(links.duplicates().values());
            referenced.addAll(links.refunds().keySet());
            links.refunds().values().forEach(refund -> referenced.add(refund.purchase()));
            links.payments().values().forEach(payment -> { if (payment.sms() != null) referenced.add(payment.sms()); });
            referenced.addAll(trip.extras().receipts().keySet());
            referenced.addAll(trip.extras().equal());
            referenced.addAll(trip.extras().categories().keySet());
            var state = previous.inbox();
            if (!referenced.isEmpty()) {
                var selected = new ArrayList<Ledger.Message>();
                if (indexedSource != discovered) {
                    indexedMessages = new HashMap<>();
                    for (var message : discovered) indexedMessages.put(message.fingerprint(), message);
                    indexedSource = discovered;
                }
                if (indexedState != state) {
                    archivedObjects = new HashSet<>(state.messages());
                    indexedState = state;
                }
                for (String id : referenced) {
                    var message = indexedMessages.get(id);
                    if (message != null && !archivedObjects.contains(message) && !state.deleted().contains(id))
                        selected.add(message);
                }
                if (!selected.isEmpty()) {
                    var merged = Archive.merge(state, new Archive.State(selected, Collections.emptySet()));
                    if (!merged.messages().equals(state.messages())) state = merged;
                }
            }
            savedTripData = write(previous, new WorkbenchData(state, trips, previous.daily()));
            savedGeneration = generation;
            return savedTripData;
        }
    }

    WorkbenchData teachFuture(Ledger.Message sample,FinanceSms.Kind kind) throws Exception {return teachFuture(sample,kind,0);}
    WorkbenchData teachFuture(Ledger.Message sample,FinanceSms.Kind kind,long observedAfter) throws Exception {
        synchronized(LOCK){var previous=readLocked();long after=Math.max(System.currentTimeMillis(),observedAfter);for(var m:previous.inbox().messages())after=Math.max(after,m.date);var rule=TeachingRules.create(sample,kind,after);if(TeachingRules.from(previous.daily()).size()>=200)throw new IllegalArgumentException("Rule limit");return write(previous,new WorkbenchData(previous.inbox(),previous.trips(),previous.daily().with("teach-rule:"+rule.id(),TeachingRules.encode(rule))));}
    }

    WorkbenchData putDaily(java.util.function.UnaryOperator<DailyLedger> update) throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            return write(previous, new WorkbenchData(previous.inbox(), previous.trips(), update.apply(previous.daily())));
        }
    }

    DailyLedger putDailyOnly(java.util.function.UnaryOperator<DailyLedger> update) throws Exception {
        synchronized (LOCK) {
            byte[] raw = db.get("daily");
            DailyLedger current = raw == null ? DailyLedger.EMPTY : DailyLedger.decode(raw);
            DailyLedger next = update.apply(current);
            var priorFinance = cachedFinanceRevision == revision() ? cachedFinanceState : null;
            db.runInTransaction(() -> {
                db.put("daily", next.encode());
                TeachingRuleStore.persist(db,next);
                db.put("summary/dirty", new byte[]{1});
                db.put("summary/all", new byte[]{1});
                syncPayeeRulesToRoomLocked(next, loadPayeeRulesLocked());
                return next;
            });
            TeachingRules.install(TeachingRules.from(next));
            if (cached != null) {
                cached = new WorkbenchData(cached.inbox(), cached.trips(), next);
                var adjusted = cached.adjustments();
                if (parsedIndexNeedsRebuild(next, adjusted, cached.inbox().messages().size()))
                    rebuildParsedIndex(cached.inbox().messages(), next, adjusted, java.time.ZoneId.systemDefault());
            }
            DirtyDelta dailyDelta = deltaForDailyDiff(current, next, java.time.ZoneId.systemDefault());
            bumpRevisions(false, dailyDelta);
            CommitmentsRepository.invalidateMemory();
            if (priorFinance != null) {
                var previous = priorFinance.data();
                cachedFinanceState = new FinanceState(new WorkbenchData(previous.inbox(), previous.trips(), next), priorFinance.messageCount());
                cachedFinanceRevision = revision();
            }
            return next;
        }
    }

    WorkbenchData readForBackup() throws Exception {
        var paused = WaitListStore.read(context); // Complete legacy migration before snapshotting the backup.
        synchronized (LOCK) {
            var data = readLocked();
            var journal = data.daily().with("aux:pause-version", "1");
            for (String key : journal.keys()) if (key.startsWith("aux:pause:")) journal = journal.with(key, "");
            journal = journal.with("aux:pause-baseline", Long.toString(context.getSharedPreferences("wait_list", Context.MODE_PRIVATE).getLong("legacy_skipped_baseline",0)));
            for (var row : paused) journal = journal.with("aux:pause:" + row.id(),
                PauseItemBackup.encode(new PauseItemBackup.Item(row.id(), row.name(), row.amountPaise(), row.createdAt(), row.remindAt(), row.status())));
            return new WorkbenchData(data.inbox(), data.trips(), journal);
        }
    }

    WorkbenchData restore(WorkbenchData imported) throws Exception {
        synchronized (LOCK) {
            imported.validate();
            var previous = readLocked();
            if (BuildConfig.FINANCE_ONLY) {
                var bank = BankSmsScope.filter(imported.inbox());
                imported = new WorkbenchData(bank, imported.trips(), imported.daily().withMessageDetailsFor(bank.messages()));
            }
            var result = write(previous, previous.merge(imported));
            CardJournal.syncPreferences(context, result.daily());
            if ("1".equals(imported.daily().get("aux:pause-version"))) {
                var restoredPause = new ArrayList<WorkbenchDatabase.PauseItemRow>();
                for (String key : imported.daily().keys()) if (key.startsWith("aux:pause:")) {
                    var item = PauseItemBackup.decode(imported.daily().get(key));
                    var row = new WorkbenchDatabase.PauseItemRow();
                    row.id=item.id(); row.name=item.name(); row.amountPaise=item.amount(); row.createdAt=item.created(); row.remindAt=item.remind(); row.status=item.status();
                    restoredPause.add(row);
                }
                var presentPause = new HashSet<String>();
                for (var row : db.spending().allPauseItems()) presentPause.add(row.id);
                db.runInTransaction(() -> { for (var row : restoredPause) if (!presentPause.contains(row.id)) db.spending().upsertPauseItem(row); });
                var waitPrefs = context.getSharedPreferences("wait_list", Context.MODE_PRIVATE);
                long baseline = Math.max(waitPrefs.getLong("legacy_skipped_baseline",0), imported.daily().number(imported.daily().get("aux:pause-baseline")));
                waitPrefs.edit().putBoolean("room_migrated",true).putLong("legacy_skipped_baseline",baseline).commit();
                WaitListStore.skippedTotalPaiseSync(context);
            }
            return result;
        }
    }

    WorkbenchData clearImportedSms() throws Exception {
        synchronized (LOCK) {
            var previous = readLocked();
            var kept = new ArrayList<Ledger.Message>();
            for (var m : previous.inbox().messages()) if (m.type == StatementCsv.TYPE || m.type == ManualCash.TYPE) kept.add(m);
            CommitmentsRepository.clearPersisted(context);
            return write(previous, new WorkbenchData(
                new Archive.State(kept, previous.inbox().deleted()),
                previous.trips(), previous.daily().withMessageDetailsFor(kept)));
        }
    }

    private List<Trip> readTrips() throws Exception {
        var trips = new ArrayList<Trip>();
        try (var input = new DataInputStream(new ByteArrayInputStream(db.get("order")))) {
            int count = input.readInt();
            if (count < 0 || count > Trip.MAX_TRIPS) throw new IOException("Invalid trip count.");
            for (int i = 0; i < count; i++) {
                String id = input.readUTF();
                var trip = TripBook.decode(db.get("trip/" + id)).get(0);
                if (!trip.id().equals(id)) throw new IOException("Trip index mismatch.");
                trips.add(readOverrides(trip));
            }
        }
        return trips;
    }

    private DirtyDelta writeInboxRows(Archive.State old, Archive.State next) throws Exception {
        return writeInboxRows(old, next, null, null, null);
    }

    private DirtyDelta writeInboxRows(
            Archive.State old,
            Archive.State next,
            DailyLedger effectiveDaily,
            FinanceAdjustments effectiveAdj,
            PhoneInboxScanner.Progress progress
    ) throws Exception {
        var prior = new HashMap<String, Ledger.Message>();
        if (old != null) for (var m : old.messages()) prior.put(m.fingerprint(),m);
        var changed = new ArrayList<Ledger.Message>();
        var bytes = new ByteArrayOutputStream();
        int savedIdx = 0;
        int totalRows = next.messages().size();
        if (progress != null && totalRows > 0) progress.onProgress(0, totalRows, Collections.emptyList());
        try (var index = new DataOutputStream(bytes)) {
            index.writeInt(totalRows);
            for (var m : next.messages()) {
                savedIdx++;
                String id = m.fingerprint();
                index.writeUTF(id);
                if (prior.remove(id) != m) {
                    db.put("sms:" + id, Archive.encodeRows(new Archive.State(Collections.singletonList(m),Collections.emptySet())));
                    changed.add(m);
                }
                if (progress != null && (savedIdx % 100 == 0 || savedIdx == totalRows)) {
                    progress.onProgress(savedIdx, totalRows, Collections.emptyList());
                }
            }
        }
        if (progress != null) progress.onStage("Updating Your Ledger");
        var months = changedSummaryMonths();
        if (months != null) {
            var changedMonths = new HashSet<java.time.YearMonth>(months);
            var changedRows = new ArrayList<Ledger.Message>(changed);
            changedRows.addAll(prior.values());
            for (var row : changedRows) changedMonths.add(java.time.YearMonth.from(
                java.time.Instant.ofEpochMilli(row.date).atZone(java.time.ZoneId.systemDefault())));
            db.put("summary/months", String.join(",", changedMonths.stream().map(Object::toString).collect(java.util.stream.Collectors.toList()))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        for (String id : prior.keySet()) {
            db.parts().remove("sms:" + id);
            db.parts().deleteTransaction(id);
            db.spending().deleteAllocationsFor(id);
        }
        boolean autoEnabled = autoCategorizeEnabled();
        var dictionary = dictionary();
        var curDaily = effectiveDaily != null ? effectiveDaily : (cached == null ? null : cached.daily());
        var curAdj = effectiveAdj != null ? effectiveAdj : (cached == null ? null : cached.adjustments());
        int rulesVer = ParsedSmsIndex.rulesVersion(curDaily, curAdj, autoEnabled);
        var userRows = new HashMap<String, WorkbenchDatabase.TransactionRow>();
        for (var u : db.parts().userCategorizedRows()) userRows.put(u.fingerprint, u);
        var userFlows = loadPersistedUserFlowsLocked();
        var dbRules = loadPayeeRulesLocked();
        var zone = java.time.ZoneId.systemDefault();
        var ledger = SpendingLedger.build(next.messages(), curDaily, curAdj, dbRules, userFlows, dictionary, autoEnabled, zone, System.currentTimeMillis());
        var changedIds = new HashSet<String>(changed.size() * 2 + 1);
        for (var m : changed) changedIds.add(m.fingerprint());
        var extraIds = new HashSet<String>();
        for (var hold : ledger.suggestions().values()) {
            String dFp = hold.debit().fingerprint();
            String cFp = hold.credit() == null ? "" : hold.credit().fingerprint();
            if (changedIds.contains(dFp) || (!cFp.isEmpty() && changedIds.contains(cFp))) {
                extraIds.add(dFp);
                if (!cFp.isEmpty()) extraIds.add(cFp);
            }
        }
        var toUpdate = new ArrayList<Ledger.Message>(changed);
        if (!extraIds.isEmpty()) {
            for (var m : next.messages()) {
                String fp = m.fingerprint();
                if (extraIds.contains(fp) && !changedIds.contains(fp)) toUpdate.add(m);
            }
        }
        var parsedBatch = new ArrayList<WorkbenchDatabase.TransactionRow>();
        var allocBatch = new ArrayList<WorkbenchDatabase.TransactionAllocationRow>();
        for (var m : toUpdate) {
            db.spending().deleteAllocationsFor(m.fingerprint());
            var resolved = ledger.rowFor(m.fingerprint());
            var entity = toEntity(ParsedSmsIndex.parse(m, curDaily, curAdj,
                zone, ParsedSmsIndex.PARSER_VERSION, rulesVer, dictionary, autoEnabled, resolved));
            var preserved = userRows.get(entity.fingerprint);
            if (preserved != null && preserved.category != null && !preserved.category.isEmpty()) {
                entity.category = preserved.category;
                entity.categorySource = AutoCategorizer.SOURCE_USER;
                entity.confidence = AutoCategorizer.CONF_HIGH;
            }
            var preservedFlow = userFlows.get(entity.fingerprint);
            if (preservedFlow != null && preservedFlow.flowTypeSource() == FlowTypeSource.USER) {
                entity.flowType = preservedFlow.flowType().name();
                entity.flowTypeSource = FlowTypeSource.USER.name();
                entity.pairedTransactionId = preservedFlow.pairedTransactionId();
                if (preservedFlow.flowType() != FlowType.SPEND) entity.effectiveSpendPaise = 0L;
            }
            parsedBatch.add(entity);
            if (resolved != null && resolved.flowType() == FlowType.SPEND && resolved.effectiveSpendPaise() > 0L) {
                addAllocationRows(allocBatch, resolved);
            }
            if (parsedBatch.size() >= 250) {
                db.parts().saveTransactions(parsedBatch);
                parsedBatch.clear();
            }
            if (allocBatch.size() >= 250) {
                db.spending().saveAllocations(allocBatch);
                allocBatch.clear();
            }
        }
        if (!parsedBatch.isEmpty()) db.parts().saveTransactions(parsedBatch);
        if (!allocBatch.isEmpty()) db.spending().saveAllocations(allocBatch);
        db.put("sms-index", bytes.toByteArray());
        if (old == null || !old.deleted().equals(next.deleted()))
            db.put("sms-deleted", Archive.encode(new Archive.State(Collections.emptyList(),next.deleted())));
        if (old == null) return DirtyDelta.GLOBAL;
        var touched = new ArrayList<Ledger.Message>(toUpdate.size() + prior.size());
        touched.addAll(toUpdate);
        touched.addAll(prior.values());
        return deltaForMessages(touched, curDaily, zone, false);
    }

    private Archive.State readInboxRows() throws Exception {
        if (!db.parts().exists("sms-index")) {
            return db.runInTransaction(() -> {
                var legacy = Archive.decodeState(db.get("inbox"));
                writeInboxRows(null,legacy);
                var checked = readInboxRows();
                if (!Arrays.equals(Archive.encode(legacy),Archive.encode(checked))) throw new IOException("SMS migration failed");
                db.parts().remove("inbox");
                return checked;
            });
        }
        var byId = new HashMap<String,Ledger.Message>();
        try (var cursor = db.parts().smsChunks()) {
            boolean more = cursor.moveToFirst();
            while (more) {
                String owner = cursor.getString(0);
                var bytes = new ByteArrayOutputStream();
                do {
                    bytes.write(cursor.getBlob(1));
                    more = cursor.moveToNext();
                } while (more && owner.equals(cursor.getString(0)));
                var clear = WorkbenchDatabase.decodePayload(bytes.toByteArray());
                byId.put(owner.substring(4),Archive.decodeRows(clear).messages().get(0));
            }
        }
        var rows = new ArrayList<Ledger.Message>();
        try (var index = new DataInputStream(new ByteArrayInputStream(db.get("sms-index")))) {
            int count = index.readInt();
            if (count < 0 || count > Archive.MAX_MESSAGES) throw new IOException("Invalid SMS index");
            for (int i=0;i<count;i++) {
                var row = byId.get(index.readUTF());
                if (row == null) throw new IOException("Missing SMS row");
                rows.add(row);
            }
        }
        return new Archive.State(rows,Archive.decodeState(db.get("sms-deleted")).deleted());
    }

    private WorkbenchData readDatabase() throws Exception {
        loadPayeeRulesLocked();
        return new WorkbenchData(readInboxRows(), readTrips(), DailyLedger.decode(db.get("daily")));
    }

    private static Trip base(Trip trip) { return WorkbenchTripStorage.base(trip); }

    private static boolean equivalent(WorkbenchData a, WorkbenchData b) throws IOException {
        if (!Arrays.equals(Archive.encode(a.inbox()), Archive.encode(b.inbox())) ||
            !Arrays.equals(a.daily().encode(), b.daily().encode()) || a.trips().size() != b.trips().size()) return false;
        for (int i = 0; i < a.trips().size(); i++) {
            Trip x = a.trips().get(i), y = b.trips().get(i);
            if (!x.choices().equals(y.choices()) || !x.extras().categories().equals(y.extras().categories()) ||
                !Arrays.equals(TripBook.encode(Collections.singletonList(base(x))),
                    TripBook.encode(Collections.singletonList(base(y))))) return false;
        }
        return true;
    }

    private Trip readOverrides(Trip trip) throws Exception { return tripStorage.readOverrides(trip); }

    private void saveTrip(Trip old, Trip next) throws Exception { tripStorage.saveTrip(old, next); }

    private DirtyDelta writeSections(WorkbenchData previous, WorkbenchData data) throws Exception {
        return writeSections(previous, data, null);
    }

    private DirtyDelta writeSections(WorkbenchData previous, WorkbenchData data, PhoneInboxScanner.Progress progress) throws Exception {
        var zone = java.time.ZoneId.systemDefault();
        DirtyDelta delta = DirtyDelta.NONE;
        if (previous == null || previous.inbox() != data.inbox()) {
            delta = delta.merge(writeInboxRows(previous == null ? null : previous.inbox(),
                data.inbox(), data.daily(), data.adjustments(), progress));
        }
        if (previous == null || previous.daily() != data.daily()) {
            db.put("daily", data.daily().encode());
            if (previous == null) delta = DirtyDelta.GLOBAL;
            else delta = delta.merge(deltaForDailyDiff(previous.daily(), data.daily(), zone));
            if (previous != null && previous.inbox() == data.inbox()) {
                syncPayeeRulesToRoomLocked(data.daily(), loadPayeeRulesLocked());
            }
        }
        var old = new LinkedHashMap<String, Trip>();
        if (previous != null) previous.trips().forEach(trip -> old.put(trip.id(), trip));
        var oldOrder = new ArrayList<>(old.keySet());
        var order = new ArrayList<String>();
        for (var trip : data.trips()) {
            order.add(trip.id());
            var prior = old.remove(trip.id());
            if (prior != trip) saveTrip(prior, trip);
        }
        for (String removed : old.keySet()) {
            db.parts().clearTrip(removed);
            db.parts().remove("trip/" + removed);
        }
        if (previous == null || !order.equals(oldOrder)) {
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) {
                output.writeInt(order.size());
                for (String id : order) output.writeUTF(id);
            }
            db.put("order", bytes.toByteArray());
        }
        return delta;
    }

    void markProviderIdForBenchmark(long id) throws Exception {
        synchronized (LOCK) {
            db.runInTransaction(() -> {
                saveProviderId(id);
                return null;
            });
        }
    }

    private void saveProviderId(long id) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) { out.writeLong(id); }
        db.put("sync/provider-id", bytes.toByteArray());
    }

    private static void checkSyncInterrupted() throws java.io.InterruptedIOException {
        if (Thread.currentThread().isInterrupted())
            throw new java.io.InterruptedIOException("SMS sync stopped.");
    }

    private WorkbenchData write(WorkbenchData previous, WorkbenchData data) throws Exception {
        return write(previous, data, null, false, null);
    }

    private WorkbenchData write(WorkbenchData previous, WorkbenchData data, Long providerId) throws Exception {
        return write(previous, data, providerId, false, null);
    }

    private WorkbenchData write(
            WorkbenchData previous,
            WorkbenchData data,
            Long providerId,
            boolean alreadyScoped,
            PhoneInboxScanner.Progress progress
    ) throws Exception {
        if (BuildConfig.FINANCE_ONLY && !alreadyScoped) {
            var filtered = BankSmsScope.filter(data.inbox());
            if (filtered.messages().size() != data.inbox().messages().size())
                data = new WorkbenchData(filtered, data.trips(), data.daily());
        }
        data.validate();
        var next = data;
        final DirtyDelta[] writtenDelta = {DirtyDelta.NONE};
        db.runInTransaction(() -> {
            if (providerId != null) checkSyncInterrupted();
            TeachingRuleStore.persist(db,next.daily());
            writtenDelta[0] = writeSections(previous, next, progress);
            // Roll back archive and checkpoint together on cancellation during persistence.
            if (providerId != null) checkSyncInterrupted();
            db.put("summary/dirty", new byte[]{1});
            if (previous.daily() != next.daily() || previous.trips() != next.trips()) db.put("summary/all", new byte[]{1});
            if (providerId != null) saveProviderId(providerId);
            return next;
        });
        TeachingRules.install(TeachingRules.from(next.daily()));
        if (previous != null && previous.daily() != next.daily() && previous.inbox() == next.inbox()) {
            rebuildParsedIndex(next.inbox().messages(), next.daily(), next.adjustments(), java.time.ZoneId.systemDefault());
        }
        bumpRevisions(previous.inbox() != data.inbox(), writtenDelta[0]);
        cached = data;
        clearPageCache();
        CommitmentsRepository.invalidateMemory();
        SpendingWidget.refresh(context);
        return data;
    }
}
