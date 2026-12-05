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
        testColdFallbackAndCopyIsolation();
        testConcurrentReadersDuringWritesNeverFail();
        testPreparedCacheBoundsThreadSafetyAndClear();
        testInsightsPrepareFromAggregatesMatchesFull();
        testRenderPreparationBoundaries();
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
        long beforeClear = PreparedCache.clearEpoch();
        PreparedCache.clearAll();
        assert PreparedCache.clearEpoch() > beforeClear : "Clear rejects pre-lock preparation results";
        assert cache.size() == 0 : "PreparedCache.clearAll() must empty all registered caches";
    }

    private static void testInsightsPrepareFromAggregatesMatchesFull() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        YearMonth dec = YearMonth.of(2026, 12);
        YearMonth nov = YearMonth.of(2026, 11);
        var msgs = List.of(
            new Ledger.Message("HDFCBK", "INR 450.00 debited via UPI to SWIGGY", nov.atDay(1).atTime(10, 0).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("HDFCBK", "INR 1200.00 spent on card at AMAZON", dec.atDay(3).atTime(19, 30).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("SBIBNK", "INR 300.00 debited via UPI to ZOMATO", dec.atDay(4).atTime(20, 15).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("ICICIB", "INR 250.00 debited via UPI to Fictional Cafe", dec.atDay(4).atTime(10, 15).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("AXISBK", "INR 500.00 debited via UPI to Fictional Books", dec.atDay(4).atTime(11, 15).atZone(ist).toInstant().toEpochMilli(), 1, false),
            new Ledger.Message("KOTAKB", "INR 750.00 debited via UPI to Fictional Market", dec.atDay(4).atTime(12, 15).atZone(ist).toInstant().toEpochMilli(), 1, false)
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
        assert fullPrep.report().total.compareTo(new java.math.BigDecimal("3000.00")) == 0
            : "Five-bank golden total must remain 3000.00";
        assert fullPrep.expenseCount() == 5 : "Five-bank golden count must remain five";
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
    private static void testRenderPreparationBoundaries() throws Exception {
        var folder = java.nio.file.Path.of("app/src/main/java/app/smsworkbench");
        String main = new String(java.nio.file.Files.readAllBytes(folder.resolve("MainActivity.java")), java.nio.charset.StandardCharsets.UTF_8);
        for (String name : List.of("render", "showPage", "buildShell", "bindPageHeader", "todayShellScreen", "planShellScreen",
                "insightsScreen", "activityScreen", "accountsScreen", "balanceTrend")) {
            String body = methodBody(main, "private void " + name + "(");
            assertBindingOnly(body, name);
        }
        for (String binder : List.of("TodayScreenBinder", "PlanScreenBinder", "ActivityScreenBinder", "InsightsScreenBinder")) {
            String source = new String(java.nio.file.Files.readAllBytes(folder.resolve(binder + ".java")), java.nio.charset.StandardCharsets.UTF_8);
            // Preparation methods precede the first binding overload. Binding and its helpers must not prepare.
            String binding = source.substring(source.indexOf("    static View inflateAndBind("));
            assertBindingOnly(binding, binder);
            assert !binding.contains("setText(\"Loading Plan") && !binding.contains("setText(\"Loading Activity")
                : binder + " must use layout-matched placeholders";
            assert !binding.contains(": prepare(") : binder + " must not compute an empty-inbox fallback";
        }
        String navigation = methodBody(main, "private void navigate(");
        assert navigation.contains("!usesPreparedFinancialData(destination)")
            : "Prepared tabs must not request full inbox hydration";
    }

    private static void assertBindingOnly(String source, String owner) {
        for (String heavy : List.of("new SpendingReport(", "SpendingLedger.build(", "DerivedInsights.",
                "BankBalances.history(", "CardAccounts.index(", "CardAccounts.estimate(",
                "CardBillingSummary.from(", "ScreenBinder.prepare(")) {
            assert !source.contains(heavy) : owner + " reaches heavy calculation: " + heavy;
        }
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) throw new AssertionError("Missing method: " + signature);
        int open = source.indexOf('{', start);
        int depth = 1;
        int end = open + 1;
        for (; depth > 0 && end < source.length(); end++) {
            char ch = source.charAt(end);
            if (ch == '{') depth++;
            else if (ch == '}') depth--;
        }
        return source.substring(open, end);
    }

}
