package app.smsworkbench;

import java.math.*;
import java.time.*;
import java.util.*;

final class PaydayPlan {
    static final int DEFAULT_UPI_SHARE = 68;

    record Today(BigDecimal dayBudget, BigDecimal left, BigDecimal spent, long days, String invitation) {
        String caption() {
            return invitation.isEmpty() ? Trip.money(CategorySplit.paise(dayBudget)) + " a day · Payday in " + days
                + (days == 1 ? " day" : " days") : invitation;
        }
    }

    record UpiToday(BigDecimal dayBudget, BigDecimal left, BigDecimal spent, int payments, BigDecimal overToday,
                    BigDecimal tomorrow, BigDecimal balance, boolean estimatedBalance, long days, String invitation) {}

    record CardToday(String cardId, String cardLabel, BigDecimal dayBudget, BigDecimal left, BigDecimal spent,
                     BigDecimal overToday, BigDecimal tomorrow, BigDecimal toPayday, BigDecimal cycleSpend,
                     BigDecimal estimatedBill, Long dueInDays, boolean estimatedBudget, String budgetSource,
                     boolean hasCycle, String invitation) {}

    record SplitOverview(UpiToday upi, CardToday card, BigDecimal combinedDaily, int upiSharePercent,
                         long days, String invitation) {}

    static LocalDate autoPayday(List<Ledger.Message> messages, LocalDate today, ZoneId zone) {
        int salaryDay = -1;
        for (var m : messages) {
            if (m.transaction() != null && m.transaction().kind == FinanceSms.Kind.CREDIT && MonthAnalytics.source(m.body).equals("Salary")) {
                salaryDay = Instant.ofEpochMilli(m.date).atZone(zone).getDayOfMonth();
                break;
            }
        }
        if (salaryDay <= 0) {
            return today.withDayOfMonth(1).plusMonths(1);
        }
        int monthLength = today.lengthOfMonth();
        int targetDay = Math.min(salaryDay, monthLength);
        LocalDate candidate = today.withDayOfMonth(targetDay);
        if (!candidate.isAfter(today)) {
            var nextMonth = today.plusMonths(1);
            candidate = nextMonth.withDayOfMonth(Math.min(salaryDay, nextMonth.lengthOfMonth()));
        }
        return candidate;
    }

    static BigDecimal autoBalance(List<Ledger.Message> messages, ZoneId zone) {
        return balanceOf(BankBalances.history(messages, zone));
    }

    static BigDecimal balanceOf(List<BankBalances.History> histories) {
        BigDecimal total = BigDecimal.ZERO;
        for (var h : histories) {
            if (h.estimate() != null && h.estimate().amount() != null) {
                total = total.add(h.estimate().amount());
            } else if (h.latest() != null && h.latest().amount() != null) {
                total = total.add(h.latest().amount());
            }
        }
        return total;
    }

    static Today today(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted,
                       LocalDate today, ZoneId zone, List<BankBalances.History> histories) {
        LocalDate payday;
        try { payday = LocalDate.parse(ledger.get("payday:date")); }
        catch (DateTimeException missing) { payday = autoPayday(messages,today,zone); }
        long days = payday.toEpochDay() - today.toEpochDay();
        String manual = ledger.get("payday:balance");
        BigDecimal balance = manual.isEmpty() ? balanceOf(histories) : amount(manual);
        BigDecimal room = balance.subtract(amount(ledger.get("payday:goal"))).subtract(amount(ledger.get("payday:bills")));
        long since = ledger.number(ledger.get("payday:since"));
        BigDecimal spent = BigDecimal.ZERO;
        for (var m : messages) {
            var date = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
            if (date.isAfter(today)) continue;
            var cost = Ledger.total(ledger.allocations(adjusted,m));
            if (date.equals(today)) spent = spent.add(cost);
            if (!manual.isEmpty() && m.date > since) room = room.subtract(cost);
            if (ledger.on("reserve",m.fingerprint())) {
                var bill = DueReminder.from(m,ledger);
                if (bill != null && !bill.closed(ledger) && bill.at().toLocalDate().isBefore(payday))
                    room = room.subtract(CategorySplit.rupees(bill.paise()));
            }
        }
        String invite = days <= 0 ? "Set your next payday" : manual.isEmpty() && histories.isEmpty()
            ? "Add a balance to your payday plan" : "";
        var daily = room.add(spent).max(BigDecimal.ZERO).divide(BigDecimal.valueOf(Math.max(1,days)),2,RoundingMode.DOWN);
        return new Today(daily,daily.subtract(spent).max(BigDecimal.ZERO),spent,days,invite);
    }

