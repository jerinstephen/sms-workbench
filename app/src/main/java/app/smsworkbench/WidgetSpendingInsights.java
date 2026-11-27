package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;

record WidgetSpendingInsights(BigDecimal today, BigDecimal yesterday, BigDecimal monthAverage,
        List<Category> daily, List<Category> monthly, List<Category> overBudget, BigDecimal categoryBudget, BigDecimal budgetedSpend, BigDecimal planLimit) {
    record Category(String name, BigDecimal amount) {}

    static WidgetSpendingInsights from(WorkbenchData data, FinanceAdjustments adjustments, LocalDate today, ZoneId zone) {
        LocalDate yesterday = today.minusDays(1);
        YearMonth month = YearMonth.from(today);
        long start = (yesterday.isBefore(month.atDay(1)) ? yesterday : month.atDay(1))
            .atStartOfDay(zone).toInstant().toEpochMilli();
        long end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var journal = data.daily();
        var daily = new HashMap<String, BigDecimal>();
        var monthly = new HashMap<String, BigDecimal>();
        BigDecimal previous = BigDecimal.ZERO;
        for (var message : data.inbox().messages()) {
            if (message.date < start || message.date >= end) continue;
            var day = Instant.ofEpochMilli(message.date).atZone(zone).toLocalDate();
            for (var allocation : journal.allocations(adjustments, message).entrySet()) {
                if (day.equals(today)) daily.merge(allocation.getKey(), allocation.getValue(), BigDecimal::add);
                if (YearMonth.from(day).equals(month)) monthly.merge(allocation.getKey(), allocation.getValue(), BigDecimal::add);
                if (day.equals(yesterday)) previous = previous.add(allocation.getValue());
            }
        }
        var over = new ArrayList<Category>();
        monthly.forEach((id, spent) -> {
            long budget = journal.budget(month, id);
            if (budget > 0) {
                var excess = spent.subtract(CategorySplit.rupees(budget));
                if (excess.signum() > 0) over.add(new Category(journal.displayName(id), excess));
            }
        });
        over.sort(Comparator.comparing(Category::amount).reversed().thenComparing(Category::name));
        BigDecimal average = Ledger.total(monthly).divide(BigDecimal.valueOf(today.getDayOfMonth()), 2, RoundingMode.HALF_UP);
        BigDecimal limits = BigDecimal.ZERO, budgetedSpend = BigDecimal.ZERO;
        for (String id : journal.categories()) {
            long cap = journal.budget(month, id);
            if (cap <= 0) continue;
            limits = limits.add(CategorySplit.rupees(cap));
            budgetedSpend = budgetedSpend.add(monthly.getOrDefault(id, BigDecimal.ZERO));
        }
        String income = journal.get("plan:" + month + ":income");
        String goal = journal.get("plan:" + month + ":goal");
        BigDecimal planLimit = income.isEmpty() || goal.isEmpty() ? null : new BigDecimal(income).subtract(new BigDecimal(goal));
        return new WidgetSpendingInsights(Ledger.total(daily), previous, average, categories(daily, journal), categories(monthly, journal), over, limits, budgetedSpend, planLimit);
    }

    private static List<Category> categories(Map<String, BigDecimal> source, DailyLedger journal) {
        return source.entrySet().stream().filter(row -> row.getValue().signum() > 0)
            .map(row -> new Category(journal.displayName(row.getKey()), row.getValue()))
            .sorted(Comparator.comparing(Category::amount).reversed().thenComparing(Category::name))
            .collect(java.util.stream.Collectors.toList());
    }
}
