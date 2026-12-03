package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class WeeklyAllowanceCheck {
    static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private static void money(BigDecimal actual, String expected) {
        if (actual.compareTo(new BigDecimal(expected)) != 0)
            throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static Ledger.Message spend(String amount, String category, LocalDate day, int minute) {
        return new Ledger.Message("HDFCBK", "INR " + amount + " debited via UPI to Cafe Ref 12345678" + minute + ".",
            day.atTime(10, minute).atZone(ZONE).toInstant().toEpochMilli(), 1, false, category);
    }

    private static SpendingLedger ledger(List<Ledger.Message> messages, DailyLedger daily, FinanceAdjustments adjusted, long now) {
        return SpendingLedger.build(messages, daily, adjusted, null, null, null, true, ZONE, now);
    }

    public static void main(String[] args) throws Exception {
        var today = LocalDate.of(2026, 12, 3);
        long now = today.atTime(12, 0).atZone(ZONE).toInstant().toEpochMilli();
        var daily = DailyLedger.EMPTY.with(WeeklyAllowance.AMOUNT, "1000.50");
        var monday = LocalDate.of(2026, 11, 30);
        assert WeeklyAllowance.start(today).equals(monday);
        assert WeeklyAllowance.start(monday).equals(monday);
        assert WeeklyAllowance.start(monday.plusDays(6)).equals(monday);
        assert WeeklyAllowance.start(monday.plusDays(7)).equals(monday.plusDays(7));
        assert WeeklyAllowance.start(LocalDate.of(2027, 1, 1)).equals(LocalDate.of(2026, 12, 28));

        var first = spend("100.25", "Food", monday, 1);
        var second = spend("200.25", "Shopping", today, 2);
        var essential = spend("500", "Household", today, 3);
        var excluded = spend("90", Ledger.EXCLUDED, today, 4);
        var transfer = spend("1500", "Payments", today, 5);
        var previousWeek = spend("999", "Food", monday.minusDays(1), 6);
        var future = spend("999", "Food", today.plusDays(1), 7);
        daily = daily.with("flow:" + transfer.fingerprint(), "TRANSFER")
            .with("flowsrc:" + transfer.fingerprint(), "USER");
        var rows = List.of(first, second, essential, excluded, transfer, previousWeek, future);
        var snapshot = WeeklyAllowance.from(daily, ledger(rows, daily, FinanceAdjustments.EMPTY, now), ZONE, now);
        money(snapshot.spent(), "800.50");
        money(snapshot.remaining(), "200");
        assert snapshot.status().equals("₹200 left this week");

        var optional = daily.with(WeeklyAllowance.CATEGORIES, "Food\nShopping");
        var selected = WeeklyAllowance.from(optional, ledger(rows, optional, FinanceAdjustments.EMPTY, now), ZONE, now);
        money(selected.spent(), "300.50");
        money(selected.remaining(), "700");
        var over = WeeklyAllowance.from(optional.with(WeeklyAllowance.AMOUNT, "100.25"), today,
            Map.of("Food", new BigDecimal("200.50")));
        money(over.remaining(), "-100.25");
        assert over.status().equals("₹100.25 over weekly allowance");
        assert WeeklyAllowance.from(optional, today, Map.of("Food", new BigDecimal("1000.50")))
            .status().equals("₹0 left this week");

        // Confirmed refunds and duplicate exclusions use the same resolved spending as the app.
        var adjusted = new FinanceAdjustments(Set.of(second.fingerprint()), Map.of(first.fingerprint(), 25_00L), Set.of(), Map.of());
        money(WeeklyAllowance.from(optional, ledger(rows, optional, adjusted, now), ZONE, now).spent(), "75.25");
        var resetNow = monday.plusDays(7).atStartOfDay(ZONE).toInstant().toEpochMilli();
        money(WeeklyAllowance.from(daily, ledger(List.of(first, second), daily, FinanceAdjustments.EMPTY, resetNow), ZONE, resetNow).remaining(), "1000.50");

        // Repeated broadcasts, import, deleted SMS, old/future receipts and saved user edits.
        var saved = new Archive.State(List.of(first), Set.of(excluded.fingerprint()));
        var receipts = List.of(first, second, second, excluded, previousWeek, future);
        var pending = WeeklyAllowance.pending(saved, receipts, ZONE, now);
        assert pending.size() == 1 && pending.get(0) == second;
        var combined = new ArrayList<>(saved.messages());
        combined.addAll(pending);
        money(WeeklyAllowance.from(optional, ledger(combined, optional, FinanceAdjustments.EMPTY, now), ZONE, now).remaining(), "700");
        assert WeeklyAllowance.pending(new Archive.State(List.of(first, second), Set.of()), receipts, ZONE, resetNow).isEmpty();
        var wire = Archive.decodeRows(Archive.encodeRows(new Archive.State(pending, Set.of())));
        assert wire.messages().get(0).fingerprint().equals(second.fingerprint());

        // Preferences survive backup/restore and message-detail filtering.
        var restored = DailyLedger.decode(optional.encode()).withMessageDetailsFor(List.of());
        money(WeeklyAllowance.amount(restored), "1000.50");
        assert WeeklyAllowance.categories(restored).equals(Set.of("Food", "Shopping"));
        for (String invalid : List.of("", "NaN", "-20", "1.001", "1e3", "999999999999999999999"))
            assert !WeeklyAllowance.from(daily.with(WeeklyAllowance.AMOUNT, invalid), today, Map.of()).enabled();
        System.out.println("Weekly allowance checks passed");
        int rules = ParsedSmsIndex.rulesVersion(daily, FinanceAdjustments.EMPTY);
        assert rules == ParsedSmsIndex.rulesVersion(daily.with(WeeklyAllowance.AMOUNT, "2000"), FinanceAdjustments.EMPTY);
        assert rules == ParsedSmsIndex.rulesVersion(daily.budget(YearMonth.from(today), "Food", 2000_00), FinanceAdjustments.EMPTY);
        assert rules != ParsedSmsIndex.rulesVersion(daily.with("category:" + first.fingerprint(), "Shopping"), FinanceAdjustments.EMPTY);
        assert rules != ParsedSmsIndex.rulesVersion(daily.with("note:" + first.fingerprint(), "Lunch"), FinanceAdjustments.EMPTY);
        assert rules != ParsedSmsIndex.rulesVersion(daily.with("self_ids", "myself@upi"), FinanceAdjustments.EMPTY);
        assert rules != ParsedSmsIndex.rulesVersion(daily, adjusted);
        assert ParsedSmsIndex.rulesVersion(DailyLedger.EMPTY.with("category:a", "Food").with("category:b", "Shopping"), FinanceAdjustments.EMPTY)
            == ParsedSmsIndex.rulesVersion(DailyLedger.EMPTY.with("category:b", "Shopping").with("category:a", "Food"), FinanceAdjustments.EMPTY);
    }
}
