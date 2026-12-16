package app.smsworkbench;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

final class WidgetStateRepository {
    static MoneyWidgetState money(SpendingLedger ledger, Map<CardAccounts.Id, Integer> closes,
                                  MoneyWidgetState.Settings settings, Long bankPaise,
                                  LocalDate today, ZoneId zone, long now, boolean hidden) {
        return MoneyWidgetState.build(ledger, closes, settings, bankPaise, today, zone, now, hidden);
    }
}
