package app.smsworkbench;

import java.math.*;
import java.time.*;
import java.util.List;

public final class PaydayWidget extends SpendingWidget {
    static final String OPEN = "app.smsworkbench.PAYDAY";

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
        var histories = BankBalances.history(messages, zone);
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

    static String allowance(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted, LocalDate today, ZoneId zone) {
        String dateStr = ledger.get("payday:date");
        LocalDate paydayDate;
        if (dateStr.isEmpty()) {
            paydayDate = autoPayday(messages, today, zone);
        } else {
            try {
                paydayDate = LocalDate.parse(dateStr);
            } catch (Exception e) {
                paydayDate = autoPayday(messages, today, zone);
            }
        }

        long days = paydayDate.toEpochDay() - today.toEpochDay();
        if (days <= 0) return "Payday reached · update your balance";

        String balStr = ledger.get("payday:balance");
        BigDecimal balance;
        if (balStr.isEmpty()) {
            balance = autoBalance(messages, zone);
        } else {
            try {
                balance = new BigDecimal(balStr);
            } catch (Exception e) {
                balance = autoBalance(messages, zone);
            }
        }

        String goalStr = ledger.get("payday:goal");
        BigDecimal goal = goalStr.isEmpty() ? BigDecimal.ZERO : new BigDecimal(goalStr);

        String billsStr = ledger.get("payday:bills");
        BigDecimal bills = billsStr.isEmpty() ? BigDecimal.ZERO : new BigDecimal(billsStr);

        BigDecimal room = balance.subtract(goal).subtract(bills);
        for (var message : messages) {
            if (!ledger.on("reserve", message.fingerprint())) continue;
            var bill = DueReminder.from(message, ledger);
            if (bill != null && !bill.closed(ledger) && bill.at().toLocalDate().isBefore(paydayDate))
                room = room.subtract(CategorySplit.rupees(bill.paise()));
        }

        String sinceStr = ledger.get("payday:since");
        long since = sinceStr.isEmpty() ? 0L : Long.parseLong(sinceStr);
        for (var m : messages) {
            if (m.date > since && !Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate().isAfter(today))
                room = room.subtract(Ledger.total(ledger.allocations(adjusted, m)));
        }

        if (room.signum() < 0) return Trip.money(CategorySplit.paise(room.abs())) + " short of your reserves";
        return Trip.money(CategorySplit.paise(room.divide(BigDecimal.valueOf(days), 2, RoundingMode.DOWN))) + " per day · " + days + " days";
    }
}
