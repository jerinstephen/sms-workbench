package app.smsworkbench;

import java.math.BigDecimal;

final class WidgetState {
    enum Kind { NORMAL, ON_TRACK, OVER_TODAY, LOCKED, HIDDEN, NOT_SET_UP, STALE, EMPTY }

    static Kind classify(boolean locked, boolean hidden, boolean notSetUp, boolean empty,
                         boolean overToday, boolean stale) {
        if (locked) return Kind.LOCKED;
        if (hidden) return Kind.HIDDEN;
        if (notSetUp) return Kind.NOT_SET_UP;
        if (empty) return Kind.EMPTY;
        if (overToday) return Kind.OVER_TODAY;
        if (stale) return Kind.STALE;
        return Kind.ON_TRACK;
    }

    static String statusLabel(Kind kind, String overMoney, String updatedTime) {
        return switch (kind) {
            case LOCKED -> "₹ •••• · Tap to unlock";
            case HIDDEN -> "Hidden · Tap to open";
            case NOT_SET_UP -> "Set up";
            case EMPTY -> "No data yet";
            case OVER_TODAY -> overMoney + " over today";
            case STALE -> updatedTime == null || updatedTime.isEmpty() ? "Updating" : "Updated " + updatedTime;
            case ON_TRACK, NORMAL -> "On track";
        };
    }

    static String footerLabel(Kind kind, String tomorrowMoney, String normalFooter, String updatedTime) {
        return switch (kind) {
            case LOCKED -> "₹ •••• · Tap to unlock";
            case HIDDEN -> "Hidden · Tap to open";
            case NOT_SET_UP -> "Set your payday";
            case EMPTY -> "Connect SMS or import data";
            case OVER_TODAY -> "Tomorrow " + tomorrowMoney;
            case STALE -> updatedTime == null || updatedTime.isEmpty() ? normalFooter : "Updated " + updatedTime;
            case ON_TRACK, NORMAL -> normalFooter;
        };
    }
}
