package app.smsworkbench;

import java.math.BigDecimal;
import java.time.LocalDate;

record CardWidgetSummary(BigDecimal cycleSpend, BigDecimal todaySpend, BigDecimal remaining,
        LocalDate nextBill, LocalDate paymentDue, int cards, int bills, int scheduledCards,
        boolean quoted, boolean rawBill, BigDecimal totalOutstanding) {
    CardWidgetSummary(BigDecimal cycleSpend, BigDecimal todaySpend, BigDecimal remaining,
        LocalDate nextBill, LocalDate paymentDue, int cards, int bills, int scheduledCards, boolean quoted, boolean rawBill) {
        this(cycleSpend,todaySpend,remaining,nextBill,paymentDue,cards,bills,scheduledCards,quoted,rawBill,null);
    }
    static final class Builder {
        private BigDecimal cycleSpend = BigDecimal.ZERO, todaySpend = BigDecimal.ZERO, remaining = BigDecimal.ZERO;
        private LocalDate nextBill, paymentDue;
        private int cards, bills, scheduled;
        private boolean quoted, rawBill;
        private BigDecimal outstanding = BigDecimal.ZERO;
        private int knownOutstanding;
        void add(CardAccounts.Account account, CardBillingSummary billing, LocalDate today, java.time.ZoneId zone, int closeDay) {
            add(account,billing,today);
            var value=CardAccounts.totalOutstanding(account,billing.limit(),closeDay,zone,today);
            if(value!=null){outstanding=outstanding.add(value.amount());knownOutstanding++;}
        }

        void add(CardAccounts.Account account, CardBillingSummary billing, LocalDate today) {
            cards++;
            cycleSpend = cycleSpend.add(billing.spending());
            todaySpend = todaySpend.add(account.daily().getOrDefault(today, BigDecimal.ZERO));
            if (billing.cycle() != null) {
                scheduled++;
                nextBill = earlier(nextBill, billing.cycle().end());
            }
            if (billing.remaining() != null) {
                bills++;
                quoted |= billing.quoted();
                rawBill |= billing.paid() == null;
                remaining = remaining.add(billing.remaining());
                if (billing.remaining().signum() > 0 && billing.paymentDue() != null) {
                    paymentDue = earlier(paymentDue, billing.paymentDue());
                }
            }
        }

        CardWidgetSummary build() {
            return new CardWidgetSummary(cycleSpend, todaySpend, bills == 0 ? null : remaining,
                nextBill, paymentDue, cards, bills, scheduled, quoted, rawBill, knownOutstanding == cards && cards > 0 ? outstanding : null);
        }

        private static LocalDate earlier(LocalDate a, LocalDate b) {
            return a == null || b != null && b.isBefore(a) ? b : a;
        }
    }
}
