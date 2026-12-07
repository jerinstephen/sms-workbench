package app.smsworkbench;
import app.smsworkbench.domain.text.SmsNumbers;

import app.smsworkbench.core.format.MoneyFormat;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class RedesignPhase1Check {
    private static void assertEq(Object actual, Object expected, String label) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError(label + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void assertMoney(BigDecimal actual, String expected, String label) {
        if (actual == null || actual.compareTo(new BigDecimal(expected)) != 0) {
            throw new AssertionError(label + ": expected " + expected + " but got " + actual);
        }
    }

    public static void main(String[] args) throws Exception {
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        LocalDate today = LocalDate.of(2026, 12, 3);
        long nowMs = today.atTime(15, 0).atZone(zone).toInstant().toEpochMilli();
        long today1107 = today.atTime(11, 7).atZone(zone).toInstant().toEpochMilli();
        long yesterday1400 = today.minusDays(1).atTime(14, 0).atZone(zone).toInstant().toEpochMilli();

        // 1. MoneyFormat checks (Indian digit grouping, compact vs longForm)
        assertEq(MoneyFormat.compact(new BigDecimal("72324.11")), "₹72,324.11", "MoneyFormat.compact decimals");
        assertEq(MoneyFormat.compact(new BigDecimal("29435.00")), "₹29,435", "MoneyFormat.compact whole");
        assertEq(MoneyFormat.whole(new BigDecimal("1090.18")), "₹1,090", "MoneyFormat.whole");
        assertEq(MoneyFormat.longForm(new BigDecimal("123456")), "₹1,23,456.00", "MoneyFormat.longForm");
        assertEq(MoneyFormat.signedCompact(new BigDecimal("-500")), "−₹500", "MoneyFormat.signedCompact");

        // 2. Pace calculation: balance 72,324.11, reserved 42,889, 27 days -> free 29,435.11, pace ~1090, spent 649 -> left ~441
        var spendToday = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.649.00 From HDFCBK A/C *6897 To Swiggy via UPI Ref 9001. Avl Bal Rs.72324.11",
            today1107, 1, false, "Food");
        var paceLedger = DailyLedger.EMPTY
            .with("payday:date", today.plusDays(27).toString())
            .with("payday:bills", "42889")
            .with("payday:goal", "0");
        var histories = BankBalances.history(List.of(spendToday), zone, paceLedger);
        var spending = SpendingLedger.build(List.of(spendToday), paceLedger, FinanceAdjustments.EMPTY,
            null, null, null, true, zone, nowMs);
        var snap = PaydayPlan.pace(paceLedger, spending, today, zone, histories, null);
        assert snap.hasPayday();
        assert snap.daysLeft() == 27;
        assertMoney(snap.currentBalance(), "72324.11", "pace balance");
        assertMoney(snap.freeMoney(), "29435.11", "pace free");
        assertEq(MoneyFormat.whole(snap.pace()), "₹1,090", "pace per day");
        assertMoney(snap.spentToday(), "649.00", "pace spentToday");
        assertEq(MoneyFormat.whole(snap.leftToday()), "₹441", "pace leftToday");

        // Edge cases: reserved > balance (free capped at 0), payday today (hasPayday false), over-pace negative leftToday
        var clampedLedger = paceLedger.with("payday:bills", "100000");
        var clamped = PaydayPlan.pace(clampedLedger, spending, today, zone, histories, null);
        assertMoney(clamped.freeMoney(), "0", "clamped free");
        assertMoney(clamped.pace(), "0", "clamped pace");
        assert clamped.leftToday().compareTo(new BigDecimal("-649.00")) == 0;
        var paydayToday = PaydayPlan.pace(paceLedger, spending, today.plusDays(27), zone, histories, null);
        assert !paydayToday.hasPayday();

        // 3. FlowType exclusions EVERYWHERE (TRANSFER, EXCLUDED, NOT_ME excluded from every aggregate)
        var swiggy1 = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.500.00 From HDFCBK A/C *6897 To Cafe via UPI Ref 9002.",
            today1107 - 60_000L, 1, false, "Food");
        var rentTransfer = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.1000.00 From HDFCBK A/C *6897 To Rahul via UPI Ref 9003.",
            yesterday1400, 1, false, "Shopping");
        var excludedTx = new Ledger.Message("HDFCBK",
            "Amt Sent Rs.700.00 From HDFCBK A/C *6897 To Bookstore via UPI Ref 9004.",
            yesterday1400 - 3_600_000L, 1, false, "Education");
        var fraudTx = new Ledger.Message("HDFCBK",
            "INR 2000.00 spent on Credit Card xx8899 at UNKNOWN on 02-12-26. Not you? Call 18002586161.",
            yesterday1400 - 7_200_000L, 1, false, "Other");
        var salary = new Ledger.Message("HDFCBK",
            "Rs.50000.00 credited to A/C *6897 Salary Ref 9005. Avl Bal Rs.100000.00",
            yesterday1400 - 3_600_000L, 1, false);

        List<Ledger.Message> allMsgs = List.of(swiggy1, rentTransfer, excludedTx, fraudTx, salary);
        DailyLedger flowDaily = DailyLedger.EMPTY
            .with("payday:date", today.plusDays(10).toString())
            .with("flow:" + rentTransfer.fingerprint(), FlowType.TRANSFER.name())
            .with("flowsrc:" + rentTransfer.fingerprint(), FlowTypeSource.USER.name())
            .with("flow:" + excludedTx.fingerprint(), FlowType.EXCLUDED.name())
            .with("flowsrc:" + excludedTx.fingerprint(), FlowTypeSource.USER.name())
            .with("flow:" + fraudTx.fingerprint(), FlowType.NOT_ME.name())
            .with("flowsrc:" + fraudTx.fingerprint(), FlowTypeSource.USER.name());

        var wbData = new WorkbenchData(new Archive.State(allMsgs, Set.of()), List.of(), flowDaily);
        var sl = SpendingLedger.build(allMsgs, flowDaily, FinanceAdjustments.EMPTY, null, null, null, true, zone, nowMs);
        assert sl.spendBetween(0, nowMs + 86_400_000L) == 50_000L : "SpendingLedger total";
        assertEq(sl.spendDays(zone), Set.of(today), "SpendingLedger spendDays");
        assert Ledger.expense(rentTransfer, flowDaily) == null;
        assert Ledger.expense(excludedTx, flowDaily) == null;
        assert Ledger.expense(fraudTx, flowDaily) == null;
        assertMoney(Ledger.expense(swiggy1, flowDaily), "500.00", "Ledger.expense(swiggy1, daily)");

        var ma = MonthAnalytics.index(allMsgs, zone, FinanceAdjustments.EMPTY, flowDaily).get(YearMonth.from(today));
        assertMoney(ma.total.expenses, "500.00", "MonthAnalytics expenses");
        assertMoney(ma.total.income, "50000.00", "MonthAnalytics income");
        assertEq(Awareness.monthTotals(wbData, swiggy1, zone).get("Food"), new BigDecimal("500.00"), "Awareness monthTotals");
        assertMoney(DailyWidgetTotals.from(wbData, today.minusDays(1), zone, FinanceAdjustments.EMPTY).card(), "0", "DailyWidgetTotals yesterday card");
        var wsi = WidgetSpendingInsights.from(wbData, FinanceAdjustments.EMPTY, today, zone);
        assertMoney(wsi.today(), "500.00", "WidgetSpendingInsights today");
        assertMoney(wsi.yesterday(), "0", "WidgetSpendingInsights yesterday");
        var cards = CardAccounts.index(allMsgs, zone, FinanceAdjustments.EMPTY, flowDaily);
        assert cards.size() == 1 && cards.get(0).spending().isEmpty() : "NOT_ME card tx excluded from CardAccounts.spending";
        var sr = new SpendingReport(YearMonth.from(today), sl.categoryTotals(YearMonth.from(today), zone), null, allMsgs, zone, FinanceAdjustments.EMPTY, flowDaily);
        assert sr.count() == 1 : "SpendingReport count excludes TRANSFER/EXCLUDED/NOT_ME";
        assert MindfulGoals.noSpendStreak(allMsgs, flowDaily, FinanceAdjustments.EMPTY, today.minusDays(1), zone) > 0;
        var split = PaydayPlan.split(flowDaily, allMsgs, FinanceAdjustments.EMPTY, today, zone,
            BankBalances.history(allMsgs, zone, flowDaily), cards, null, null, null);
        assertMoney(split.upi().spent(), "500.00", "PaydayPlan.split excludes TRANSFER/EXCLUDED/NOT_ME");
        assert SmsNumbers.phoneNumbers(fraudTx.body).contains("18002586161") : "NOT_ME helpline extraction";

        // 4. PayeeRule batch apply + user override preservation + Undo revert
        var p1 = new Ledger.Message("HDFCBK", "Amt Sent Rs.250.00 From HDFCBK A/C *6897 To Acme Roasters via UPI Ref 9101.", today1107 - 10_000L, 1, false);
        var p2 = new Ledger.Message("HDFCBK", "Amt Sent Rs.350.00 From HDFCBK A/C *6897 To Acme Roasters via UPI Ref 9102.", yesterday1400, 1, false);
        var p3User = new Ledger.Message("HDFCBK", "Amt Sent Rs.150.00 From HDFCBK A/C *6897 To Acme Roasters via UPI Ref 9103.", yesterday1400 - 1_000L, 1, false);
        String key = PayeeRule.normalizeKey("Acme Roasters");
        var rule = new PayeeRule(key, FlowType.TRANSFER, null, nowMs);
        DailyLedger beforeRule = DailyLedger.EMPTY
            .with("flow:" + p3User.fingerprint(), FlowType.SPEND.name())
            .with("flowsrc:" + p3User.fingerprint(), FlowTypeSource.USER.name());
        DailyLedger withRule = PayeeRule.writeToDaily(beforeRule, rule)
            .with("flow:" + p1.fingerprint(), FlowType.TRANSFER.name())
            .with("flowsrc:" + p1.fingerprint(), FlowTypeSource.USER.name());
        var slRule = SpendingLedger.build(List.of(p1, p2, p3User), withRule, FinanceAdjustments.EMPTY, null, null, null, true, zone, nowMs);
        assert slRule.spendBetween(0, nowMs + 86_400_000L) == 15_000L : "PayeeRule excludes p1 & p2 while keeping p3User";
        // Simulate Undo restoring beforeRule
        var slUndo = SpendingLedger.build(List.of(p1, p2, p3User), beforeRule, FinanceAdjustments.EMPTY, null, null, null, true, zone, nowMs);
        assert slUndo.spendBetween(0, nowMs + 86_400_000L) == 75_000L : "Undo restores entire batch";

        // 5. TransferDetector: same amount same account within 24h held for 72h, then expires into SPEND
        var deb = new Ledger.Message("HDFCBK", "Amt Sent Rs.2000.00 From HDFCBK A/C *6897 To Self via UPI Ref 9201.", yesterday1400, 1, false);
        var cred = new Ledger.Message("HDFCBK", "Rs.2000.00 credited to A/C *6897 via IMPS Ref 9202.", yesterday1400 + 300_000L, 1, false);
        var slHeld = SpendingLedger.build(List.of(deb, cred), DailyLedger.EMPTY, FinanceAdjustments.EMPTY, null, null, null, true, zone, yesterday1400 + 600_000L);
        assert slHeld.activeSuggestions().size() == 1 : "Active suggestion detected";
        assert slHeld.spendBetween(0, nowMs + 86_400_000L) == 0L : "Held transfer excluded from spending before 72h";
        var slExpired = SpendingLedger.build(List.of(deb, cred), DailyLedger.EMPTY, FinanceAdjustments.EMPTY, null, null, null, true, zone, deb.date + TransferDetector.HOLD_MILLIS + 1000L);
        assert slExpired.spendBetween(0, deb.date + TransferDetector.HOLD_MILLIS + 86_400_000L) == 200_000L : "Expired hold counts as spending after 3 days";

        // 6. Label coverage share
        double cov = SpendingLedger.labelCoverageShare(Map.of("Food", new BigDecimal("600"), "Payments", new BigDecimal("400")));
        assert Math.abs(cov - 0.60) < 0.001 : "labelCoverageShare 60%";

        // 7. Accessibility contrast checks (>= 4.5:1) across ALL palettes and modes (System/Light/Dark/AMOLED)
        for (var palette : ThemePalette.values()) {
            for (String mode : new String[]{"system", "light", "dark", "amoled"}) {
                for (boolean deviceDark : new boolean[]{false, true}) {
                    var t = ThemeTokens.resolve(palette, mode, deviceDark, palette.primary, palette.secondary);
                    String ctx = palette.name() + "/" + mode + "/dark=" + deviceDark;
                    assert ThemeTokens.contrast(t.ink(), t.background()) >= 4.5 : "ink/bg " + ctx;
                    assert ThemeTokens.contrast(t.ink(), t.surface()) >= 4.5 : "ink/surface " + ctx;
                    assert ThemeTokens.contrast(t.ink(), t.surfaceRaised()) >= 4.5 : "ink/surfaceRaised " + ctx;
                    assert ThemeTokens.contrast(t.ink(), t.chip()) >= 4.5 : "ink/chip " + ctx;
                    assert ThemeTokens.contrast(t.ink(), t.attentionSurface()) >= 4.5 : "ink/attentionSurface " + ctx;
                    assert ThemeTokens.contrast(t.muted(), t.surface()) >= 4.5 : "muted/surface " + ctx;
                    assert ThemeTokens.contrast(t.muted(), t.surfaceRaised()) >= 4.5 : "muted/surfaceRaised " + ctx;
                    assert ThemeTokens.contrast(t.muted(), t.chip()) >= 4.5 : "muted/chip " + ctx;
                    assert ThemeTokens.contrast(t.textOnAccent(), t.accentSurface()) >= 4.5 : "onAccent/accent " + ctx;
                    assert ThemeTokens.contrast(t.income(), t.surface()) >= 4.5 : "income/surface " + ctx;
                    assert ThemeTokens.contrast(t.attention(), t.attentionSurface()) >= 4.5 : "attention/attnSurface " + ctx;
                }
            }
        }

        System.out.println("RedesignPhase1Check passed: pace, FlowType exclusions, PayeeRule + Undo, TransferDetector 72h hold/expiry, MoneyFormat, and >=4.5:1 WCAG contrast across all themes.");
    }
}
