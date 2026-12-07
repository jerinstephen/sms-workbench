package app.smsworkbench;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pure-JVM regression tests for lock-free UI snapshots and concurrent PayeeRuleSnapshot reads/writes.
 */
public final class MainThreadSafetyCheck {
    public static void main(String[] args) throws Exception {
        testApi26MultiChunkAutoCategorizerAndCardPaymentPlan();
        testColdFallbackAndCopyIsolation();
        testConcurrentReadersDuringWritesNeverFail();
        testPreparedCacheBoundsThreadSafetyAndClear();
        testInsightsPrepareFromAggregatesMatchesFull();
        testContentSignatureStableAcrossTimestamps();
        testAccountsAndDeductionsModelParity();
        System.out.println("MainThreadSafetyCheck: ALL PASSED");
    }

    private static void testColdFallbackAndCopyIsolation() {
        var snap = new PayeeRuleSnapshot();
        assert !snap.isReady() : "New snapshot should not be ready";
        assert snap.peekCopy() == null : "Cold snapshot must return null copy";

        DailyLedger daily = PayeeRule.writeToDaily(
            DailyLedger.EMPTY,
            new PayeeRule("swiggy", FlowType.SPEND, "Food", 1_000L)
        );
        Map<String, PayeeRule> coldUi = snap.peekCopyOrDaily(daily);
        assert coldUi.size() == 1 && "Food".equals(coldUi.get("swiggy").category())
            : "Cold UI read should fall back to DailyLedger";
        coldUi.clear();
        assert snap.peekCopyOrDaily(daily).size() == 1 : "Mutating UI fallback map must not affect DailyLedger";

        snap.replace(Map.of("uber", new PayeeRule("uber", FlowType.SPEND, "Transport", 2_000L)));
        assert snap.isReady() : "Snapshot should be ready after replace";
        Map<String, PayeeRule> warmCopy = snap.peekCopy();
        assert warmCopy != null && warmCopy.size() == 1 : "Warm snapshot should contain replaced entries";
        warmCopy.remove("uber");
        assert snap.peekCopy().containsKey("uber") : "Mutating returned copy must not alter snapshot";
        assert snap.peekCopyOrDaily(daily).containsKey("uber") : "Warm snapshot must supersede cold daily fallback";

        snap.upsert(new PayeeRule("netflix", FlowType.SPEND, "Subscriptions", 3_000L));
        snap.remove("uber");
        Map<String, PayeeRule> updated = snap.peekCopy();
        assert updated != null && updated.size() == 1 && updated.containsKey("netflix")
            : "Upsert and remove should update immutable snapshot";

        snap.clear();
        assert !snap.isReady() && snap.peekCopy() == null : "Clear must reset snapshot readiness";
    }

