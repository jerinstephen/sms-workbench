package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class PerfCheck {
    static List<Ledger.Message> generate30k(long baseMillis) {
        var list = new ArrayList<Ledger.Message>(30_000);
        for (int i = 0; i < 30_000; i++) {
            long ts = baseMillis - i * 180_000L;
            int mod = i % 10;
            String sender;
            String body;
            if (mod == 0) {
                sender = "HDFCBK";
                body = "INR " + (100 + (i % 900)) + " debited via UPI to SWIGGY" + (i % 20) + " on " + (i % 28 + 1) + "-11-26. Avl Bal INR 4800.00";
            } else if (mod == 1) {
                sender = "HDFCBK";
                body = "INR " + (250 + (i % 1500)) + " spent on Credit Card XX9084 at AMAZON" + (i % 15) + ".";
            } else if (mod == 2) {
                sender = "LOGIN";
                body = "OTP: " + (100000 + (i % 899999)) + " for your login. Do not share.";
            } else if (mod == 3) {
                sender = "SHOP";
                body = "Flash sale! Get 20% discount with coupon SAVE20 today only.";
            } else {
                sender = "Friend" + (i % 50);
                body = "Hey, let us meet around " + (i % 12 + 1) + " pm near the metro station #" + i;
            }
            list.add(new Ledger.Message(sender, body, ts, 1, false));
        }
        return list;
    }

    public static void main(String[] args) throws Exception {
        var zone = ZoneOffset.UTC;
        var today = LocalDate.of(2026, 11, 29);
        long midday = today.atTime(12, 0).toInstant(zone).toEpochMilli();
        var items = generate30k(midday);
        var adjusted = FinanceAdjustments.EMPTY;
        var daily = DailyLedger.EMPTY;

        // Encode/Decode 30,000 individual rows (simulating parts table)
        long t0 = System.nanoTime();
        var encoded = new ArrayList<byte[]>(30_000);
        for (var m : items) {
            encoded.add(Archive.encodeRows(new Archive.State(Collections.singletonList(m), Collections.emptySet())));
        }
        long tEncode = System.nanoTime();
        var decoded = new ArrayList<Ledger.Message>(30_000);
        for (var b : encoded) {
            decoded.add(Archive.decodeRows(b).messages().get(0));
        }
        long tDecode = System.nanoTime();

        // 5 InboxData passes + ReviewBatch
        long p1 = System.nanoTime();
        var totals = new TreeMap<YearMonth, Map<String, BigDecimal>>();
        for (var m : decoded) {
            var parts = daily.allocations(adjusted, m);
            if (parts.isEmpty()) continue;
            var period = YearMonth.from(Instant.ofEpochMilli(m.date).atZone(zone));
            var buckets = totals.computeIfAbsent(period, k -> new HashMap<>());
            parts.forEach((k, v) -> buckets.merge(k, v, BigDecimal::add));
        }
        long p2 = System.nanoTime();
        var analytics = MonthAnalytics.index(decoded, zone, adjusted);
        long p3 = System.nanoTime();
        var balances = BankBalances.history(decoded, zone);
        long p4 = System.nanoTime();
        var plan = PaydayPlan.today(daily, decoded, adjusted, today, zone, balances);
        long p5 = System.nanoTime();
        var cards = CardAccounts.index(decoded, zone, adjusted);
        long p6 = System.nanoTime();
        var review = new ReviewBatch(decoded, daily, adjusted);
        long p7 = System.nanoTime();

        System.out.printf(Locale.ENGLISH,
            "30k Baseline (ms): encode=%.1f decode_plain=%.1f totals=%.1f analytics=%.1f balances=%.1f payday=%.1f cards=%.1f review=%.1f total_compute=%.1f%n",
            (tEncode - t0) / 1e6,
            (tDecode - tEncode) / 1e6,
            (p2 - p1) / 1e6,
            (p3 - p2) / 1e6,
            (p4 - p3) / 1e6,
            (p5 - p4) / 1e6,
            (p6 - p5) / 1e6,
            (p7 - p6) / 1e6,
            (p7 - p1) / 1e6);

        // Optimized path: pre-classified financial subset (from parsed_sms WHERE financial = 1) + deferred ReviewBatch
        long f0 = System.nanoTime();
        var financial = ParsedSmsIndex.filterFinancial(decoded);
        long f1 = System.nanoTime();
        var optTotals = new TreeMap<YearMonth, Map<String, BigDecimal>>();
        for (var m : financial) {
            var parts = daily.allocations(adjusted, m);
            if (parts.isEmpty()) continue;
            var period = YearMonth.from(Instant.ofEpochMilli(m.date).atZone(zone));
            var buckets = optTotals.computeIfAbsent(period, k -> new HashMap<>());
            parts.forEach((k, v) -> buckets.merge(k, v, BigDecimal::add));
        }
        long f2 = System.nanoTime();
        var optAnalytics = MonthAnalytics.index(financial, zone, adjusted);
        long f3 = System.nanoTime();
        var optBalances = BankBalances.history(financial, zone);
        long f4 = System.nanoTime();
        var optPlan = PaydayPlan.today(daily, financial, adjusted, today, zone, optBalances);
        long f5 = System.nanoTime();
        var optCards = CardAccounts.index(financial, zone, adjusted);
        long f6 = System.nanoTime();
        var optReview = new ReviewBatch(financial, daily, adjusted);
        long f7 = System.nanoTime();

        var preparedLedger = SpendingLedger.build(financial, daily, adjusted, null, null, null, true, zone, midday);
        assert preparedLedger.usesDefaultRules();
        long reuseStart = System.nanoTime();
        var reusedPlan = PaydayPlan.today(daily, financial, adjusted, today, zone, optBalances, preparedLedger);
        long reuseEnd = System.nanoTime();
        assert optPlan.equals(reusedPlan) : "Payday changed when reusing the financial ledger";
        var groups = new TreeMap<YearMonth, List<Ledger.Message>>();
        for (var m : financial) {
            var key = YearMonth.from(Trip.effectiveInstant(m, zone).atZone(zone));
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(m);
        }
        for (var group : groups.entrySet()) {
            var indexed = preparedLedger.messagesInMonth(group.getKey(), zone);
            assert indexed.equals(group.getValue()) : "Month membership or order changed";
            assert indexed == preparedLedger.messagesInMonth(group.getKey(), zone) : "Repeated month lookup rebuilt rows";
        }
        System.out.printf(Locale.ENGLISH, "30k payday with existing ledger (ms): %.1f%n", (reuseEnd - reuseStart) / 1e6);

        // Correctness assertions: cached/filtered == fresh
        assert optTotals.equals(totals) : "Totals mismatch";
        assert optAnalytics.keySet().equals(analytics.keySet()) : "Analytics months mismatch";
        for (var ym : analytics.keySet()) {
            assert optAnalytics.get(ym).total.expenses.compareTo(analytics.get(ym).total.expenses) == 0 : "Expenses mismatch for " + ym;
            assert optAnalytics.get(ym).total.income.compareTo(analytics.get(ym).total.income) == 0 : "Income mismatch for " + ym;
        }
        assert optBalances.size() == balances.size() : "Balances size mismatch";
        assert optPlan.dayBudget().compareTo(plan.dayBudget()) == 0 : "Payday plan mismatch";
        assert optCards.size() == cards.size() : "Cards size mismatch";
        assert optReview.pending.size() == review.pending.size() : "Review batch mismatch";

        // Incremental == full rebuild check
        var extra = new Ledger.Message("HDFCBK", "INR 500 debited via UPI to Cafe.", midday + 1000, 1, false);
        var fullList = new ArrayList<>(decoded);
        fullList.add(extra);
        var fullFin = ParsedSmsIndex.filterFinancial(fullList);
        var incFin = new ArrayList<>(financial);
        if (ParsedSmsIndex.isFinancial(extra)) incFin.add(extra);
        assert fullFin.size() == incFin.size() : "Incremental financial filter mismatch";

        System.out.printf(Locale.ENGLISH,
            "30k Optimized (ms): financial_count=%d filter=%.1f totals=%.1f analytics=%.1f balances=%.1f payday=%.1f cards=%.1f critical_path=%.1f deferred_review=%.1f%n",
            financial.size(),
            (f1 - f0) / 1e6,
            (f2 - f1) / 1e6,
            (f3 - f2) / 1e6,
            (f4 - f3) / 1e6,
            (f5 - f4) / 1e6,
            (f6 - f5) / 1e6,
            (f6 - f1) / 1e6,
            (f7 - f6) / 1e6);

        var derivedRows = new ArrayList<ParsedSmsIndex.Row>(financial.size());
        for (var m : financial) derivedRows.add(ParsedSmsIndex.parse(m, daily, adjusted, zone, 1, 1));
        long i0 = System.nanoTime();
        var iCmp = DerivedInsights.compareMonths(derivedRows, YearMonth.from(today), zone);
        var iTop = DerivedInsights.topMerchants(derivedRows, YearMonth.from(today), zone, 5);
        var iInc = DerivedInsights.detectIncome(derivedRows, zone);
        var iHab = DerivedInsights.habitTimeInsight(derivedRows, today, zone);
        long i1 = System.nanoTime();
        System.out.printf(Locale.ENGLISH, "30k DerivedInsights (ms): %.1f (top=%d)%n", (i1 - i0) / 1e6, iTop.size());
        assert iCmp != null && iInc != null && iHab != null;
        assert analytics.size() > 0 && plan != null && cards.size() >= 0 && review.pending.size() >= 0;
    }
}
