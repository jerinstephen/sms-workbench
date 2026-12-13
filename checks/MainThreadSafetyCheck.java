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
        testThirtyThousandIndexedAccountsGoldenParity();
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

        long t3 = dec.atDay(12).atTime(12, 0).atZone(ist).toInstant().toEpochMilli();
        var ccActivityMsgs = List.of(
            new Ledger.Message("HDFCBK", "Your HDFC Credit Card XX9876 statement has been generated. Total Amount Due INR 12,400.00 Avl Limit INR 87,600.00", t0 + 3_600_000L, 1, false),
            new Ledger.Message("HDFCBK", "INR 1,250.00 spent on HDFC Credit Card XX9876 at AMAZON on 05-Dec-26. Avl Limit INR 86,350.00", t1, 1, false),
            new Ledger.Message("HDFCBK", "Payment of INR 4,000.00 received towards HDFC Credit Card XX9876 on 10-Dec-26", t2, 1, false),
            new Ledger.Message("HDFCBK", "Refund of INR 250.00 credited to HDFC Credit Card XX9876 on 12-Dec-26", t3, 1, false)
        );
        var ccOnlyCards = CardAccounts.index(ccActivityMsgs, ist, FinanceAdjustments.EMPTY);
        var ccOnlyPrepared = AccountsModel.prepareAccounts(java.util.Collections.emptyList(), ccOnlyCards, ccActivityMsgs, daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, now1);
        var ccItem = ccOnlyPrepared.visibleCards().get(0);
        assert ccItem.repaymentsPreview().size() == 1 && ccItem.repaymentsPreview().get(0).title().equals("Payment Received")
            : "Repayment history must contain only card repayments";
        assert ccItem.cardActivity().size() == 2
            : "Card activity must contain only purchases and refunds without duplicating repayments";
        assert ccItem.cardActivity().stream().noneMatch(e -> "Payment Received".equals(e.title()))
            : "Card activity must never include card repayments";

        long dec13Ms = dec.atDay(13).atTime(16, 0).atZone(ist).toInstant().toEpochMilli();
        var nov13Delayed = new Ledger.Message("HDFCBK",
            "Rs.575 spent on HDFC Bank Card x9084 at ..MANI S DUM BIRYA_ on 2026-11-13:13:29:01.Not U? To Block & Reissue Call 18002586161/SMS BLOCK CC 9084 to 7308080808",
            dec13Ms, 1, false);
        var nov13DateOnly = new Ledger.Message("HDFCBK",
            "INR 250.00 debited from A/c XX1234 on 13-Nov-26 to TEA SHOP",
            dec13Ms, 1, false);
        assert Trip.effectiveInstant(nov13Delayed, ist).atZone(ist).toLocalDate().equals(java.time.LocalDate.of(2026, 11, 13))
            : "SMS with 2026-11-13:13:29:01 body timestamp must resolve to Nov 13 even when received on Dec 13";
        assert Trip.effectiveInstant(nov13DateOnly, ist).atZone(ist).toLocalDate().equals(java.time.LocalDate.of(2026, 11, 13))
            : "SMS with date-only on 13-Nov-26 must resolve to Nov 13 even when received on Dec 13";
        var novYm = YearMonth.of(2026, 11);
        var delayedLedger = SpendingLedger.build(List.of(nov13Delayed, nov13DateOnly), daily, FinanceAdjustments.EMPTY, java.util.Collections.emptyMap(), null, null, true, ist, now1);
        assert delayedLedger.categoryTotals(novYm, ist).values().stream().reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)
            .compareTo(new java.math.BigDecimal("825")) == 0
            : "Delayed Nov 13 SMS spend must roll into Nov categoryTotals";
        assert delayedLedger.categoryTotals(dec, ist).isEmpty()
            : "Delayed Nov 13 SMS spend must not leak into Dec categoryTotals";
        assert delayedLedger.spendDays(ist).equals(Set.of(java.time.LocalDate.of(2026, 11, 13)))
            : "Delayed Nov 13 SMS spendDays must resolve to Nov 13";
        assert java.time.Instant.ofEpochMilli(ParsedSmsIndex.parse(nov13Delayed, daily, FinanceAdjustments.EMPTY, ist, ParsedSmsIndex.PARSER_VERSION, 1).date())
            .atZone(ist).toLocalDate().equals(java.time.LocalDate.of(2026, 11, 13))
            : "ParsedSmsIndex must store effective Nov 13 transaction timestamp";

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

    private static void testThirtyThousandIndexedAccountsGoldenParity() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        java.time.LocalDate today = java.time.LocalDate.of(2026, 12, 5);
        long nowMs = today.atTime(15, 0).atZone(ist).toInstant().toEpochMilli();
        DailyLedger daily = DailyLedger.EMPTY
            .with("cardclose:HDFC Bank|9084", "19")
            .with("carddue:HDFC Bank|9084", "8")
            .with("cardlimit:HDFC Bank|9084", "200000");

        // Build 30,000 realistic multi-account, multi-card SMS messages across 62 days.
        int count = 30_000;
        var all = new ArrayList<Ledger.Message>(count);
        for (int i = 0; i < count; i++) {
            long ts = nowMs - (long) (count - 1 - i) * 180_000L; // ascending over ~62.5 days
            int mod = i % 20;
            String sender;
            String body;
            if (mod < 7) {
                sender = "VM-HDFCBK";
                long amt = 100 + (i % 15) * 50L;
                long bal = 50_000 + (i % 200) * 100L;
                body = "Rs. " + amt + ".00 debited from a/c XX1234 via UPI to SWIGGY Ref "
                    + (100000000000L + i) + ". Avl Bal Rs. " + bal + ".00";
            } else if (mod < 11) {
                sender = "AD-ICICIB";
                long amt = 150 + (i % 12) * 75L;
                long bal = 30_000 + (i % 150) * 100L;
                body = "ICICI Bank Acct XX5678 debited for Rs " + amt + ".00; AMAZON credited. Ref "
                    + (200000000000L + i) + ". Avl Bal Rs " + bal + ".00";
            } else if (mod < 15) {
                sender = (i % 2 == 0) ? "VM-HDFCBK" : "VK-AXISBK";
                String cardPhrase = (i % 2 == 0)
                    ? "HDFC Bank Credit Card xx9084"
                    : "Axis Bank Credit Card no. XX4321";
                long amt = 250 + (i % 20) * 110L;
                long avl = 180_000 - (i % 50) * 500L;
                body = "INR " + amt + ".00 spent on " + cardPhrase + " at BIGBASKET. Avl Lmt INR " + avl + ".00";
            } else if (mod == 15) {
                sender = "VM-HDFCBK";
                body = "Your a/c XX1234 is credited with INR 12000.00 by SALARY. Avl Bal INR 62000.00";
            } else if (mod == 16) {
                sender = "VM-HDFCBK";
                body = "HDFC Bank Credit Card xx9084 statement has been generated. Total amount due INR 14500.00. Avl Limit INR 185500.00";
            } else {
                sender = "AD-PROMO";
                body = (100000 + i) + " is your promo code #" + i;
            }
            all.add(new Ledger.Message(sender, body, ts, 1, false));
        }
        // Append deterministic post-snapshot movements, HDFC daily report, and card repayment.
        all.add(new Ledger.Message("VM-HDFCBK",
            "Available Balance in HDFC Bank A/c XX1234 as on yesterday : 04-Dec-26 is INR 59800.00",
            nowMs - 3_600_000L, 1, false));
        all.add(new Ledger.Message("VM-HDFCBK",
            "Payment of INR 2500.00 received towards your HDFC Bank Credit Card xx9084. Avl Limit INR 188000.00",
            nowMs - 1_800_000L, 1, false));

        var financial = ParsedSmsIndex.filterFinancial(all);
        var fullBalances = BankBalances.history(financial, ist, daily);
        var fullCards = CardAccounts.index(financial, ist, FinanceAdjustments.EMPTY, daily);

        // Simulate indexed Room SQL + targeted-blob projection on the exact same 30,000 SMS.
        var parsedRows = new ArrayList<ParsedSmsIndex.Row>(financial.size());
        var byFp = new HashMap<String, Ledger.Message>(financial.size());
        for (var m : financial) {
            var r = ParsedSmsIndex.parse(m, daily, FinanceAdjustments.EMPTY, ist, ParsedSmsIndex.PARSER_VERSION, 1);
            parsedRows.add(r);
            byFp.put(r.fingerprint(), m);
        }

        var bankSeeds = new ArrayList<BankBalances.IndexedSnapshot>();
        var perAcctMax = new HashMap<String, Long>();
        var perLabelMax = new HashMap<String, Long>();
        var bankDecode = new ArrayList<Ledger.Message>();
        for (var r : parsedRows) {
            if (r.balancePaise() != null && r.bank() != null) {
                String lbl = r.accountLabel();
                String suffix = (lbl != null && lbl.contains(" •••• ")) ? lbl.substring(lbl.lastIndexOf(" •••• ") + 6) : "";
                bankSeeds.add(new BankBalances.IndexedSnapshot(
                    r.fingerprint(), r.bank(), suffix, CategorySplit.rupees(r.balancePaise()), r.date(), r.balanceDailyReport()));
                perAcctMax.merge(r.bank() + "|" + suffix, r.date(), Math::max);
                if (lbl != null) perLabelMax.merge(lbl, r.date(), Math::max);
            }
        }
        for (var s : bankSeeds) {
            long maxTs = perAcctMax.getOrDefault(s.bank() + "|" + s.suffix(), 0L);
            if (s.dailyReport() || s.received() >= maxTs - 2L * 86_400_000L) {
                bankDecode.add(byFp.get(s.fingerprint()));
            }
        }
        for (var r : parsedRows) {
            if (r.accountLabel() != null && r.bank() != null) {
                long maxTs = perLabelMax.getOrDefault(r.accountLabel(), Long.MAX_VALUE);
                if (r.date() >= maxTs - 3L * 86_400_000L && r.balancePaise() == null) {
                    bankDecode.add(byFp.get(r.fingerprint()));
                }
            }
        }
        var indexedBalances = BankBalances.historyIndexed(bankSeeds, bankDecode, ist, daily);

        // Card selection (newest 10 BILL/notice + newest 20 DEBIT + all TRANSFER/REFUND per card).
        parsedRows.sort(java.util.Comparator.comparingLong(ParsedSmsIndex.Row::date).reversed()
            .thenComparing(ParsedSmsIndex.Row::fingerprint));
        var cardDecoded = new ArrayList<Ledger.Message>();
        var cardDecodedSet = new HashSet<String>();
        var debitsCount = new HashMap<String, Integer>();
        var billsCount = new HashMap<String, Integer>();
        var olderCardDebits = new ArrayList<CardAccounts.IndexedCardDebit>();
        for (var r : parsedRows) {
            if (r.bank() == null || (!r.creditCard() && !(r.cardLast4() != null && (r.kind() == 3 || r.kind() == 4 || r.kind() == 5)))) {
                continue;
            }
            String sfx = r.cardLast4() == null ? "" : r.cardLast4();
            String cKey = r.bank() + "|" + sfx;
            if (r.kind() == 3 || r.kind() == 4) {
                if (cardDecodedSet.add(r.fingerprint())) cardDecoded.add(byFp.get(r.fingerprint()));
            } else if (r.kind() == 1) {
                int c = debitsCount.getOrDefault(cKey, 0);
                if (c < 20) {
                    debitsCount.put(cKey, c + 1);
                    if (cardDecodedSet.add(r.fingerprint())) cardDecoded.add(byFp.get(r.fingerprint()));
                } else {
                    olderCardDebits.add(new CardAccounts.IndexedCardDebit(
                        r.fingerprint(), r.date(), CategorySplit.rupees(r.amountPaise()),
                        new CardAccounts.Id(r.bank(), sfx), r.creditCard(), FlowType.SPEND.name().equals(r.flowType())));
                }
            } else {
                int b = billsCount.getOrDefault(cKey, 0);
                if (b < 10) {
                    billsCount.put(cKey, b + 1);
                    if (cardDecodedSet.add(r.fingerprint())) cardDecoded.add(byFp.get(r.fingerprint()));
                }
            }
        }
        var indexedCards = CardAccounts.indexIndexed(olderCardDebits, cardDecoded, ist, FinanceAdjustments.EMPTY, daily);

        assert fullBalances.size() == indexedBalances.size() : "30k bank account count mismatch";
        for (int i = 0; i < fullBalances.size(); i++) {
            var a = fullBalances.get(i);
            var b = indexedBalances.get(i);
            assert a.latest().bank().equals(b.latest().bank()) && a.latest().account().equals(b.latest().account());
            assert a.latest().amount().compareTo(b.latest().amount()) == 0 : "30k latest amount mismatch";
            assert a.estimate().amount().compareTo(b.estimate().amount()) == 0 : "30k estimate amount mismatch";
            assert a.estimate().movements() == b.estimate().movements() : "30k estimate movement count mismatch";
            assert a.points().size() == b.points().size() : "30k bank chart points count mismatch";
        }
        assert fullCards.size() == indexedCards.size() : "30k card count mismatch";
        for (int i = 0; i < fullCards.size(); i++) {
            var a = fullCards.get(i);
            var b = indexedCards.get(i);
            assert a.id().equals(b.id()) : "30k card order/id mismatch";
            assert a.spending().equals(b.spending()) : "30k monthly card spending mismatch for " + a.id();
            assert (a.statement() == null) == (b.statement() == null)
                && (a.statement() == null || a.statement().amount().compareTo(b.statement().amount()) == 0)
                : "30k card statement mismatch";
            assert (a.available() == null) == (b.available() == null)
                && (a.available() == null || a.available().amount().compareTo(b.available().amount()) == 0)
                : "30k card available mismatch";
            assert a.payments().size() == b.payments().size() : "30k card payments count mismatch";
            assert a.recent().size() == b.recent().size() : "30k card recent count mismatch";
        }

        // Indexed recent map vs full scan prepareAccounts golden comparison on 30,000 SMS.
        var sortedFinancialDesc = new ArrayList<Ledger.Message>(financial);
        sortedFinancialDesc.sort(java.util.Comparator.comparingLong((Ledger.Message m) -> m.date).reversed());
        var indexedRecentByLabel = new HashMap<String, List<Ledger.Message>>();
        for (var r : parsedRows) {
            if (r.accountLabel() != null && r.kind() > 0 && r.kind() < 5) {
                var list = indexedRecentByLabel.computeIfAbsent(r.accountLabel(), ignored -> new ArrayList<>(10));
                if (list.size() < 10) list.add(byFp.get(r.fingerprint()));
            }
        }
        AccountsModel.CardPrefReader prefs = new AccountsModel.CardPrefReader() {
            @Override public boolean hidden(CardAccounts.Id id) { return false; }
            @Override public boolean configured(CardAccounts.Id id) { return "9084".equals(id.lastFour()); }
            @Override public int closeDay(CardAccounts.Id id) { return 19; }
            @Override public int dueDay(CardAccounts.Id id) { return 8; }
            @Override public String limit(CardAccounts.Id id) { return "9084".equals(id.lastFour()) ? "200000" : ""; }
            @Override public String budget(CardAccounts.Id id) { return ""; }
        };
        var oldPrepared = AccountsModel.prepareAccounts(
            fullBalances, fullCards, sortedFinancialDesc, daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, nowMs);
        var newPrepared = AccountsModel.prepareAccounts(
            indexedBalances, indexedCards, indexedRecentByLabel, Collections.emptyList(),
            daily, FinanceAdjustments.EMPTY, prefs, a -> null, true, ist, today, nowMs);
        assert oldPrepared.contentSignature() == newPrepared.contentSignature()
            : "30k AccountsPrepared contentSignature must match identically between full scan and indexed projection";
    }
}
