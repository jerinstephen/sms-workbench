package app.smsworkbench;

import org.junit.Test;
import static org.junit.Assert.*;
import java.time.*;
import java.util.*;

public class MoneyWidgetStateTest {
    private static final ZoneId Z = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);
    private static Ledger.Message sms(String body, LocalDate date) {
        return new Ledger.Message("HDFCBK", body, date.atTime(10, 0).atZone(Z).toInstant().toEpochMilli(), 1, false);
    }
    private static Ledger.Message card(LocalDate date) {
        return sms("INR 420.00 spent on HDFC Credit Card XX4321 at AMAZON", date);
    }
    private static Ledger.Message upi(int amount) {
        return sms("Amt Sent Rs." + amount + ".00 From HDFCBK A/C *6897 To Blue Tokai via UPI Ref 1001", TODAY);
    }
    private static MoneyWidgetState build(LocalDate day, long limit, boolean single, boolean hide,
                                          DailyLedger daily, Ledger.Message... messages) {
        long now = day.atTime(22, 0).atZone(Z).toInstant().toEpochMilli();
        var rows = List.of(messages);
        var ledger = SpendingLedger.build(rows, daily, FinanceAdjustments.EMPTY, null, null, null, true, Z, now);
        var cards = new HashMap<CardAccounts.Id, Integer>();
        for (var c : CardAccounts.index(rows, Z, FinanceAdjustments.EMPTY)) if (c.credit()) cards.put(c.id(), 19);
        String selected = single ? cards.keySet().iterator().next().toString() : "";
        return WidgetStateRepository.money(ledger, cards, new MoneyWidgetState.Settings(selected, limit, 0),
            815611L, day, Z, now, hide);
    }

    @Test public void lowBalanceUsesStrictThresholdAndRespectsPrivacy() {
        long now = TODAY.atStartOfDay(Z).toInstant().toEpochMilli();
        var ledger = SpendingLedger.build(List.of(), DailyLedger.EMPTY, FinanceAdjustments.EMPTY,
            null, null, null, true, Z, now);
        var defaults = new MoneyWidgetState.Settings("", 0, 0);
        assertTrue(MoneyWidgetState.build(ledger, Map.of(), defaults, 599999L, TODAY, Z, now, false).lowBalance());
        assertFalse(MoneyWidgetState.build(ledger, Map.of(), defaults, 600000L, TODAY, Z, now, false).lowBalance());
        assertFalse(MoneyWidgetState.build(ledger, Map.of(), defaults, null, TODAY, Z, now, false).lowBalance());
        assertFalse(MoneyWidgetState.build(ledger, Map.of(), defaults, 0L, TODAY, Z, now, true).lowBalance());
        assertFalse(MoneyWidgetState.build(ledger, Map.of(), new MoneyWidgetState.Settings("", 0, 0, 0),
            -1L, TODAY, Z, now, false).lowBalance());
        assertTrue(MoneyWidgetState.build(ledger, Map.of(), new MoneyWidgetState.Settings("", 0, 0, 900000),
            800000L, TODAY, Z, now, false).lowBalance());
    }

    @Test public void cycleIncludesClosingDayAndResetsNextDay() {
        var old = card(TODAY.minusMonths(1));
        var november = card(TODAY.minusMonths(1).plusDays(1));
        var last = card(TODAY);
        var single = build(TODAY, 100000, true, false, DailyLedger.EMPTY, old, november, last);
        assertEquals("Unbilled Card Spend", single.since());
        assertEquals("−₹840", single.unbilled());
        assertEquals("−₹840", single.period());
        assertEquals("Today", single.bill());
        assertEquals("−₹420", build(TODAY, 100000, false, false, DailyLedger.EMPTY, old, november, last).period());
        var fresh = build(TODAY.plusDays(1), 100000, true, false, DailyLedger.EMPTY, last, card(TODAY.plusDays(1)));
        assertEquals("Unbilled Card Spend", fresh.since());
        assertEquals("−₹420", fresh.unbilled());
        assertEquals(MoneyWidgetState.Period.CALENDAR_MONTH, MoneyWidgetState.ALL_PERIOD);
        assertEquals(MoneyWidgetState.Period.STATEMENT_CYCLE, MoneyWidgetState.SELECTED_PERIOD);
    }

    @Test public void splitFiltersNotMeAndOwnTransfers() {
        var notMine = upi(888);
        var transfer = upi(999);
        var daily = DailyLedger.EMPTY.with("flow:" + notMine.fingerprint(), "NOT_ME")
            .with("flowsrc:" + notMine.fingerprint(), "USER")
            .with("flow:" + transfer.fingerprint(), "TRANSFER")
            .with("flowsrc:" + transfer.fingerprint(), "USER");
        var state = build(TODAY, 60000, false, false, daily, card(TODAY), upi(220), transfer, notMine);
        assertEquals("−₹640", state.spent());
        assertEquals("−₹420", state.card());
        assertEquals("−₹220", state.upi());
        assertEquals("−₹640", state.period());
        assertTrue(state.over());
        assertEquals("₹40 Over", state.left());
        assertEquals(MoneyWidgetState.Status.OVER_LIMIT, state.status());
    }

    @Test public void thresholdsLockAndEmpty() {
        assertEquals("On Track", build(TODAY, 60001, false, false, DailyLedger.EMPTY, card(TODAY)).pill());
        assertEquals("Near Limit", build(TODAY, 60000, false, false, DailyLedger.EMPTY, card(TODAY)).pill());
        assertEquals("Near Limit", build(TODAY, 42000, false, false, DailyLedger.EMPTY, card(TODAY)).pill());
        assertEquals(MoneyWidgetState.Status.NO_LIMIT_SET, build(TODAY, 0, false, false, DailyLedger.EMPTY, card(TODAY)).status());
        assertEquals(MoneyWidgetState.Status.NO_CARD_FOUND, build(TODAY, 0, false, false, DailyLedger.EMPTY).status());
        assertEquals(MoneyWidgetState.Status.EMPTY, build(TODAY, 100000, false, false, DailyLedger.EMPTY, card(TODAY.minusDays(1))).status());
        var masked = build(TODAY, 1000, false, true, DailyLedger.EMPTY, card(TODAY));
        assertEquals("−₹•••", masked.spent());
        assertFalse(masked.toString().contains("420"));
        assertFalse(masked.over());
        assertEquals(0f, masked.fraction(), 0f);
    }

    @Test public void multipleCardsKeepIndependentClosingDays() {
        var first = card(TODAY);
        var second = sms("INR 700.00 spent on HDFC Credit Card XX7654 at CAFE", TODAY.minusDays(3));
        var rows = List.of(first, second, upi(220));
        long now = TODAY.atTime(22, 0).atZone(Z).toInstant().toEpochMilli();
        var ledger = SpendingLedger.build(rows, DailyLedger.EMPTY, FinanceAdjustments.EMPTY, null, null, null, true, Z, now);
        var cards = new HashMap<CardAccounts.Id, Integer>();
        for (var account : CardAccounts.index(rows, Z, FinanceAdjustments.EMPTY))
            cards.put(account.id(), account.id().lastFour().equals("7654") ? 17 : 19);
        assertEquals(2, cards.size());
        var all = MoneyWidgetState.build(ledger, cards, new MoneyWidgetState.Settings("", 200000, 0),
            null, TODAY, Z, now, false);
        assertEquals("Unbilled Card Spend", all.since());
        assertEquals("\u2212\u20b9420", all.unbilled());
        assertEquals("\u2212\u20b91,340", all.period());
        var override = MoneyWidgetState.build(ledger, cards, new MoneyWidgetState.Settings("", 200000, 20),
            null, TODAY, Z, now, false);
        assertEquals("\u2212\u20b91,120", override.unbilled());
        assertEquals("Tomorrow", override.bill());
    }

    @Test public void bankAndShortMonths() {
        assertEquals("\u20b98,156.11", build(TODAY, 0, false, false, DailyLedger.EMPTY).bank());
        assertEquals(MoneyWidgetState.MASK, build(TODAY, 0, false, true, DailyLedger.EMPTY).bank());
        for (int year : new int[]{2024, 2025}) {
            LocalDate feb = LocalDate.of(year, 2, 1);
            LocalDate last = feb.withDayOfMonth(feb.lengthOfMonth());
            for (int close = 29; close <= 31; close++) {
                var ledger = SpendingLedger.build(List.of(), DailyLedger.EMPTY, FinanceAdjustments.EMPTY,
                    null, null, null, true, Z, 0);
                var shortMonth = MoneyWidgetState.build(ledger, Map.of(new CardAccounts.Id("HDFC", "4321"), close),
                    new MoneyWidgetState.Settings("", 0, 0), null, last.minusDays(1), Z, 0, false);
                assertEquals("Tomorrow", shortMonth.bill());
            }
        }
    }
}
