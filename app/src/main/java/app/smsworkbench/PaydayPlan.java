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
                     boolean hasCycle, String invitation, CardAccounts.Outstanding outstanding,
                     BigDecimal paid, BigDecimal statement, LocalDate paymentDate) {
        CardToday(String cardId, String cardLabel, BigDecimal dayBudget, BigDecimal left, BigDecimal spent,
            BigDecimal overToday, BigDecimal tomorrow, BigDecimal toPayday, BigDecimal cycleSpend,
            BigDecimal estimatedBill, Long dueInDays, boolean estimatedBudget, String budgetSource, boolean hasCycle, String invitation) {
            this(cardId,cardLabel,dayBudget,left,spent,overToday,tomorrow,toPayday,cycleSpend,estimatedBill,dueInDays,
                estimatedBudget,budgetSource,hasCycle,invitation,null,null,null,null);
        }
        CardToday withFigures(CardAccounts.Outstanding out, BigDecimal paid, BigDecimal statement, LocalDate due) {
            return new CardToday(cardId,cardLabel,dayBudget,left,spent,overToday,tomorrow,toPayday,cycleSpend,estimatedBill,dueInDays,
                estimatedBudget,budgetSource,hasCycle,invitation,out,paid,statement,due);
        }
    }

    record SplitOverview(UpiToday upi, CardToday card, BigDecimal combinedDaily, int upiSharePercent,
                         long days, String invitation) {
        SplitOverview withCardFigures(CardAccounts.Outstanding out, BigDecimal paid, BigDecimal statement, LocalDate due) {
            return new SplitOverview(upi,card==null?null:card.withFigures(out,paid,statement,due),combinedDaily,upiSharePercent,days,invitation);
        }
    }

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

    record PaceSnapshot(
        BigDecimal currentBalance,
        String accountLabel,
        long balanceTimeMs,
        BigDecimal reservedBills,
        BigDecimal protectedSavings,
        BigDecimal freeMoney,
        long daysLeft,
        BigDecimal pace,
        BigDecimal spentToday,
        BigDecimal spentYesterday,
        BigDecimal leftToday,
        boolean hasPayday,
        boolean hasBalance
    ) {}

    static PaceSnapshot pace(
            DailyLedger ledger,
            SpendingLedger spending,
            LocalDate today,
            ZoneId zone,
            List<BankBalances.History> histories,
            LocalDate explicitPayday
    ) {
        LocalDate payday = explicitPayday;
        if (payday == null && ledger != null) {
            try {
                String raw = ledger.get("payday:date");
                if (!raw.isEmpty()) payday = LocalDate.parse(raw);
            } catch (DateTimeException ignored) { /* Expected malformed optional input; preserve the existing fallback. */}
        }
        boolean hasPayday = payday != null && payday.isAfter(today);
        long daysLeft = hasPayday ? Math.max(1L, payday.toEpochDay() - today.toEpochDay()) : 0L;

        String manual = ledger == null ? "" : ledger.get("payday:balance");
        BigDecimal currentBalance = manual.isEmpty() ? latestReportedBalanceOf(histories) : amount(manual);
        boolean hasBalance = !manual.isEmpty() || !histories.isEmpty();
        String accountLabel = "";
        long balanceTimeMs = 0L;
        if (!histories.isEmpty()) {
            var latest = histories.get(0).latest();
            if (latest != null) {
                accountLabel = latest.bank() + (latest.account().isEmpty() ? "" : " ••" + latest.account());
                balanceTimeMs = latest.effectiveAt() > 0 ? latest.effectiveAt() : latest.received();
            }
        }

        BigDecimal protectedSavings = ledger == null ? BigDecimal.ZERO : amount(ledger.get("payday:goal")).max(BigDecimal.ZERO);
        BigDecimal reservedBills = ledger == null ? BigDecimal.ZERO : amount(ledger.get("payday:bills")).max(BigDecimal.ZERO);
        if (ledger != null && payday != null) {
            var seenBills = new HashSet<String>();
            if (spending != null) {
                for (var r : spending.allRows()) {
                    var m = r.message();
                    if (!ledger.on("reserve", m.fingerprint())) continue;
                    var bill = DueReminder.from(m, ledger);
                    if (bill != null && !bill.closed(ledger) && seenBills.add(bill.id())
                            && !bill.at().toLocalDate().isAfter(payday) && !bill.at().toLocalDate().isBefore(today)) {
                        reservedBills = reservedBills.add(CategorySplit.rupees(bill.paise()));
                    }
                }
            }
            for (var bill : DueReminder.all(null, ledger)) {
                if (ledger.on("reserve", bill.id()) && !bill.closed(ledger) && seenBills.add(bill.id())
                        && !bill.at().toLocalDate().isAfter(payday) && !bill.at().toLocalDate().isBefore(today)) {
                    reservedBills = reservedBills.add(CategorySplit.rupees(bill.paise()));
                }
            }
        }

        BigDecimal spentToday = spending == null ? BigDecimal.ZERO : spending.spendRupeesOnDay(today, zone);
        BigDecimal spentYesterday = spending == null ? BigDecimal.ZERO : spending.spendRupeesOnDay(today.minusDays(1), zone);
        // Freeze today's pace relative to start-of-day room if balance was reported before/adjusted by today's debits
        BigDecimal free = currentBalance.subtract(reservedBills).subtract(protectedSavings).max(BigDecimal.ZERO);
        BigDecimal pace = hasPayday
            ? free.divide(BigDecimal.valueOf(Math.max(1L, daysLeft)), 2, RoundingMode.DOWN)
            : BigDecimal.ZERO;
        BigDecimal leftToday = pace.subtract(spentToday);
        return new PaceSnapshot(
            currentBalance, accountLabel, balanceTimeMs, reservedBills, protectedSavings,
            free, daysLeft, pace, spentToday, spentYesterday, leftToday, hasPayday, hasBalance
        );
    }

    static BigDecimal latestReportedBalanceOf(List<BankBalances.History> histories) {
        BigDecimal total = BigDecimal.ZERO;
        for (var h : histories) {
            if (h.latest() != null && h.latest().amount() != null) {
                total = total.add(h.latest().amount());
            } else if (h.estimate() != null && h.estimate().amount() != null) {
                total = total.add(h.estimate().amount());
            }
        }
        return total;
    }

    static Today today(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted,
                       LocalDate today, ZoneId zone, List<BankBalances.History> histories) {
        return today(ledger, messages, adjusted, today, zone, histories, null);
    }

    static Today today(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted,
                       LocalDate today, ZoneId zone, List<BankBalances.History> histories,
                       SpendingLedger prepared) {
        LocalDate payday;
        try { payday = LocalDate.parse(ledger.get("payday:date")); }
        catch (DateTimeException missing) { payday = autoPayday(messages,today,zone); }
        long days = payday.toEpochDay() - today.toEpochDay();
        String manual = ledger.get("payday:balance");
        BigDecimal balance = manual.isEmpty() ? balanceOf(histories) : amount(manual);
        BigDecimal room = balance.subtract(amount(ledger.get("payday:goal"))).subtract(amount(ledger.get("payday:bills")));
        long since = ledger.number(ledger.get("payday:since"));
        var spending = prepared != null ? prepared : SpendingLedger.build(messages, ledger, adjusted, null, null, null, true, zone, System.currentTimeMillis());
        long nowMs = System.currentTimeMillis();
        BigDecimal spent = BigDecimal.ZERO;
        for (var r : spending.allRows()) {
            var m = r.message();
            var date = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
            if (date.isAfter(today)) continue;
            var cost = r.countsAsSpend(nowMs) ? CategorySplit.rupees(r.effectiveSpendPaise()) : BigDecimal.ZERO;
            if (date.equals(today)) spent = spent.add(cost);
            if (!manual.isEmpty() && m.date > since) room = room.subtract(cost);
            if (ledger.on("reserve", m.fingerprint())) {
                var bill = DueReminder.from(m, ledger);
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
            } catch (NumberFormatException ignored) { /* Expected malformed optional input; preserve the existing fallback. */}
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

        var spending = SpendingLedger.build(messages, ledger, adjusted, null, null, null, true, zone, System.currentTimeMillis());
        long nowMs = System.currentTimeMillis();
        BigDecimal allSpentToday = BigDecimal.ZERO;
        BigDecimal upiSpentToday = BigDecimal.ZERO;
        int upiPaymentsToday = 0;
        for (var r : spending.allRows()) {
            var m = r.message();
            var date = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
            if (date.isAfter(today)) continue;
            var cost = r.countsAsSpend(nowMs) ? CategorySplit.rupees(r.effectiveSpendPaise()) : BigDecimal.ZERO;
            if (cost.signum() <= 0) continue;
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
