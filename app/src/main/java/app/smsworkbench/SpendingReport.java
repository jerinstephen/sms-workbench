package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class SpendingReport {
    final YearMonth month;
    final Map<String, BigDecimal> totals;
    final Map<String, Integer> counts = new TreeMap<>();
    final BigDecimal total;
    private int expenseCount;
    final boolean personalShares;
    final BigDecimal previousTotal;
    final List<Map.Entry<String, BigDecimal>> ranked;

    SpendingReport(YearMonth month, Map<String, BigDecimal> totals, BigDecimal previousTotal,
                   Iterable<Ledger.Message> messages, ZoneId zone) {
        this(month, totals, previousTotal, messages, zone, FinanceAdjustments.EMPTY);
    }

    SpendingReport(YearMonth month, Map<String, BigDecimal> totals, BigDecimal previousTotal,
                   Iterable<Ledger.Message> messages, ZoneId zone, FinanceAdjustments adjustments) {
        this(month, totals, previousTotal, messages, zone, adjustments, DailyLedger.EMPTY);
    }

    SpendingReport(YearMonth month, Map<String, BigDecimal> totals, BigDecimal previousTotal,
                   Iterable<Ledger.Message> messages, ZoneId zone, FinanceAdjustments adjustments, DailyLedger daily) {
        this(month, totals, previousTotal, buildSpending(messages, daily, adjustments, zone), zone);
    }

    SpendingReport(YearMonth month, Map<String, BigDecimal> totals, BigDecimal previousTotal,
                   SpendingLedger spending, ZoneId zone) {
        this.month = month;
        this.totals = totals;
        this.total = Ledger.total(totals);
        this.previousTotal = previousTotal;
        this.ranked = new ArrayList<>(totals.entrySet());
        ranked.sort(Map.Entry.<String, BigDecimal>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        boolean splitWithPeople = false;
        long nowMs = System.currentTimeMillis();
        if (spending != null) {
            for (var r : spending.allRows()) {
                var message = r.message();
                if (YearMonth.from(Trip.effectiveInstant(message, zone).atZone(zone)).equals(month) && r.countsAsSpend(nowMs)) {
                    var allocations = r.categoryPaise();
                    if (allocations.isEmpty()) continue;
                    splitWithPeople |= message.hasPeople();
                    expenseCount++;
                    allocations.keySet().forEach(category -> counts.merge(category, 1, Integer::sum));
                }
            }
        }
        this.personalShares = splitWithPeople;
    }

    SpendingReport(YearMonth month, Map<String, BigDecimal> totals, Map<String, Integer> precomputedCounts,
                   int expenseCount, boolean personalShares, BigDecimal previousTotal) {
        this.month = month;
        this.totals = totals;
        this.total = Ledger.total(totals);
        this.previousTotal = previousTotal;
        this.ranked = new ArrayList<>(totals.entrySet());
        ranked.sort(Map.Entry.<String, BigDecimal>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        if (precomputedCounts != null) {
            this.counts.putAll(precomputedCounts);
        }
        this.expenseCount = expenseCount;
        this.personalShares = personalShares;
    }

    private static SpendingLedger buildSpending(Iterable<Ledger.Message> messages, DailyLedger daily,
                                                FinanceAdjustments adjustments, ZoneId zone) {
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        var msgList = new ArrayList<Ledger.Message>();
        if (messages != null) {
            for (var message : messages) {
                if (ParsedSmsIndex.isFinancial(message)) msgList.add(message);
            }
        }
        return SpendingLedger.build(msgList, safeDaily, adjustments, null, null, null, true, zone, System.currentTimeMillis());
    }

    int count() {
        return expenseCount;
    }

    String largestKnownCategory() {
        for (var item : ranked) {
            if (!"Other".equals(item.getKey()) && !"Payments".equals(item.getKey())) return item.getKey();
        }
        return null;
    }

    String stats() {
        var result = new StringBuilder("Month: ").append(month)
            .append("\nDetected total: INR ").append(total.toPlainString())
            .append("\nDetected expenses: ").append(count());
        if (count() > 0) result.append("\nAverage expense: INR ")
            .append(total.divide(BigDecimal.valueOf(count()), 2, RoundingMode.HALF_UP).toPlainString());
        if (personalShares) result.append("\nTotals use your personal share of split expenses.");
        if (previousTotal != null) {
            BigDecimal difference = total.subtract(previousTotal);
            result.append("\nPrevious month (").append(month.minusMonths(1)).append("): INR ")
                .append(previousTotal.toPlainString())
                .append("\nChange in detected spending: ").append(difference.signum() > 0 ? "+" : "")
                .append("INR ").append(difference.toPlainString());
            if (previousTotal.signum() > 0) {
                result.append(" (").append(difference.signum() > 0 ? "+" : "")
                    .append(percent(difference, previousTotal)).append(")");
            }
            result.append("\nMonth coverage may differ, especially for a month in progress.");
        }
        result.append("\n\nCategories ranked by spending");
        for (var item : ranked) {
            int count = counts.getOrDefault(item.getKey(), 0);
            result.append("\n").append(item.getKey()).append(": INR ").append(item.getValue().toPlainString())
                .append(" | ").append(percent(item.getValue(), total))
                .append(" | ").append(count).append(count == 1 ? " expense" : " expenses");
        }
        if (counts.values().stream().mapToInt(Integer::intValue).sum() > count()) {
            result.append("\nSplit expenses count once overall and appear in each category they fund.");
        }
        String highest = largestKnownCategory();
        if (highest != null) result.append("\n\nLargest identified spending area: ").append(highest);
        if (totals.containsKey("Other")) result.append("\nOther is unclassified. Review those expenses before interpreting that amount.");
        if (totals.containsKey("Payments")) result.append("\nPayments may include ambiguous payment alerts.");
        return result.toString();
    }

    String prompt() {
        return "Write a spending report from the SMS-detected INR statistics below. Include an executive summary, "
            + "a ranked category table with amounts, percentages and transaction counts, the biggest identified spending areas, "
            + "and three realistic next steps. Treat Other as unclassified and Payments as ambiguous. "
            + "Flag partial coverage and any period comparison limitations. Do not infer merchants, recurring charges, "
            + "or savings amounts without evidence.\n\n" + stats();
    }

    static String percent(BigDecimal part, BigDecimal total) {
        return total.signum() == 0 ? "0.0%" : part.movePointRight(2).divide(total, 1, RoundingMode.HALF_UP).toPlainString() + "%";
    }
}
