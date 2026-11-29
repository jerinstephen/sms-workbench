package app.smsworkbench;

/** Time rules shared by delivery and the settings UI. Minutes are local wall-clock minutes. */
final class NotificationPolicy {
    static boolean quiet(int minute, int start, int end) {
        return start == end || (start < end ? minute >= start && minute < end : minute >= start || minute < end);
    }
    static boolean allows(int level,int count,boolean merchantAlreadyAlerted) {
        int cap = level == 0 ? 1 : level == 1 ? 2 : 3;
        return !merchantAlreadyAlerted && count < cap;
    }
    static boolean retained(long timestamp, long now) {
        return timestamp <= now && now - timestamp < 30L * 86_400_000;
    }
}
