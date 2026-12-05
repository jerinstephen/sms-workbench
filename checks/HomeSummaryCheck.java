package app.smsworkbench;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

public final class HomeSummaryCheck {
    private static void assertPaiseEqual(BigDecimal a, BigDecimal b, String label) {
        if (a == null && b == null) return;
        if (a == null || b == null || a.compareTo(b) != 0) {
            throw new AssertionError(label + ": expected " + a + " but got " + b);
        }
    }

    public static void main(String[] args) throws Exception {
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        LocalDate today = LocalDate.of(2026, 11, 30);
        long baseMs = today.atStartOfDay(zone).toInstant().toEpochMilli();

        var m1 = new Ledger.Message("SYNTH-HDFCBK",
            "Amt Sent Rs.450.00 From HDFCBK A/C *1234 To Sample Cafe via UPI Ref 1000000001. Avl Bal Rs.50000.00",
            baseMs - 86_400_000L * 2, 1, false, "Food");

        var m2Base = new Ledger.Message("SYNTH-ICICIB",
            "Amt Sent Rs.1000.00 From ICICIB A/C *5678 To Fictional Mart via UPI Ref 1000000002. Avl Bal Rs.25000.00",
            baseMs - 86_400_000L, 1, false);
        var splits = List.of(
            new CategorySplit.Part("Groceries", 70000L),
            new CategorySplit.Part("Household", 30000L)
        );
        var m2 = new Ledger.Message(m2Base.sender, m2Base.body, m2Base.date, m2Base.type, false, null, splits);

        var m3 = new Ledger.Message("SYNTH-AXISBK",
            "Amt Sent Rs.500.00 From AXISBK A/C *9999 To Demo Transit via UPI Ref 1000000003. Avl Bal Rs.15000.00",
            baseMs, 1, false, Ledger.EXCLUDED);

        var m4 = new Ledger.Message("SYNTH-HDFCCC",
            "Spent Rs.1200.00 on Credit Card xx8899 at Test Grocers on 29-11-26. Avl Lmt Rs.80000.00",
            baseMs - 86_400_000L, 1, false, "Groceries");

        var m5 = new Ledger.Message("SYNTH-HDFCBK",
            "Amt Sent Rs.1200.00 From HDFCBK A/C *1234 To HDFC Credit Card Bill Payment Ref 1000000005. Avl Bal Rs.48800.00",
            baseMs, 1, false);

        var m6 = new Ledger.Message("SYNTH-HDFCBK",
            "Rs.45000.00 credited to A/C *1234 via NEFT from Fictional Payroll Ref 20000001. Avl Bal Rs.93800.00",
            baseMs - 86_400_000L * 5, 1, false);

        List<Ledger.Message> all = List.of(m1, m2, m3, m4, m5, m6);
        DailyLedger daily = DailyLedger.EMPTY
            .with("cat:" + m5.fingerprint(), Ledger.EXCLUDED);
        FinanceAdjustments adj = new WorkbenchData(new Archive.State(all, Collections.emptySet()), Collections.emptyList(), daily).adjustments();

        var financial = ParsedSmsIndex.filterFinancial(all);
        Map<YearMonth, Map<String, BigDecimal>> totals = new TreeMap<>();
        for (var m : financial) {
            var parts = daily.allocations(adj, m);
            if (parts.isEmpty()) continue;
            var ym = YearMonth.from(java.time.Instant.ofEpochMilli(m.date).atZone(zone));
            var buckets = totals.computeIfAbsent(ym, k -> new HashMap<>());
            parts.forEach((k, v) -> buckets.merge(k, v, BigDecimal::add));
        }
        var analytics = MonthAnalytics.index(financial, zone, adj);
        var balances = BankBalances.history(financial, zone);
        var cards = CardAccounts.index(financial, zone, adj);
        var plan = PaydayPlan.today(daily, financial, adj, today, zone, balances);

        int rulesBefore = ParsedSmsIndex.rulesVersion(daily, adj, true);
        var summary = new HomeSummaryCodec.Summary(
            HomeSummaryCodec.SCHEMA_VERSION, 42L, 7L, ParsedSmsIndex.PARSER_VERSION, rulesBefore,
            System.currentTimeMillis(), today, all.size(), 1, daily, adj, totals, analytics, balances, cards, plan
        );

        byte[] encoded = HomeSummaryCodec.encode(summary);
        long crc = HomeSummaryCodec.crc32(encoded);
        var decoded = HomeSummaryCodec.decode(encoded);

        // Bank alerts can report a balance without giving a statement or transaction date.
        var undated = new BankBalances.Snapshot("Synthetic Bank", "1234", BigDecimal.TEN, baseMs, null, false, baseMs);
        var history = new BankBalances.History(undated, List.of(new BankBalances.Point(today, undated)),
            new BankBalances.Estimate(BigDecimal.TEN, 0, baseMs));
        var undatedSummary = new HomeSummaryCodec.Summary(summary.schemaVersion(), 42L, 7L, summary.parserVersion(),
            rulesBefore, baseMs, today, all.size(), 1, daily, adj, totals, analytics, List.of(history), cards, plan);
        assert HomeSummaryCodec.decode(HomeSummaryCodec.encode(undatedSummary)).balances().equals(List.of(history));

        assert decoded.dataRevision() == 42L;
        assert decoded.inboxRevision() == 7L;
        assert decoded.messageCount() == all.size();
        assert decoded.totals().keySet().equals(totals.keySet());
        for (var ym : totals.keySet()) {
            var origMap = totals.get(ym);
            var decMap = decoded.totals().get(ym);
            assert origMap.keySet().equals(decMap.keySet());
            for (var cat : origMap.keySet()) {
                assertPaiseEqual(origMap.get(cat), decMap.get(cat), "total[" + ym + "][" + cat + "]");
            }
        }
        for (var ym : analytics.keySet()) {
            var a = analytics.get(ym);
            var b = decoded.analytics().get(ym);
            assertPaiseEqual(a.total.income, b.total.income, "income");
            assertPaiseEqual(a.total.expenses, b.total.expenses, "expenses");
            assertPaiseEqual(a.total.repayments, b.total.repayments, "repayments");
            assertPaiseEqual(a.total.bankIn, b.total.bankIn, "bankIn");
            assertPaiseEqual(a.total.bankOut, b.total.bankOut, "bankOut");
            assert a.incomeCount == b.incomeCount;
            assert a.expenseCount == b.expenseCount;
        }
        assert decoded.balances().size() == balances.size();
        for (int i = 0; i < balances.size(); i++) {
            assertPaiseEqual(balances.get(i).estimate().amount(), decoded.balances().get(i).estimate().amount(), "balance");
        }
        assert decoded.cards().size() == cards.size();
        assertPaiseEqual(plan.dayBudget(), decoded.plan().dayBudget(), "dayBudget");
        assertPaiseEqual(plan.left(), decoded.plan().left(), "left");
        assertPaiseEqual(plan.spent(), decoded.plan().spent(), "spent");

        // Verify category / rules invalidation:
        // 1. Category change updates DailyLedger & bumps dataRevision (checked via encode diff & revision)
        DailyLedger changedDaily = daily.with("cat:" + m1.fingerprint(), "Shopping");
        assert !Arrays.equals(daily.encode(), changedDaily.encode()) : "DailyLedger must change when category changes";
        // 2. Rules/auto-categorize change updates rulesVersion
        int rulesAfter = ParsedSmsIndex.rulesVersion(changedDaily, adj, false);
        assert rulesAfter != rulesBefore : "rulesVersion must change when auto-categorize rules change";

        // Verify corruption detection
        byte[] corrupted = Arrays.copyOf(encoded, encoded.length);
        corrupted[0] ^= 0x55;
        assert HomeSummaryCodec.crc32(corrupted) != crc : "CRC32 must detect corruption";
        boolean threw = false;
        try { HomeSummaryCodec.decode(corrupted); } catch (Exception expected) { threw = true; }
        assert threw : "Corrupted summary payload must throw on decode";

        // Verify cached merchant extraction and ParsedSmsIndex merchantDisplay parity
        for (var m : all) {
            String raw = CategoryReview.merchant(m.body);
            String cached = CategoryReview.merchant(m);
            assert raw.equals(cached) : "Cached merchant mismatch: " + raw + " vs " + cached;
            assert m.payee().equals(VendorExtractor.extract(m.body)) : "Cached payee mismatch";
            var parsedRow = ParsedSmsIndex.parse(m, daily, adj, zone, ParsedSmsIndex.PARSER_VERSION, rulesBefore);
            if (parsedRow.financial()) {
                assert raw.equals(parsedRow.merchantDisplay()) : "Parsed merchantDisplay mismatch: " + raw + " vs " + parsedRow.merchantDisplay();
                assert DailyLedger.key(raw).equals(parsedRow.merchant()) : "Parsed merchant key mismatch";
            }
        }
        var batch = new ReviewBatch(all, daily, adj);
        var usage = ReviewBatch.categoryUsage(all, daily, adj);
        assert usage.getOrDefault("Groceries", 0) >= 1 : "categoryUsage should include Groceries";
        assert batch.groups(daily, adj) != null;

        var actionSummary = new HomeActionSummary(17, 8, java.util.List.of(
            new HomeActionSummary.Commitment("Fictional EMI", 125099, java.time.LocalDate.of(2026, 12, 6))));
        var actionRoundTrip = HomeActionSummary.decode(actionSummary.encode());
        assert actionRoundTrip.equals(actionSummary) : "Action summary preserves exact paise, count, date, and revision";
        byte[] damagedActions = actionSummary.encode(); damagedActions[3] = 99;
        try { HomeActionSummary.decode(damagedActions); throw new AssertionError("Invalid action schema accepted"); }
        catch (java.io.IOException expected) { }

        System.out.println("HomeSummaryCheck passed: exact paise parity, category invalidation, corruption detection, and merchant cache parity.");
    }
}
