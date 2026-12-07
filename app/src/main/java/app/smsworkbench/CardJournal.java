package app.smsworkbench;
import android.content.Context;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Backup-safe card configuration/reminders use the existing journal, without introducing obligations. */
final class CardJournal {
    static String configKey(String card) { return "card-config:" + card; }
    static DailyLedger settings(DailyLedger d, String card, int close, int due, String limit, String budget, int marker, BigDecimal rate) {
        return d.with(configKey(card), close + "|" + due + "|" + limit + "|" + budget)
            .with("card-marker:" + card, Integer.toString(marker)).with("card-rate:" + card, rate.toPlainString());
    }
    static void syncPreferences(Context c, DailyLedger d) {
        var p = c.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
        var edit = p.edit();
        boolean changed = false;
        for (String key : d.keys()) if (key.startsWith("card-config:")) {
            String[] n = d.get(key).split("\\|", -1);
            if (n.length != 4) continue;
            try {
                int close = Integer.parseInt(n[0]), due = Integer.parseInt(n[1]);
                if (close < 1 || close > 31 || due < 1 || due > 31) continue;
                String id = key.substring("card-config:".length());
                if (p.getInt("close:" + id, 0) == close && p.getInt("due:" + id, 0) == due
                    && p.getString("limit:" + id, "").equals(n[2]) && p.getString("budget:" + id, "").equals(n[3])) continue;
                edit.putInt("close:" + id, close).putInt("due:" + id, due).putString("limit:" + id, n[2]).putString("budget:" + id, n[3]);
                changed = true;
            } catch (NumberFormatException invalid) { /* Ignore malformed optional backup settings. */ }
        }
        if (changed) edit.commit();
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
