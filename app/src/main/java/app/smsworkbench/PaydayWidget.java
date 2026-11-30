package app.smsworkbench;

import java.math.*;
import java.time.*;
import java.util.List;

public final class PaydayWidget extends SpendingWidget {
    static final String OPEN = "app.smsworkbench.PAYDAY";

    static LocalDate autoPayday(List<Ledger.Message> messages, LocalDate today, ZoneId zone) {
        return PaydayPlan.autoPayday(messages,today,zone);
    }
    static BigDecimal autoBalance(List<Ledger.Message> messages, ZoneId zone) {
        return PaydayPlan.autoBalance(messages,zone);
    }
    static String allowance(DailyLedger ledger, List<Ledger.Message> messages, FinanceAdjustments adjusted, LocalDate today, ZoneId zone) {
        var plan = PaydayPlan.today(ledger,messages,adjusted,today,zone,BankBalances.history(messages,zone,ledger));
        return plan.invitation().isEmpty() ? Trip.money(CategorySplit.paise(plan.left())) + " left today · " + plan.caption() : plan.invitation();
    }
}