    static int inferUpiShare(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted,
                             LocalDate today, ZoneId zone, List<CardAccounts.Account> cards) {
        String custom = ledger.get("payday:upi_share");
        if (!custom.isEmpty()) {
            try {
                int parsed = Integer.parseInt(custom.trim());
                if (parsed >= 0 && parsed <= 100) return parsed;
            } catch (NumberFormatException ignored) {}
        }
        var creditCards = new HashSet<CardAccounts.Id>();
        for (var account : cards) if (account.credit()) creditCards.add(account.id());
        LocalDate from = today.minusDays(59);
        BigDecimal upiTotal = BigDecimal.ZERO;
        BigDecimal cardTotal = BigDecimal.ZERO;
        for (var m : messages) {
            var date = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
            if (date.isBefore(from) || date.isAfter(today)) continue;
            var cost = Ledger.total(ledger.allocations(adjusted, m));
            if (cost == null || cost.signum() <= 0) continue;
            var method = adjusted.method(m);
            if (method == Trip.Method.UNKNOWN && TransactionParties.hasCardDetails(m.body)
                    && !CardAccounts.isDebitCard(m.body)) {
                String bank = BankBalances.bankFor(m);
                if (CardAccounts.isCreditCard(m.body) || bank != null && creditCards.contains(
                        new CardAccounts.Id(bank, TransactionParties.cardSuffix(m.body)))) {
                    method = Trip.Method.CARD;
                }
            }
            if (method == Trip.Method.UPI) upiTotal = upiTotal.add(cost);
            else if (method == Trip.Method.CARD) cardTotal = cardTotal.add(cost);
        }
        BigDecimal combined = upiTotal.add(cardTotal);
        if (combined.signum() <= 0) return DEFAULT_UPI_SHARE;
        return upiTotal.multiply(BigDecimal.valueOf(100)).divide(combined, 0, RoundingMode.HALF_UP).intValue();
    }

    static SplitOverview split(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted,
                               LocalDate today, ZoneId zone, List<BankBalances.History> histories,
                               List<CardAccounts.Account> cards, CardAccounts.Account primaryCard,
                               CardBillingSummary cardSummary, BigDecimal userCardBudget) {
        LocalDate payday;
        try { payday = LocalDate.parse(ledger.get("payday:date")); }
        catch (DateTimeException missing) { payday = autoPayday(messages, today, zone); }
        long days = payday.toEpochDay() - today.toEpochDay();
        String manual = ledger.get("payday:balance");
        BigDecimal balance = manual.isEmpty() ? balanceOf(histories) : amount(manual);
        boolean estimatedBalance = !manual.isEmpty() || histories.isEmpty()
            || histories.stream().anyMatch(h -> h.estimate() != null && h.estimate().movements() > 0);
        BigDecimal room = balance.subtract(amount(ledger.get("payday:goal"))).subtract(amount(ledger.get("payday:bills")));
        long since = ledger.number(ledger.get("payday:since"));

        var creditCards = new HashSet<CardAccounts.Id>();
        for (var account : cards) if (account.credit()) creditCards.add(account.id());

        BigDecimal allSpentToday = BigDecimal.ZERO;
        BigDecimal upiSpentToday = BigDecimal.ZERO;
        int upiPaymentsToday = 0;
        for (var m : messages) {
            var date = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
            if (date.isAfter(today)) continue;
            var cost = Ledger.total(ledger.allocations(adjusted, m));
            if (cost == null || cost.signum() <= 0) continue;
            if (date.equals(today)) allSpentToday = allSpentToday.add(cost);
            if (!manual.isEmpty() && m.date > since) room = room.subtract(cost);
            if (ledger.on("reserve", m.fingerprint())) {
                var bill = DueReminder.from(m, ledger);
                if (bill != null && !bill.closed(ledger) && bill.at().toLocalDate().isBefore(payday))
                    room = room.subtract(CategorySplit.rupees(bill.paise()));
            }
            if (date.equals(today)) {
                var method = adjusted.method(m);
                if (method == Trip.Method.UPI) {
                    upiSpentToday = upiSpentToday.add(cost);
                    upiPaymentsToday++;
                }
            }
        }
        String invite = days <= 0 ? "Set your payday" : manual.isEmpty() && histories.isEmpty()
            ? "Add a balance to your payday plan" : "";
        long activeDays = Math.max(1, days);
        BigDecimal everydayDaily = room.add(allSpentToday).max(BigDecimal.ZERO)
            .divide(BigDecimal.valueOf(activeDays), 2, RoundingMode.DOWN);

        int upiShare = inferUpiShare(ledger, messages, adjusted, today, zone, cards);
        BigDecimal upiDaily = everydayDaily.multiply(BigDecimal.valueOf(upiShare))
            .divide(BigDecimal.valueOf(100), 2, RoundingMode.DOWN);
        BigDecimal upiLeft = upiDaily.subtract(upiSpentToday).max(BigDecimal.ZERO);
        BigDecimal upiOver = upiSpentToday.compareTo(upiDaily) > 0 ? upiSpentToday.subtract(upiDaily) : BigDecimal.ZERO;
        BigDecimal upiRoomRemaining = upiDaily.multiply(BigDecimal.valueOf(activeDays)).subtract(upiSpentToday).max(BigDecimal.ZERO);
        BigDecimal upiTomorrow = activeDays > 1
            ? upiRoomRemaining.divide(BigDecimal.valueOf(activeDays - 1), 2, RoundingMode.DOWN)
            : upiRoomRemaining;

        var upi = new UpiToday(upiDaily, upiLeft, upiSpentToday, upiPaymentsToday, upiOver, upiTomorrow,
            balance, estimatedBalance, Math.max(0, days), invite);

        BigDecimal fallbackCardDaily = everydayDaily.subtract(upiDaily).max(BigDecimal.ZERO);
        var card = cardToday(ledger, primaryCard, cardSummary, fallbackCardDaily, userCardBudget, today, days, invite);
        BigDecimal combined = upi.dayBudget().add(card.dayBudget());
        return new SplitOverview(upi, card, combined, upiShare, Math.max(0, days), invite);
    }

