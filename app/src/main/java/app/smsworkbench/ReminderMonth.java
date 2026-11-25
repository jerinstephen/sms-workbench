package app.smsworkbench;

import java.time.*;
import java.util.*;

final class ReminderMonth {
    private ReminderMonth() {}

    static Map<LocalDate, List<DueReminder>> index(List<Ledger.Message> messages, DailyLedger data, ZoneId zone) {
        var days = new TreeMap<LocalDate, List<DueReminder>>();
        var seen = new HashSet<String>();
        for (var message : messages) {
            var reminder = DueReminder.from(message, data);
            if (reminder == null || !seen.add(reminder.id())) continue;
            var date = effective(reminder, data, zone).toLocalDate();
            days.computeIfAbsent(date, ignored -> new ArrayList<>()).add(reminder);
        }
        var order = Comparator.comparing((DueReminder reminder) -> reminder.closed(data))
            .thenComparing(reminder -> effective(reminder, data, zone))
            .thenComparing(DueReminder::label);
        days.values().forEach(day -> day.sort(order));
        return days;
    }

    static LocalDateTime effective(DueReminder reminder, DailyLedger data, ZoneId zone) {
        return reminder.closed(data) ? reminder.at()
            : LocalDateTime.ofInstant(Instant.ofEpochMilli(reminder.scheduleAt(data, zone)), zone);
    }
}
