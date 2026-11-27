package app.smsworkbench;

import java.math.*;
import java.time.*;
import java.util.List;

public final class PaydayWidget extends SpendingWidget {
    static final String OPEN = "app.smsworkbench.PAYDAY";
    static String allowance(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted, LocalDate today, ZoneId zone) {
        String date = ledger.get("payday:date");
        if (date.isEmpty()) return "Set up your payday plan";
        long days = LocalDate.parse(date).toEpochDay() - today.toEpochDay();
        if (days <= 0) return "Payday reached · update your balance";
        BigDecimal room = new BigDecimal(ledger.get("payday:balance")).subtract(new BigDecimal(ledger.get("payday:goal")))
            .subtract(new BigDecimal(ledger.get("payday:bills")));
        for (var message : messages) {
            if (!ledger.on("reserve",message.fingerprint())) continue;
            var bill = DueReminder.from(message,ledger);
            if (bill != null && !bill.closed(ledger) && bill.at().toLocalDate().isBefore(LocalDate.parse(date)))
                room = room.subtract(CategorySplit.rupees(bill.paise()));
        }
        long since = Long.parseLong(ledger.get("payday:since"));
        for (var m : messages) if (m.date > since && !Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate().isAfter(today))
            room = room.subtract(Ledger.total(ledger.allocations(adjusted,m)));
        if (room.signum() < 0) return Trip.money(CategorySplit.paise(room.abs())) + " short of your reserves";
        return Trip.money(CategorySplit.paise(room.divide(BigDecimal.valueOf(days),2,RoundingMode.DOWN))) + " per day · " + days + " days";
    }
}
