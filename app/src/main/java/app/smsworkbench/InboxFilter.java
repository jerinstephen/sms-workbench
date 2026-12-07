package app.smsworkbench;
import app.smsworkbench.domain.text.SmsNumbers;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

record InboxFilter(Direction direction, LocalDate from, LocalDate through, String sender, boolean hasNumber) {
    enum Direction { ANY, RECEIVED, SENT }

    static final InboxFilter DEFAULT = new InboxFilter(Direction.ANY, null, null, "", false);

    InboxFilter {
        sender = sender.trim().toLowerCase(Locale.ROOT);
    }

    int activeCount() {
        return (direction == Direction.ANY ? 0 : 1) + (from == null && through == null ? 0 : 1)
            + (sender.isEmpty() ? 0 : 1) + (hasNumber ? 1 : 0);
    }

    boolean matches(Ledger.Message item, ZoneId zone, String displayName) {
        if (direction == Direction.RECEIVED && item.type != 1 || direction == Direction.SENT && item.type != 2) {
            return false;
        }
        if (from != null || through != null) {
            LocalDate day = Instant.ofEpochMilli(item.date).atZone(zone).toLocalDate();
            if (from != null && day.isBefore(from) || through != null && day.isAfter(through)) return false;
        }
        if (!sender.isEmpty() && !item.sender.toLowerCase(Locale.ROOT).contains(sender)
                && !displayName.toLowerCase(Locale.ROOT).contains(sender)) return false;
        return !hasNumber || !SmsNumbers.find(item.body).isEmpty();
    }
}
