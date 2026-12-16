package app.smsworkbench;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import org.junit.Test;
import static org.junit.Assert.*;

public class BigSpendsTest {
    @Test public void largestIndividualSpendsRespectMonthAndExclusions() {
        var zone = ZoneId.of("Asia/Kolkata");
        var month = YearMonth.of(2026, 1);
        var messages = new ArrayList<Ledger.Message>();
        for (int day = 0; day <= 13; day++) {
            long at = month.atDay(1).plusDays(day - 1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli();
            int amount = day == 0 ? 9000 : day * 100;
            messages.add(new Ledger.Message("HDFCBK", "INR " + amount
                + ".00 spent on HDFC Credit Card XX4321 at AMAZON", at, 1, false));
        }
        String excluded = messages.get(13).fingerprint();
        var daily = DailyLedger.EMPTY.with("flow:" + excluded, "NOT_ME").with("flowsrc:" + excluded, "USER");
        long now = month.atEndOfMonth().atStartOfDay(zone).toInstant().toEpochMilli();
        var ledger = SpendingLedger.build(messages, daily, FinanceAdjustments.EMPTY, null, null, null, true, zone, now);
        var top = BigSpends.top(ledger, month, zone, now);
        assertEquals(10, top.size());
        assertEquals(120000L, top.get(0).paise());
        assertEquals(30000L, top.get(9).paise());
        assertEquals(900000L, BigSpends.top(ledger, month.minusMonths(1), zone, now).get(0).paise());
        assertTrue(BigSpends.top(ledger, month.minusMonths(2), zone, now).isEmpty());
    }
}
