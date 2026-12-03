package app.smsworkbench;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;

record DailyWidgetTotals(BigDecimal card, BigDecimal upi) {
    static DailyWidgetTotals from(WorkbenchData data, LocalDate day, ZoneId zone, FinanceAdjustments adjustments) {
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long nowMs = System.currentTimeMillis();
        var spending = SpendingLedger.build(data.inbox().messages(), data.daily(), adjustments, null, null, null, true, zone, nowMs);
        var card = BigDecimal.ZERO;
        var upi = BigDecimal.ZERO;
        for (var r : spending.allRows()) {
            var message = r.message();
            if (message.date < start || message.date >= end || !r.countsAsSpend(nowMs)) continue;
            var amount = CategorySplit.rupees(r.effectiveSpendPaise());
            if (amount.signum() <= 0) continue;
            if (r.creditCard() || Trip.Method.CARD.name().equals(r.methodName())) card = card.add(amount);
            else if (Trip.Method.UPI.name().equals(r.methodName())) upi = upi.add(amount);
        }
        return new DailyWidgetTotals(card, upi);
    }
}
