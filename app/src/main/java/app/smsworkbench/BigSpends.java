package app.smsworkbench;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

record BigSpends(String fingerprint, long timestamp, String merchant, long paise) {
    static final int LIMIT = 10;
    private static final Comparator<BigSpends> ORDER = Comparator.comparingLong(BigSpends::paise).reversed()
        .thenComparing(Comparator.comparingLong(BigSpends::timestamp).reversed())
        .thenComparing(BigSpends::fingerprint);

    static List<BigSpends> top(SpendingLedger ledger, YearMonth month, ZoneId zone, long now) {
        var top = new ArrayList<BigSpends>(LIMIT + 1);
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        for (var row : ledger.allRows()) {
            if (!row.countsAsSpend(now)) continue;
            long at = Trip.effectiveMs(row.message(), zone);
            if (at < start || at >= end) continue;
            var payment = new BigSpends(row.message().fingerprint(), at, row.merchantDisplay(), row.effectiveSpendPaise());
            int index = java.util.Collections.binarySearch(top, payment, ORDER);
            if (index >= 0 || -index - 1 >= LIMIT) continue;
            top.add(-index - 1, payment);
            if (top.size() > LIMIT) top.remove(LIMIT);
        }
        return List.copyOf(top);
    }
}
