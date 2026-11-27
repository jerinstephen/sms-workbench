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
        var creditCards = new java.util.HashSet<CardAccounts.Id>();
        for (var account : CardAccounts.index(data.inbox().messages(),zone,adjustments))
            if (account.credit()) creditCards.add(account.id());
        for (var message : data.inbox().messages()) {
            if (message.date < start || message.date >= end) continue;
            var amount = Ledger.total(data.daily().allocations(adjustments,message));
            if (amount == null || amount.signum() <= 0) continue;
            var method = adjustments.method(message);
            if (method == Trip.Method.UNKNOWN && TransactionParties.hasCardDetails(message.body)
                    && !CardAccounts.isDebitCard(message.body)) {
                String bank = BankBalances.bankFor(message);
                if (CardAccounts.isCreditCard(message.body) || bank != null && creditCards.contains(
                        new CardAccounts.Id(bank,TransactionParties.cardSuffix(message.body)))) method = Trip.Method.CARD;
            }
            switch (method) {
                case CARD -> card = card.add(amount);
                case UPI -> upi = upi.add(amount);
                default -> { }
            }
        }
        return new DailyWidgetTotals(card, upi);
    }
}
