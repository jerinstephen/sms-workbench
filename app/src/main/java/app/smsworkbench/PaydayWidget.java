package app.smsworkbench;

import java.math.*;
import java.time.*;
import java.util.*;

public final class PaydayWidget extends SpendingWidget {
    static final String OPEN = "app.smsworkbench.PAYDAY";
    static String allowance(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted, LocalDate today, ZoneId zone) {
        return allowance(ledger, messages, adjusted, today, zone, null);
    }

    static String allowance(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted, LocalDate today, ZoneId zone, List<BankBalances.History> knownAccounts) {
        String date = ledger.get("payday:date");
        var payday = date.isEmpty() ? predictedPayday(messages, today, zone) : LocalDate.parse(date);
        if (payday == null) return "Enter payday or import recurring salary credits";
        long days = payday.toEpochDay() - today.toEpochDay();
        if (days <= 0) return "Payday reached · update your plan";
        String entered = ledger.get("payday:balance");
        var balance = entered.isEmpty() ? detectedBalance(messages, zone, knownAccounts) : new BigDecimal(entered);
        if (balance == null) return "Enter a balance or import an account balance SMS";
        BigDecimal room = balance.subtract(amount(ledger.get("payday:goal"))).subtract(amount(ledger.get("payday:bills")));
        for (var message : messages) {
            if (!ledger.on("reserve",message.fingerprint())) continue;
            var bill = DueReminder.from(message,ledger);
            if (bill != null && !bill.closed(ledger) && bill.at().toLocalDate().isBefore(payday))
                room = room.subtract(CategorySplit.rupees(bill.paise()));
        }
        long since = entered.isEmpty() ? Long.MAX_VALUE : Long.parseLong(ledger.get("payday:since"));
        for (var m : messages) if (m.date > since && !Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate().isAfter(today))
            room = room.subtract(Ledger.total(ledger.allocations(adjusted,m)));
        if (room.signum() < 0) return Trip.money(CategorySplit.paise(room.abs())) + " short of your reserves";
        return Trip.money(CategorySplit.paise(room.divide(BigDecimal.valueOf(days),2,RoundingMode.DOWN))) + " per day · " + days + " days · " + (date.isEmpty() ? "estimated payday " : "payday ") + payday;
    }

    private static BigDecimal amount(String value) { return value.isEmpty() ? BigDecimal.ZERO : new BigDecimal(value); }

    static BigDecimal detectedBalance(List<Ledger.Message> messages, ZoneId zone, List<BankBalances.History> knownAccounts) {
        var accounts = knownAccounts == null ? BankBalances.history(messages, zone) : knownAccounts;
        if (accounts.size() == 1) return accounts.get(0).estimate().amount();
        Ledger.Message latestSalary = null;
        for (var item : messages) {
            var tx = item.transaction();
            if (tx != null && tx.kind == FinanceSms.Kind.CREDIT && "Salary".equals(MonthAnalytics.source(item.body))
                && (latestSalary == null || item.date > latestSalary.date)) latestSalary = item;
        }
        if (latestSalary == null) return null;
        String label = BankBalances.accountLabel(latestSalary);
        for (var history : accounts) {
            var source = history.latest();
            if (!source.account().isEmpty() && label.equals(source.bank() + " · •••• " + source.account())) return history.estimate().amount();
        }
        return null;
    }

    static LocalDate predictedPayday(List<Ledger.Message> messages, LocalDate today, ZoneId zone) {
        var dates = new TreeSet<LocalDate>();
        for (var message : messages) {
            var tx = message.transaction();
            if (tx == null || tx.kind != FinanceSms.Kind.CREDIT || !"Salary".equals(MonthAnalytics.source(message.body))) continue;
            var day = Instant.ofEpochMilli(message.date).atZone(zone).toLocalDate();
            if (!day.isAfter(today)) dates.add(day);
        }
        if (dates.size() < 2) return null;
        var latest = dates.last();
        var prior = dates.lower(latest);
        long interval = latest.toEpochDay() - prior.toEpochDay();
        if (interval < 26 || interval > 35 || today.toEpochDay() - latest.toEpochDay() > 35) return null;
        var month = YearMonth.from(latest).plusMonths(1);
        var expected = latest.equals(YearMonth.from(latest).atEndOfMonth()) && prior.equals(YearMonth.from(prior).atEndOfMonth())
            ? month.atEndOfMonth() : month.atDay(Math.min(latest.getDayOfMonth(), month.lengthOfMonth()));
        return expected.isAfter(today) ? expected : null;
    }
}
