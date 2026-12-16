package app.smsworkbench;

import app.smsworkbench.core.format.MoneyFormat;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

record MoneyWidgetState(Status status, String header, String pill, String spent, String card, String upi,
                        String since, String unbilled, String period, String limit, String left,
                        String bill, String bank, float fraction, boolean over, boolean hasLimit,
                        boolean hasCard, boolean locked, boolean lowBalance) {
    enum Status { ON_TRACK, NEAR_LIMIT, OVER_LIMIT, NO_LIMIT_SET, NO_CARD_FOUND, LOCKED, EMPTY }
    enum Period { STATEMENT_CYCLE, CALENDAR_MONTH }
    static final Period SELECTED_PERIOD = Period.STATEMENT_CYCLE;
    static final Period ALL_PERIOD = Period.CALENDAR_MONTH;
    static final String MASK = "−₹•••";
    static final String ZERO = "−₹0";
    static final int DEFAULT_CLOSE = 19;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    record Settings(String selected, long limitPaise, int closeOverride, long alertPaise) {
        static final long DEFAULT_ALERT_PAISE = 600_000L;

        Settings(String selected, long limitPaise, int closeOverride) {
            this(selected, limitPaise, closeOverride, DEFAULT_ALERT_PAISE);
        }

        Period period() { return selected.isEmpty() ? ALL_PERIOD : SELECTED_PERIOD; }
    }

    private static String countdown(LocalDate today, LocalDate date) {
        long days = ChronoUnit.DAYS.between(today, date);
        return days == 0 ? "Today" : days == 1 ? "Tomorrow" : days + " Days";
    }

    private static String debt(long paise, boolean hidden) {
        return hidden ? MASK : "−" + MoneyFormat.compactPaise(paise);
    }

    static MoneyWidgetState build(SpendingLedger ledger, Map<CardAccounts.Id, Integer> closes,
                                  Settings settings, Long bankPaise, LocalDate today, ZoneId zone,
                                  long nowMs, boolean hidden) {
        var cycles = new HashMap<CardAccounts.Id, CardAccounts.Cycle>();
        LocalDate nextBill = null;
        boolean all = settings.period() == Period.CALENDAR_MONTH;
        for (var entry : closes.entrySet()) {
            if (!all && !settings.selected().equals(entry.getKey().toString())) continue;
            int day = settings.closeOverride() > 0 ? settings.closeOverride() : entry.getValue();
            var cycle = CardAccounts.cycle(today, day >= 1 && day <= 31 ? day : DEFAULT_CLOSE, 1);
            cycles.put(entry.getKey(), cycle);
            if (nextBill == null || cycle.end().isBefore(nextBill)) nextBill = cycle.end();
        }
        long cardToday = 0, upiToday = 0, charges = 0, monthly = 0;
        for (var row : ledger.allRows()) {
            if (!row.countsAsSpend(nowMs)) continue;
            boolean credit = row.creditCard();
            if (!credit && !"UPI".equals(row.methodName())) continue;
            var day = Trip.effectiveInstant(row.message(), zone).atZone(zone).toLocalDate();
            if (day.isAfter(today)) continue;
            long amount = row.effectiveSpendPaise();
            if (day.equals(today)) {
                if (credit) cardToday += amount;
                else upiToday += amount;
            }
            if (!day.isBefore(today.withDayOfMonth(1))) monthly += amount;
            if (credit) {
                var cycle = cycles.get(new CardAccounts.Id(row.bank(), row.accountSuffix()));
                if (cycle != null && !day.isBefore(cycle.start())) charges += amount;
            }
        }
        long total = cardToday + upiToday;
        long used = all ? monthly : charges;
        long limit = settings.limitPaise();
        boolean hasCard = !cycles.isEmpty();
        boolean configured = limit > 0 && (all || hasCard);
        boolean over = configured && used > limit;
        // ceil(limit * 7 / 10), without floating point drift or long overflow.
        boolean near = configured && used >= (limit / 10) * 7 + ((limit % 10) * 7 + 9) / 10;
        String pill = !configured ? "No Limit" : over ? "Over Limit" : near ? "Near Limit" : "On Track";
        Status status = hidden ? Status.LOCKED : !hasCard ? Status.NO_CARD_FOUND :
            !configured ? Status.NO_LIMIT_SET : over ? Status.OVER_LIMIT : near ? Status.NEAR_LIMIT :
            total == 0 ? Status.EMPTY : Status.ON_TRACK;
        String since = hasCard ? "Unbilled Card Spend" : "No Credit Card Found";
        String bank = hidden ? MASK : bankPaise == null ? "Unavailable" : MoneyFormat.compactPaise(bankPaise);
        return new MoneyWidgetState(status, "Today · " + DATE.format(today), hidden ? "Locked" : pill,
            debt(total, hidden), debt(cardToday, hidden), debt(upiToday, hidden), since, debt(charges, hidden),
            debt(used, hidden), hidden ? "₹•••" : MoneyFormat.compactPaise(limit),
            hidden ? "₹••• Left" : MoneyFormat.compactPaise(Math.abs(limit - used)) + (over ? " Over" : " Left"),
            hasCard ? countdown(today, nextBill) : "No Card", bank,
            hidden || !configured ? 0 : Math.min(1f, (float) used / limit),
            over && !hidden, configured, hasCard, hidden,
            !hidden && bankPaise != null && settings.alertPaise() > 0 && bankPaise < settings.alertPaise());
    }
}
