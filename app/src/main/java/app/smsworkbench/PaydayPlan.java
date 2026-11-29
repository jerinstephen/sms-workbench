package app.smsworkbench;

import java.math.*;
import java.time.*;
import java.util.List;

final class PaydayPlan {
    record Today(BigDecimal dayBudget, BigDecimal left, BigDecimal spent, long days, String invitation) {
        String caption() {
            return invitation.isEmpty() ? Trip.money(CategorySplit.paise(dayBudget)) + " a day · Payday in " + days
                + (days == 1 ? " day" : " days") : invitation;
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

    static BigDecimal amount(String value) {
        try { return new BigDecimal(value); } catch (NumberFormatException invalid) { return BigDecimal.ZERO; }
    }
}