    static CardToday cardToday(DailyLedger ledger, CardAccounts.Account card, CardBillingSummary summary,
                               BigDecimal everydayCardShare, BigDecimal userCardBudget,
                               LocalDate today, long paydayDays, String invite) {
        if (card == null || summary == null) {
            return new CardToday("", "Card", everydayCardShare, everydayCardShare, BigDecimal.ZERO,
                BigDecimal.ZERO, everydayCardShare, everydayCardShare.multiply(BigDecimal.valueOf(Math.max(1, paydayDays))),
                BigDecimal.ZERO, null, null, true, "Based on your plan", false, invite);
        }
        String cardId = card.id().toString();
        String label = card.id().issuer() + " ••" + card.id().lastFour();
        BigDecimal cycleSpend = summary.spending() == null ? BigDecimal.ZERO : summary.spending();
        BigDecimal spentToday = card.daily().getOrDefault(today, BigDecimal.ZERO);
        long cycleDaysLeft = summary.daysLeftInCycle() > 0 ? summary.daysLeftInCycle() : Math.max(1, paydayDays);

        BigDecimal explicitBudget = userCardBudget;
        if (explicitBudget == null) {
            BigDecimal ledgerBudget = amount(ledger.get("payday:card_budget"));
            if (ledgerBudget.signum() > 0) explicitBudget = ledgerBudget;
        }

        boolean estimated;
        String source;
        BigDecimal cycleBudget;
        if (explicitBudget != null && explicitBudget.signum() > 0) {
            cycleBudget = explicitBudget;
            estimated = false;
            source = "Based on your plan";
        } else {
            BigDecimal everydayCycleShare = everydayCardShare.multiply(BigDecimal.valueOf(cycleDaysLeft));
            BigDecimal recentAvg = recentCycleAverage(card, YearMonth.from(today));
            if (recentAvg != null && recentAvg.signum() > 0 && recentAvg.compareTo(everydayCycleShare) < 0) {
                cycleBudget = recentAvg;
                source = "Estimated from recent cycles";
            } else {
                cycleBudget = everydayCycleShare;
                source = "Based on your plan";
            }
            estimated = true;
        }

        BigDecimal spentBeforeToday = cycleSpend.subtract(spentToday).max(BigDecimal.ZERO);
        BigDecimal roomAtStartOfDay = cycleBudget.subtract(spentBeforeToday).max(BigDecimal.ZERO);
        BigDecimal dailyBudget = roomAtStartOfDay.divide(BigDecimal.valueOf(Math.max(1, cycleDaysLeft)), 2, RoundingMode.DOWN);
        BigDecimal left = dailyBudget.subtract(spentToday).max(BigDecimal.ZERO);
        BigDecimal over = spentToday.compareTo(dailyBudget) > 0 ? spentToday.subtract(dailyBudget) : BigDecimal.ZERO;
        BigDecimal roomRemaining = roomAtStartOfDay.subtract(spentToday).max(BigDecimal.ZERO);
        BigDecimal tomorrow = cycleDaysLeft > 1
            ? roomRemaining.divide(BigDecimal.valueOf(cycleDaysLeft - 1), 2, RoundingMode.DOWN)
            : roomRemaining;
        Long dueDays = summary.paymentDue() == null ? null : Math.max(0L, summary.paymentDue().toEpochDay() - today.toEpochDay());
        BigDecimal estimatedBill = summary.remaining() != null ? summary.remaining() : cycleSpend;
        return new CardToday(cardId, label, dailyBudget, left, spentToday, over, tomorrow,
            roomRemaining, cycleSpend, estimatedBill, dueDays, estimated, source, summary.cycle() != null, invite);
    }

    private static BigDecimal recentCycleAverage(CardAccounts.Account card, YearMonth current) {
        BigDecimal sum = BigDecimal.ZERO;
        int count = 0;
        for (int i = 1; i <= 3; i++) {
            BigDecimal monthSpend = card.spending().get(current.minusMonths(i));
            if (monthSpend != null && monthSpend.signum() > 0) {
                sum = sum.add(monthSpend);
                count++;
            }
        }
        return count == 0 ? null : sum.divide(BigDecimal.valueOf(count), 2, RoundingMode.DOWN);
    }

    static BigDecimal amount(String value) {
        try { return new BigDecimal(value); } catch (NumberFormatException invalid) { return BigDecimal.ZERO; }
    }
}
