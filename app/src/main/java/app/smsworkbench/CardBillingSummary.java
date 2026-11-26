package app.smsworkbench;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

record CardBillingSummary(BigDecimal spending, CardAccounts.Cycle cycle, BigDecimal paid,
        BigDecimal remaining, LocalDate paymentDue, boolean quoted) {
    static CardBillingSummary from(CardAccounts.Account account, LocalDate today, ZoneId zone,
            boolean configured, int closeDay, int dueDay) {
        var cycle = configured ? CardAccounts.cycle(today, closeDay, dueDay) : null;
        BigDecimal spending = cycle == null ? account.spending().getOrDefault(YearMonth.from(today), BigDecimal.ZERO)
            : account.daily().entrySet().stream()
                .filter(entry -> !entry.getKey().isBefore(cycle.start()) && !entry.getKey().isAfter(cycle.end()))
                .map(java.util.Map.Entry::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        var statement = account.statement();
        if (statement == null) return new CardBillingSummary(spending, cycle, null, null, null, false);
        boolean quoted = CardAccounts.isBillOffer(statement.source().body);
        if (!configured) return new CardBillingSummary(spending, null, null, statement.amount(), null, quoted);
        var received = Instant.ofEpochMilli(statement.source().date).atZone(zone).toLocalDate();
        var closing = CardAccounts.statementClose(received, closeDay);
        var paid = CardAccounts.paymentsSince(account, closing, today, zone);
        return new CardBillingSummary(spending, cycle, paid, statement.amount().subtract(paid).max(BigDecimal.ZERO),
            CardAccounts.cycle(closing, closeDay, dueDay).due(), quoted);
    }
}
