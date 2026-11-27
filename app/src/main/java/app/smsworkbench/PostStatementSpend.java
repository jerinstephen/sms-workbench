package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;

/** Each visible card has its own statement boundary. Unknown cards do not contribute a zero. */
final class PostStatementSpend {
    private BigDecimal total = BigDecimal.ZERO;
    private int covered;
    private boolean scheduled;

    void add(CardAccounts.Account card, LocalDate today, ZoneId zone, Integer closeDay,
            FinanceAdjustments adjustments) {
        Instant end = today.plusDays(1).atStartOfDay(zone).toInstant();
        Ledger.Message notice = card.issuedNotice();
        if (notice != null && notice.date < end.toEpochMilli()) {
            Instant issued = Instant.ofEpochMilli(notice.date);
            for (var charge : card.events()) {
                if (charge.amount().signum() >= 0) continue;
                Instant at = Trip.time(charge.message(), zone).instant();
                if (!at.isAfter(issued) || !at.isBefore(end)) continue;
                BigDecimal purchase = adjustments.expense(charge.message());
                if (purchase != null && purchase.signum() > 0) total = total.add(purchase);
            }
        } else if (closeDay != null) {
            LocalDate close = CardAccounts.statementClose(today.minusDays(1), closeDay);
            card.daily().forEach((day, amount) -> {
                if (day.isAfter(close) && !day.isAfter(today)) total = total.add(amount);
            });
            scheduled = true;
        } else return;
        covered++;
    }

    BigDecimal amount() { return covered == 0 ? null : total; }

    String label(int cards) {
        String text = scheduled ? "Spent since statement (estimated cutoff)" : "Spent since statement";
        return covered > 0 && covered < cards ? text + " · " + covered + "/" + cards + " cards" : text;
    }
}
