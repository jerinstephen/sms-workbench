package app.smsworkbench;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;

record DailyWidgetTotals(BigDecimal card, BigDecimal upi) {
    static DailyWidgetTotals from(WorkbenchData data, LocalDate day, ZoneId zone, FinanceAdjustments adjustments) {
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var card = BigDecimal.ZERO;
        var upi = BigDecimal.ZERO;
        for (var message : data.inbox().messages()) {
            if (message.date < start || message.date >= end) continue;
            var amount = adjustments.expense(message);
            if (amount == null || amount.signum() <= 0) continue;
            switch (adjustments.method(message)) {
                case CARD -> card = card.add(amount);
                case UPI -> upi = upi.add(amount);
                default -> { }
            }
        }
        return new DailyWidgetTotals(card, upi);
    }
}
