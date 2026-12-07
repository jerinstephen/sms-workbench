package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** A user-confirmed weekly limit, independent of bank balance and the payday plan. */
final class WeeklyAllowance {
    static final String AMOUNT = "plan:weekly:amount";
    static final String CATEGORIES = "plan:weekly:categories";

    record Snapshot(LocalDate start, BigDecimal allowance, BigDecimal spent) {
        boolean enabled() { return allowance.signum() > 0; }
        BigDecimal remaining() { return allowance.subtract(spent); }
        String status() {
            return MoneyFormat.compact(remaining().abs())
                + (remaining().signum() < 0 ? " over weekly allowance" : " left this week");
        }
    }

    static LocalDate start(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    static BigDecimal amount(DailyLedger daily) {
        String raw = daily.get(AMOUNT);
        if (!raw.matches("[0-9]{1,11}(\\.[0-9]{1,2})?")) return BigDecimal.ZERO;
        return new BigDecimal(raw);
    }

    // Empty means all personal spending; selected categories can exclude essentials.
    static Set<String> categories(DailyLedger daily) {
        String raw = daily.get(CATEGORIES);
        return raw.isEmpty() ? Set.of() : new LinkedHashSet<>(Arrays.asList(raw.split("\n")));
    }

    static BigDecimal included(DailyLedger daily, Map<String, BigDecimal> totals) {
        var selected = categories(daily);
        BigDecimal sum = BigDecimal.ZERO;
        for (var entry : totals.entrySet()) {
            if (selected.isEmpty() || selected.contains(entry.getKey())) sum = sum.add(entry.getValue());
        }
        return sum;
    }

    static Snapshot from(DailyLedger daily, LocalDate today, Map<String, BigDecimal> totals) {
        return new Snapshot(start(today), amount(daily), included(daily, totals));
    }

    static Snapshot from(DailyLedger daily, SpendingLedger spending, ZoneId zone, long nowMs) {
        LocalDate today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        long first = start(today).atStartOfDay(zone).toInstant().toEpochMilli();
        return from(daily, today, spending.categoryTotalsBetween(first, nowMs + 1));
    }

    /** Reconcile receipts awaiting import without replacing saved edits or reviving deleted SMS. */
    static List<Ledger.Message> pending(Archive.State saved, List<Ledger.Message> receipts, ZoneId zone, long nowMs) {
        long first = start(Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate())
            .atStartOfDay(zone).toInstant().toEpochMilli();
        var known = new HashSet<>(saved.deleted());
        saved.messages().forEach(m -> known.add(m.fingerprint()));
        var result = new ArrayList<Ledger.Message>();
        for (var sms : receipts) {
            if (sms.date >= first && sms.date <= nowMs && known.add(sms.fingerprint())) result.add(sms);
        }
        return result;
    }
}
