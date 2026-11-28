package app.smsworkbench;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

record CardBillingSummary(BigDecimal spending, CardAccounts.Cycle cycle, BigDecimal paid,
        BigDecimal remaining, LocalDate paymentDue, boolean quoted) {
    String allowance(CardAccounts.Account account, String capText, String limitText, int closingDay, LocalDate today, ZoneId zone) {
        if (cycle == null || capText.isEmpty()) return "";
        var cap = new BigDecimal(capText);
        var left = cap.subtract(spending);
        if (!limitText.isEmpty()) left = left.min(new BigDecimal(limitText));
        BigDecimal available = null;
        if (!limitText.isEmpty() && account.statement() != null && !quoted)
            available = CardAccounts.estimate(account, new BigDecimal(limitText), closingDay, zone, today).available();
        else if (account.available() != null) available = account.available().amount();
        if (available != null) left = left.min(available);
        left = left.max(BigDecimal.ZERO);
        long days = Math.max(1, cycle.end().toEpochDay() - today.toEpochDay() + 1);
        return "₹" + left.stripTrailingZeros().toPlainString() + " left · ₹" +
            left.divide(BigDecimal.valueOf(days), 2, java.math.RoundingMode.DOWN).toPlainString() + "/day";
    }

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
