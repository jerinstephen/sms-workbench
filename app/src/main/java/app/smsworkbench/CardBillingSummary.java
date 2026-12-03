package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

record CardBillingSummary(BigDecimal spending, CardAccounts.Cycle cycle, BigDecimal paid,
        BigDecimal remaining, LocalDate paymentDue, boolean quoted, BigDecimal limit, BigDecimal ccSafeToSpend, long daysLeftInCycle) {
    static CardBillingSummary from(CardAccounts.Account account, LocalDate today, ZoneId zone,
            boolean configured, int closeDay, int dueDay) {
        return from(account, today, zone, configured, closeDay, dueDay, null);
    }

    static CardBillingSummary from(CardAccounts.Account account, LocalDate today, ZoneId zone,
            boolean configured, int closeDay, int dueDay, String limitSetting) {
        var cycle = configured ? CardAccounts.cycle(today, closeDay, dueDay) : null;
        BigDecimal spending = cycle == null ? account.spending().getOrDefault(YearMonth.from(today), BigDecimal.ZERO)
            : account.daily().entrySet().stream()
                .filter(entry -> !entry.getKey().isBefore(cycle.start()) && !entry.getKey().isAfter(cycle.end()))
                .map(java.util.Map.Entry::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal limitVal = null;
        if (limitSetting != null && !limitSetting.trim().isEmpty()) {
            try { limitVal = new BigDecimal(limitSetting.trim()); } catch (Exception failure) { SafeLog.failure("CardBillingSummary-site-27", failure);}
        }
        if (limitVal == null && account.available() != null && account.outstanding() != null) {
            limitVal = account.available().amount().add(account.outstanding().amount());
        }

        long daysLeft = 0;
        if (cycle != null) {
            daysLeft = Math.max(1, cycle.end().toEpochDay() - today.toEpochDay() + 1);
        }

        BigDecimal ccSafeToSpend = null;
        if (limitVal != null && cycle != null && daysLeft > 0) {
            BigDecimal currentUsed = account.outstanding() != null ? account.outstanding().amount() : spending;
            BigDecimal avail = limitVal.subtract(currentUsed).max(BigDecimal.ZERO);
            ccSafeToSpend = avail.divide(BigDecimal.valueOf(daysLeft), 2, RoundingMode.DOWN);
        }

        var statement = account.statement();
        if (statement == null) return new CardBillingSummary(spending, cycle, null, null, null, false, limitVal, ccSafeToSpend, daysLeft);
        boolean quoted = CardAccounts.isBillOffer(statement.source().body);
        if (!configured) return new CardBillingSummary(spending, null, null, statement.amount(), null, quoted, limitVal, ccSafeToSpend, daysLeft);
        var received = Instant.ofEpochMilli(statement.source().date).atZone(zone).toLocalDate();
        var closing = CardAccounts.statementClose(received, closeDay);
        var paid = CardAccounts.paymentsSince(account, closing, today, zone);
        return new CardBillingSummary(spending, cycle, paid, statement.amount().subtract(paid).max(BigDecimal.ZERO),
            CardAccounts.cycle(closing, closeDay, dueDay).due(), quoted, limitVal, ccSafeToSpend, daysLeft);
    }
}
