package app.smsworkbench;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Backup-safe card configuration/reminders use the existing journal, without introducing obligations. */
final class CardJournalData {
    static String configKey(String card) { return "card-config:" + card; }
    static DailyLedger settings(DailyLedger d, String card, int close, int due, String limit, String budget, int marker, BigDecimal rate) {
        return d.with(configKey(card), close + "|" + due + "|" + limit + "|" + budget)
            .with("card-marker:" + card, Integer.toString(marker)).with("card-rate:" + card, rate.toPlainString());
    }
    static DailyLedger reminders(DailyLedger d, String card, String label, LocalDate due, BigDecimal amount, Set<Integer> leads) {
        String group = card + "@" + due;
        var next = d;
        for (int lead : List.of(0, 1, 3, 7)) {
            String id = "cardplan:" + group + ":" + lead;
            next = next.with("manualbill:" + id, "").with("notified:" + id, "").with("paid:" + id, "");
            if (!leads.contains(lead)) continue;
            // Zero reservation: a reminder must not duplicate the existing card liability.
            next = next.with("manualbill:" + id, label.replace('|', ' ') + " Card Payment|" + due.minusDays(lead) + "|0")
                .with("cardplan-amount:" + id, Long.toString(CategorySplit.paise(amount)))
                .with("cardplan-group:" + id, group).with("cardplan-card:" + id, card)
                .with("cardplan-due:" + id, due.toString());
        }
        return next;
    }
    static DailyLedger markReminderPaid(DailyLedger d, String id) {
        String group = d.get("cardplan-group:" + id);
        var next = d.with("paid:" + id, "1");
        if (!group.isEmpty()) for (String key : d.keys()) if (key.startsWith("cardplan-group:") && d.get(key).equals(group))
            next = next.with("paid:" + key.substring("cardplan-group:".length()), "1");
        return next;
    }
    static DailyLedger closeCardReminders(DailyLedger d, String card) {
        var next = d;
        for (String key : d.keys()) if (key.startsWith("cardplan-card:") && d.get(key).equals(card))
            next = markReminderPaid(next, key.substring("cardplan-card:".length()));
        return next;
    }
}
