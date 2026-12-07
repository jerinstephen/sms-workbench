package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class Awareness {
    record Summary(String total, String comparison) {
        static final Summary EMPTY = new Summary("", "");
    }

    static final class MonthIndex {
        final WorkbenchData source;
        final YearMonth month;
        final ZoneId zone;
        final FinanceAdjustments adjustments;
        final Map<String,Ledger.Message> rows = new HashMap<>();
        final Map<String,BigDecimal> totals = new HashMap<>();

        MonthIndex(WorkbenchData source,YearMonth month,ZoneId zone) {
            this.source=source;
            this.month=month;
            this.zone=zone;
            adjustments=source.adjustments();
            long nowMs = System.currentTimeMillis();
            var spending = SpendingLedger.build(source.inbox().messages(), source.daily(), adjustments, null, null, null, true, zone, nowMs);
            for (var r : spending.allRows()) {
                var row = r.message();
                if (!month.equals(YearMonth.from(Instant.ofEpochMilli(row.date).atZone(zone)))) continue;
                rows.put(row.fingerprint(), row);
                if (r.countsAsSpend(nowMs)) {
                    r.categoryPaise().forEach((k, v) -> totals.merge(k, CategorySplit.rupees(v), BigDecimal::add));
                }
            }
        }

        Map<String,BigDecimal> forDebit(Ledger.Message sms) {
            String id=sms.fingerprint();
            if (source.inbox().deleted().contains(id)) return new TreeMap<>();
            var stored=rows.get(id);
            var parts=source.daily().allocations(adjustments,stored==null?sms:stored);
            var result=new TreeMap<String,BigDecimal>();
            parts.forEach((k,v)->result.put(k,totals.getOrDefault(k,BigDecimal.ZERO).add(stored==null?v:BigDecimal.ZERO)));
            return result;
        }
    }

    static Map<String,BigDecimal> monthTotals(WorkbenchData data,Ledger.Message sms,ZoneId zone) {
        return new MonthIndex(data,YearMonth.from(Instant.ofEpochMilli(sms.date).atZone(zone)),zone).forDebit(sms);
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
        return format(data.daily(),month,monthTotals(data,sms,zone));
    }

    static String format(DailyLedger journal,YearMonth month,Map<String,BigDecimal> totals) {
        var parts = new ArrayList<String>();
        totals.forEach((category,total) -> {
            var budget = journal.budget(month,category);
            parts.add(journal.displayName(category) + ": " + MoneyFormat.compact(total)
                + (budget > 0 ? " of " + MoneyFormat.compactPaise(budget) : ""));
        });
        return parts.isEmpty() ? "" : String.join(" · ", parts) + " · based on SMS detected";
    }
}
