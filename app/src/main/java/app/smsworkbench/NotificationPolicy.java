package app.smsworkbench;

/** Time rules shared by delivery and the settings UI. Minutes are local wall-clock minutes. */
final class NotificationPolicy {
    static boolean quiet(int minute, int start, int end) {
        return start == end || (start < end ? minute >= start && minute < end : minute >= start || minute < end);
    }
    static long nextAllowed(long at, java.time.ZoneId zone, boolean enabled, int start, int end) {
        if (!enabled) return at;
        if (start == end) return Long.MAX_VALUE;
        var local = java.time.Instant.ofEpochMilli(at).atZone(zone);
        int minute = local.getHour() * 60 + local.getMinute();
        if (!quiet(minute, start, end)) return at;
        var next = local.toLocalDate().atTime(end / 60, end % 60).atZone(zone);
        if (!next.isAfter(local)) next = next.plusDays(1);
        return next.toInstant().toEpochMilli();
    }

    static boolean allows(int level,int count,boolean merchantAlreadyAlerted) {
        int cap = level == 0 ? 1 : level == 1 ? 2 : 3;
        return !merchantAlreadyAlerted && count < cap;
    }
    static boolean retained(long timestamp, long now) {
        return timestamp <= now && now - timestamp < 30L * 86_400_000;
    }
}