    private static void testConcurrentReadersDuringWritesNeverFail() throws Exception {
        var snap = new PayeeRuleSnapshot();
        var initial = new LinkedHashMap<String, PayeeRule>();
        for (int i = 0; i < 30; i++) {
            String key = "merchant-" + i;
            initial.put(key, new PayeeRule(key, FlowType.SPEND, "Food", 10_000L + i));
        }
        snap.replace(initial);

        var start = new CountDownLatch(1);
        var doneWriting = new AtomicBoolean(false);
        var failure = new AtomicReference<Throwable>();
        var readers = new ArrayList<Thread>();

        for (int r = 0; r < 4; r++) {
            Thread reader = new Thread(() -> {
                try {
                    start.await();
                    while (!doneWriting.get()) {
                        Map<String, PayeeRule> copy = snap.peekCopyOrDaily(DailyLedger.EMPTY);
                        for (var entry : copy.entrySet()) {
                            if (entry.getKey() == null || entry.getValue() == null) {
                                throw new AssertionError("Null key/value observed during concurrent iteration");
                            }
                        }
                        Map<String, PayeeRule> peek = snap.peekCopy();
                        if (peek != null) {
                            peek.size();
                        }
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            }, "snapshot-reader-" + r);
            readers.add(reader);
            reader.start();
        }

        Thread writer = new Thread(() -> {
            try {
                start.await();
                for (int step = 0; step < 1_500; step++) {
                    String k = "merchant-" + (step % 40);
                    if (step % 17 == 0) {
                        snap.remove(k);
                    } else if (step % 97 == 0) {
                        var batch = new LinkedHashMap<String, PayeeRule>();
                        for (int i = 0; i < 20; i++) {
                            batch.put("batch-" + i, new PayeeRule("batch-" + i, FlowType.TRANSFER, "", step));
                        }
                        snap.replace(batch);
                    } else {
                        snap.upsert(new PayeeRule(k, FlowType.SPEND, "Dining", step));
                    }
                }
                snap.replace(Map.of(
                    "final-a", new PayeeRule("final-a", FlowType.SPEND, "Bills", 99L),
                    "final-b", new PayeeRule("final-b", FlowType.EXCLUDED, "", 100L)
                ));
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                doneWriting.set(true);
            }
        }, "snapshot-writer");
        writer.start();

        start.countDown();
        writer.join(10_000);
        for (var reader : readers) {
            reader.join(10_000);
        }

        if (failure.get() != null) {
            throw new AssertionError("Concurrent reader/writer failed", failure.get());
        }
        Map<String, PayeeRule> finalMap = snap.peekCopy();
        assert finalMap != null && finalMap.size() == 2
            && finalMap.containsKey("final-a") && finalMap.containsKey("final-b")
            : "Final snapshot state mismatched after concurrent workload";
    }

    private static void testPreparedCacheBoundsThreadSafetyAndClear() throws Exception {
        var cache = new PreparedCache<PreparedCache.Key, String>(3);
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        ZoneId utc = ZoneId.of("UTC");
        YearMonth jan = YearMonth.of(2026, 1);
        YearMonth feb = YearMonth.of(2026, 2);
        YearMonth mar = YearMonth.of(2026, 3);
        YearMonth apr = YearMonth.of(2026, 4);

        // Same screen/demo/zone bounds to 3 months; accessing jan keeps it hot.
        cache.put(new PreparedCache.Key("Insights", jan, false, 1L, ist), "jan");
        cache.put(new PreparedCache.Key("Insights", feb, false, 1L, ist), "feb");
        cache.put(new PreparedCache.Key("Insights", mar, false, 1L, ist), "mar");
        assert "jan".equals(cache.get(new PreparedCache.Key("Insights", jan, false, 1L, ist)));
        cache.put(new PreparedCache.Key("Insights", apr, false, 1L, ist), "apr");
        assert cache.get(new PreparedCache.Key("Insights", feb, false, 1L, ist)) == null : "LRU month should evict";
        assert "jan".equals(cache.get(new PreparedCache.Key("Insights", jan, false, 1L, ist)));

        // Revision update replaces same scope; zone/demo isolate entries; other screen unaffected.
        cache.put(new PreparedCache.Key("Insights", apr, false, 2L, ist), "apr-v2");
        assert cache.get(new PreparedCache.Key("Insights", apr, false, 1L, ist)) == null;
        assert "apr-v2".equals(cache.get(new PreparedCache.Key("Insights", apr, false, 2L, ist)));
        cache.put(new PreparedCache.Key("Insights", apr, true, 2L, ist), "apr-demo");
        cache.put(new PreparedCache.Key("Insights", apr, false, 2L, utc), "apr-utc");
        cache.put(new PreparedCache.Key("Plan", jan, false, 1L, ist), "plan-jan");
        assert "apr-demo".equals(cache.get(new PreparedCache.Key("Insights", apr, true, 2L, ist)));
        assert "apr-utc".equals(cache.get(new PreparedCache.Key("Insights", apr, false, 2L, utc)));
        assert "plan-jan".equals(cache.get(new PreparedCache.Key("Plan", jan, false, 1L, ist)));

        // Concurrent readers & writers must never throw ConcurrentModificationException or lose visibility.
        var barrier = new CountDownLatch(1);
        var done = new AtomicBoolean(false);
        var err = new AtomicReference<Throwable>();
        var threads = new ArrayList<Thread>();
        for (int i = 0; i < 4; i++) {
            final int id = i;
            Thread t = new Thread(() -> {
                try {
                    barrier.await();
                    for (int step = 0; step < 500; step++) {
                        YearMonth ym = YearMonth.of(2026, (step % 6) + 1);
                        var key = new PreparedCache.Key("Activity", ym, false, step / 6, ist);
                        if (id == 0) cache.put(key, "v" + step);
                        else {
                            cache.get(key);
                            cache.latestMatching(k -> "Activity".equals(k.screen()));
                        }
                    }
                } catch (Throwable t1) {
                    err.compareAndSet(null, t1);
                } finally {
                    done.set(true);
                }
            });
            threads.add(t);
            t.start();
        }
        barrier.countDown();
        for (Thread t : threads) t.join(10_000);
        if (err.get() != null) throw new AssertionError("PreparedCache concurrent failure", err.get());

        // clearAll clears live instances (used when PIN lock engages or backgrounding with PIN on).
        assert cache.size() > 0;
        PreparedCache.clearAll();
        assert cache.size() == 0 : "PreparedCache.clearAll() must empty all registered caches";
    }

    private static void testInsightsPrepareFromAggregatesMatchesFull() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        YearMonth dec = YearMonth.of(2026, 12);
        YearMonth nov = YearMonth.of(2026, 11);
        var msgs = List.of(
            new Ledger.Message("HDFCBK", "INR 450.00 debited via UPI to SWIGGY", nov.atDay(1).atTime(10, 0).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("HDFCBK", "INR 1200.00 spent on card at AMAZON", dec.atDay(3).atTime(19, 30).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("HDFCBK", "INR 300.00 debited via UPI to ZOMATO", dec.atDay(4).atTime(20, 15).atZone(ist).toInstant().toEpochMilli(), 1, false)
        );
        var daily = DailyLedger.EMPTY
            .with("category:" + msgs.get(0).fingerprint(), "Dining")
            .with("category:" + msgs.get(1).fingerprint(), "Shopping");
        long nowMs = dec.atDay(5).atTime(12, 0).atZone(ist).toInstant().toEpochMilli();
        var ledger = SpendingLedger.build(msgs, daily, FinanceAdjustments.EMPTY, Map.of(), null, null, true, ist, nowMs);
        var byMonth = new java.util.TreeMap<YearMonth, Map<String, java.math.BigDecimal>>();
        byMonth.put(nov, ledger.categoryTotals(nov, ist));
        byMonth.put(dec, ledger.categoryTotals(dec, ist));
        var rows = new ArrayList<ParsedSmsIndex.Row>();
        for (var r : ledger.allRows()) {
            rows.add(ParsedSmsIndex.parse(r.message(), daily, FinanceAdjustments.EMPTY, ist,
                ParsedSmsIndex.PARSER_VERSION, 1, Map.of(), false, r));
        }

        var fullPrep = InsightsModel.prepare(dec, byMonth, ledger, msgs, rows, daily, FinanceAdjustments.EMPTY, Map.of(), 0L, ist, nowMs);
        var fullNov = ledger.categoryTotals(nov, ist);
        var fullDec = ledger.categoryTotals(dec, ist);
        var reportDec = fullPrep.report();
        var countsDec = new java.util.TreeMap<String, Integer>(reportDec.counts);
        var timestamps = new ArrayList<Long>();
        for (var r : rows) if (r.countsAsSpend(nowMs)) timestamps.add(r.date());
        String habit = DerivedInsights.habitTimeInsightFromTimestamps(timestamps, ist);

        var aggPrep = InsightsModel.prepareFromAggregates(
            dec, fullDec, countsDec, fullPrep.expenseCount(), reportDec.personalShares,
            fullNov.isEmpty() ? null : fullNov, true, habit, daily, 0L, ist, nowMs);

        assert fullPrep.report().total.compareTo(aggPrep.report().total) == 0 : "Total mismatch";
        assert Objects.equals(fullPrep.expenseCount(), aggPrep.expenseCount()) : "Expense count mismatch";
        assert Objects.equals(fullPrep.hasAnyHistory(), aggPrep.hasAnyHistory()) : "History flag mismatch";
        assert Objects.equals(fullPrep.categories(), aggPrep.categories()) : "Category rows mismatch";
        assert Objects.equals(fullPrep.clarity(), aggPrep.clarity()) : "Clarity mismatch";
        assert Objects.equals(fullPrep.callout(), aggPrep.callout()) : "Callout mismatch";
        assert Objects.equals(fullPrep.report().counts, aggPrep.report().counts) : "Category counts mismatch";

        var cache = new PreparedCache<PreparedCache.Key, Long>(3);
        cache.put(new PreparedCache.Key("Insights", dec, false, 1L, ist), 100L);
        cache.put(new PreparedCache.Key("Insights", nov, false, 1L, ist), 200L);
        int removed = cache.removeEntriesIf((k, v) -> dec.equals(k.month()));
        assert removed == 1 && cache.size() == 1 : "removeEntriesIf should drop only matched month";
    }

    private static void testContentSignatureStableAcrossTimestamps() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        YearMonth dec = YearMonth.of(2026, 12);
        YearMonth nov = YearMonth.of(2026, 11);
        var msgs = List.of(
            new Ledger.Message("HDFCBK", "INR 450.00 debited via UPI to SWIGGY", nov.atDay(15).atTime(10, 0).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("HDFCBK", "INR 1200.00 spent on card at AMAZON", dec.atDay(3).atTime(19, 30).atZone(ist).toInstant().toEpochMilli(), 1, false)
        );
        var daily = DailyLedger.EMPTY;
        long t1 = dec.atDay(5).atTime(12, 0).atZone(ist).toInstant().toEpochMilli();
        long t2 = t1 + 120_000L;
        var ledger = SpendingLedger.build(msgs, daily, FinanceAdjustments.EMPTY, Map.of(), null, null, true, ist, t1);
        var byMonth = Map.of(nov, ledger.categoryTotals(nov, ist), dec, ledger.categoryTotals(dec, ist));
        var p1 = InsightsModel.prepare(dec, byMonth, ledger, msgs, List.of(), daily, FinanceAdjustments.EMPTY, Map.of(), 0L, ist, t1);
        var p2 = InsightsModel.prepare(dec, byMonth, ledger, msgs, List.of(), daily, FinanceAdjustments.EMPTY, Map.of(), 0L, ist, t2);
        assert p1.contentSignature() == p2.contentSignature() : "contentSignature must ignore computedAt";
    }

    private static void testAccountsAndDeductionsModelParity() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        YearMonth dec = YearMonth.of(2026, 12);
        java.time.LocalDate today = dec.atDay(15);
        long t0 = dec.atDay(2).atTime(9, 0).atZone(ist).toInstant().toEpochMilli();
        long t1 = dec.atDay(5).atTime(14, 0).atZone(ist).toInstant().toEpochMilli();
        long t2 = dec.atDay(10).atTime(18, 0).atZone(ist).toInstant().toEpochMilli();
        var msgs = List.of(
            new Ledger.Message("HDFCBK", "A/c XX1234 debited for INR 500.00 on 02-Dec-26. Avl Bal INR 45,500.00", t0, 1, false),
            new Ledger.Message("HDFCBK", "Your HDFC Credit Card XX9876 statement has been generated. Total Amount Due INR 12,400.00 Avl Limit INR 87,600.00", t0 + 3_600_000L, 1, false),
            new Ledger.Message("HDFCBK", "INR 1,250.00 spent on HDFC Credit Card XX9876 at AMAZON on 05-Dec-26. Avl Lmt INR 86,350.00", t1, 1, false),
            new Ledger.Message("HDFCBK", "A/c XX1234 debited for INR 2,000.00 on 10-Dec-26. Avl Bal INR 43,500.00", t2, 1, false)
        );
        var daily = DailyLedger.EMPTY;
        var balances = BankBalances.history(msgs, ist, daily);
        var cards = CardAccounts.index(msgs, ist, FinanceAdjustments.EMPTY);
        var prefs = new AccountsModel.CardPrefReader() {
            @Override public boolean hidden(CardAccounts.Id id) { return false; }
            @Override public boolean configured(CardAccounts.Id id) { return true; }
            @Override public int closeDay(CardAccounts.Id id) { return 19; }
            @Override public int dueDay(CardAccounts.Id id) { return 8; }
            @Override public String limit(CardAccounts.Id id) { return "100000"; }
            @Override public String budget(CardAccounts.Id id) { return ""; }
        };
        long now1 = dec.atDay(15).atTime(10, 0).atZone(ist).toInstant().toEpochMilli();
        long now2 = now1 + 120_000L;
        var a1 = AccountsModel.prepareAccounts(balances, cards, msgs, daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now1);
        var a2 = AccountsModel.prepareAccounts(balances, cards, msgs, daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now2);
        var aSummaryOnly = AccountsModel.prepareAccounts(balances, cards, java.util.Collections.emptyList(), daily, FinanceAdjustments.EMPTY, prefs, a -> null, false, ist, today, now1);
        assert !a1.empty() && !a1.bankCards().isEmpty() : "AccountsModel must produce bank cards";
        assert !a1.visibleCards().isEmpty() : "AccountsModel must produce credit card items";
        assert a1.contentSignature() == a2.contentSignature() : "AccountsPrepared signature must ignore minute ticks in timestamp text";
        assert aSummaryOnly.contentSignature() != a1.contentSignature() && !aSummaryOnly.detailsReady() : "Summary-only AccountsPrepared signature must differ from full detailsReady";
        var sliced = AccountsModel.rebuildSlices(
            a1, balances, cards, msgs,
            java.util.Set.of(), java.util.Set.of(),
            daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now2
        );
        assert sliced.contentSignature() == a1.contentSignature() : "Slice rebuild with empty dirty sets must preserve signature and values";

        var parsedByLabel = new java.util.HashMap<String, List<Ledger.Message>>();
        for (var m : java.util.List.copyOf(msgs).stream()
                .sorted(java.util.Comparator.comparingLong((Ledger.Message m) -> m.date).reversed())
                .toList()) {
            var row = ParsedSmsIndex.parse(m, daily, FinanceAdjustments.EMPTY, ist, ParsedSmsIndex.PARSER_VERSION, 1);
            if (row.financial() && row.accountLabel() != null && row.kind() > 0 && row.kind() < 5) {
                var bucket = parsedByLabel.computeIfAbsent(row.accountLabel(), k -> new java.util.ArrayList<>(10));
                if (bucket.size() < 10) bucket.add(m);
            }
        }
        var sortedMsgs = msgs.stream()
            .sorted(java.util.Comparator.comparingLong((Ledger.Message m) -> m.date).reversed())
            .toList();
        var fromScan = AccountsModel.prepareAccounts(balances, cards, sortedMsgs, daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now1);
        var fromIndexed = AccountsModel.prepareAccounts(balances, cards, parsedByLabel, java.util.Collections.emptyList(), daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now1);
        assert fromIndexed.contentSignature() == fromScan.contentSignature()
            : "Indexed account_label lookup must produce identical AccountsPrepared output to full scan";
        assert fromIndexed.bankCards().get(0).recentTransactions().equals(fromScan.bankCards().get(0).recentTransactions())
            : "Indexed recentTransactions must match full scan";

        var multiMsgs = new java.util.ArrayList<>(msgs);
        multiMsgs.add(new Ledger.Message("ICICIB", "ICICI Bank A/c XX5678 debited for INR 900.00 on 11-Dec-26. Avl Bal INR 21,000.00", t2 + 3_600_000L, 1, false));
        multiMsgs.add(new Ledger.Message("ICICIB", "INR 2,500.00 spent on ICICI Credit Card XX4321 at BIGBASKET on 12-Dec-26. Avl Lmt INR 77,500.00", t2 + 7_200_000L, 1, false));
        var multiBalances = BankBalances.history(multiMsgs, ist, daily);
        var multiCards = CardAccounts.index(multiMsgs, ist, FinanceAdjustments.EMPTY);
        var multiBase = AccountsModel.prepareAccounts(multiBalances, multiCards, multiMsgs, daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now1);
        assert multiBase.bankCards().size() == 2 && multiBase.visibleCards().size() == 2 : "Expected 2 bank accounts and 2 credit cards";

        assert "HDFC Bank|1234".equals(BankBalances.accountKey(multiMsgs.get(0), daily))
            : "Expected per-account key for HDFC account SMS";
        assert "ICICI Bank|5678".equals(BankBalances.accountKey(multiMsgs.get(4), daily))
            : "Expected per-account key for ICICI account SMS";
        var withNewHdfcSms = new java.util.ArrayList<>(multiMsgs);
        withNewHdfcSms.add(new Ledger.Message("HDFCBK", "A/c XX1234 debited for INR 300.00 on 13-Dec-26. Avl Bal INR 43,200.00", t2 + 10_800_000L, 1, false));
        var updatedBalances = BankBalances.history(withNewHdfcSms, ist, daily);
        var updatedCards = CardAccounts.index(withNewHdfcSms, ist, FinanceAdjustments.EMPTY);
        var slicedUpdate = AccountsModel.rebuildSlices(
            multiBase, updatedBalances, updatedCards, withNewHdfcSms,
            java.util.Set.of("HDFC Bank|1234"), java.util.Set.of(),
            daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now2
        );
        assert slicedUpdate.bankCards().get(0) != multiBase.bankCards().get(0) : "Dirty HDFC bank slice must rebuild";
        assert slicedUpdate.bankCards().get(1) == multiBase.bankCards().get(1) : "Clean ICICI bank slice must be reused untouched";
        assert slicedUpdate.visibleCards().get(0) == multiBase.visibleCards().get(0)
            && slicedUpdate.visibleCards().get(1) == multiBase.visibleCards().get(1)
            : "Clean credit card slices must be reused untouched";
        assert slicedUpdate.bankCards().get(0).estimateAmountText().contains("43,200")
            : "Rebuilt HDFC bank slice must show updated balance";

        var todayCardHint = CardBillingSummary.nextUpcomingDue(cards, today, ist);
        assert todayCardHint == null : "Unconfigured card without parsed due date matches inline CardBillingSummary.from behavior";

        var b1 = AccountsModel.prepareBalanceHistory(dec, balances, now1);
        var b2 = AccountsModel.prepareBalanceHistory(dec, balances, now2);
        assert !b1.accounts().isEmpty() : "BalanceHistoryPrepared must include bank accounts";
        assert b1.contentSignature() == b2.contentSignature() : "BalanceHistoryPrepared signature must ignore computedAt";

        var snap1 = CommitmentEngine.compute(msgs, daily, FinanceAdjustments.EMPTY, Map.of(), balances, Set.of(), today, ist, now1);
        var snap2 = CommitmentEngine.compute(msgs, daily, FinanceAdjustments.EMPTY, Map.of(), balances, Set.of(), today, ist, now2);
        var d1 = DeductionsModel.prepare(snap1, msgs, now1);
        var d2 = DeductionsModel.prepare(snap2, msgs, now2);
        assert d1.contentSignature() == d2.contentSignature() : "DeductionsModel signature must ignore updatedAtMs and computedAt";
    }

    private static void testApi26MultiChunkAutoCategorizerAndCardPaymentPlan() throws Exception {
        byte[] rawBytes = java.nio.file.Files.readAllBytes(java.nio.file.Path.of("app/src/main/assets/merchants.json"));
        byte[] jsonBytes = new byte[Math.max(rawBytes.length, 5000)];
        System.arraycopy(rawBytes, 0, jsonBytes, 0, rawBytes.length);
        Arrays.fill(jsonBytes, rawBytes.length, jsonBytes.length, (byte) ' ');
        assert rawBytes.length > 313 && jsonBytes.length > 4096 : "Expected multi-chunk merchants.json fixture";
        var trickleStream = new java.io.InputStream() {
            int pos = 0;
            @Override public int read() { return pos < jsonBytes.length ? (jsonBytes[pos++] & 0xff) : -1; }
            @Override public int read(byte[] b, int off, int len) {
                if (pos >= jsonBytes.length) return -1;
                int step = Math.min(313, Math.min(len, jsonBytes.length - pos));
                System.arraycopy(jsonBytes, pos, b, off, step);
                pos += step;
                return step;
            }
        };
        var loaded = AutoCategorizer.loadDictionary(trickleStream);
        assert loaded.containsKey("swiggy") && "Food".equals(loaded.get("swiggy")) : "Chunked dictionary read must parse swiggy";

        ZoneId ist = ZoneId.of("Asia/Kolkata");
        java.time.LocalDate today = java.time.LocalDate.of(2026, 12, 5);
        long txMs = today.minusDays(2).atTime(10, 0).atZone(ist).toInstant().toEpochMilli();
        var msg = new Ledger.Message("HDFCBK", "A/c XX1234 debited for INR 500.00 on 03-Dec-26. Avl Bal INR 25,000.00", txMs, 1, false);
        var balances = BankBalances.history(List.of(msg), ist, DailyLedger.EMPTY);
        assert !balances.isEmpty() : "Expected BankBalances.history to find reported balance";
        var h = balances.get(0).latest();
        var hint = h.bank() + "|" + h.account();
        var c = new CommitmentModels.CommitmentRecord(
            "c1", CommitmentModels.CommitmentCategory.UTILITY, "Broadband", "broadband",
            99900L, today.plusDays(3), hint, "Auto",
            CommitmentModels.CommitmentRecurrence.MONTHLY, CommitmentModels.CommitmentStatus.CONFIRMED,
            List.of(), 0L, 99900L, false, false, false, true, "Monthly Bill", List.of()
        );
        var snap = new CommitmentModels.CommitmentsSnapshot(
            java.time.YearMonth.from(today), "Dec 2026", true, CommitmentModels.BalanceSourceKind.REPORTED,
            2_500_000L, 0L, 0L, 99900L, 0L, 99900L, 2_400_100L, false, false, "",
            System.currentTimeMillis(), List.of(), List.of(), List.of(c), List.of(), Map.of(),
            new CommitmentModels.SalaryEstimate(false, 1, 0L, 0)
        );
        var plan = CardPaymentPlan.prepare(balances, snap, today, today.plusDays(10));
        assert !plan.accounts().isEmpty() && !plan.accounts().get(0).commitments().isEmpty()
            : "CardPaymentPlan must preserve matching unmodifiable commitments";
        try {
            plan.accounts().get(0).commitments().add(c);
            assert false : "Expected unmodifiable commitments list";
        } catch (UnsupportedOperationException expected) {
        }
    }
}
