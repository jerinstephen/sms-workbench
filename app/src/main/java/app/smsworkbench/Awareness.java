package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class Awareness {
    record Summary(String total, String comparison) {
        static final Summary EMPTY = new Summary("", "");
    }

    static Map<String, BigDecimal> monthTotals(WorkbenchData data, Ledger.Message incoming, ZoneId zone) {
        var month = YearMonth.from(Instant.ofEpochMilli(incoming.date).atZone(zone));
        var totals = new TreeMap<String, BigDecimal>();
        var adjustments = data.adjustments();
        var current = incoming;
        for (var row : data.inbox().messages()) {
            if (!month.equals(YearMonth.from(Instant.ofEpochMilli(row.date).atZone(zone)))) continue;
            if (row.fingerprint().equals(incoming.fingerprint())) {
                current = row;
                continue;
            }
            data.daily().allocations(adjustments, row).forEach((k,v) -> totals.merge(k,v,BigDecimal::add));
        }
        var categories = data.daily().allocations(adjustments,current);
        totals.keySet().retainAll(categories.keySet());
        categories.forEach((k,v) -> totals.merge(k,v,BigDecimal::add));
        return totals;
    }

    static String comparison(BigDecimal amount, BigDecimal daily, BigDecimal income) {
        var lines = new ArrayList<String>();
        if (daily.signum() > 0) lines.add("About " + ratio(amount,daily) + " days of safe-to-spend");
        if (income.signum() > 0) lines.add("About " + ratio(amount.multiply(BigDecimal.valueOf(160)),income) + " hours of work");
        return String.join("\n",lines);
    }

    private static String ratio(BigDecimal amount, BigDecimal unit) {
        return amount.divide(unit,1,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    static String totalLine(WorkbenchData data, Ledger.Message sms, ZoneId zone) {
        var month = YearMonth.from(Instant.ofEpochMilli(sms.date).atZone(zone));
        var parts = new ArrayList<String>();
        monthTotals(data,sms,zone).forEach((category,total) -> {
            var budget = data.daily().budget(month,category);
            parts.add(data.daily().displayName(category) + ": " + Trip.money(CategorySplit.paise(total))
                + (budget > 0 ? " of " + Trip.money(budget) : ""));
        });
        return parts.isEmpty() ? "" : String.join(" · ", parts) + " · based on SMS detected";
    }
}
