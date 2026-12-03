package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;

record MonthlyOutlook(BigDecimal emi, BigDecimal bills, BigDecimal utilities, BigDecimal nextSpend,
        BigDecimal nextSavings, BigDecimal everydayForecast, BigDecimal available, int points, boolean observed, BigDecimal nextSalary, boolean inferredFixed) {
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private static BigDecimal setting(DailyLedger journal, YearMonth month, String field, BigDecimal fallback) {
        String raw = journal.get("plan:" + month + ":" + field);
        return raw.isEmpty() ? fallback : new BigDecimal(raw);
    }

    static MonthlyOutlook from(WorkbenchData data, LocalDate today, ZoneId zone, ExpenseForecast.Model model) {
        var current = YearMonth.from(today);
        var next = current.plusMonths(1);
        var previous = current.minusMonths(1);
        var journal = data.daily();
        var adjusted = data.adjustments();
        var history = new HashMap<LocalDate, Double>();
        var spendDays = new HashSet<LocalDate>();
        BigDecimal[] last = {ZERO, ZERO, ZERO}, paid = {ZERO, ZERO, ZERO};
        String[] fields = {"emi", "bills", "utilities"};
        BigDecimal everyday = ZERO;
        LocalDate first = null;
        boolean priorActivity = false;
        BigDecimal currentPay = ZERO, previousPay = ZERO;
        long nowMs = System.currentTimeMillis();
        var spending = SpendingLedger.build(data.inbox().messages(), journal, adjusted, null, null, null, true, zone, nowMs);
        for (var r : spending.allRows()) {
            var msg = r.message();
            LocalDate day = Instant.ofEpochMilli(msg.date).atZone(zone).toLocalDate();
            if (day.isAfter(today)) continue;
            if ((current.equals(YearMonth.from(day)) || previous.equals(YearMonth.from(day))) && !msg.toll
                    && r.flowType() == FlowType.INCOME
                    && msg.transaction() != null && msg.transaction().kind == FinanceSms.Kind.CREDIT
                    && MonthAnalytics.source(msg.body).equals("Salary")
                    && !adjusted.duplicates().contains(msg.fingerprint()) && !adjusted.repayments().contains(msg.fingerprint())) {
                if (current.equals(YearMonth.from(day))) currentPay = currentPay.add(msg.transaction().amount);
                else previousPay = previousPay.add(msg.transaction().amount);
            }
            if (!r.countsAsSpend(nowMs)) continue;
            for (var item : r.categoryPaise().entrySet()) {
                var amount = CategorySplit.rupees(item.getValue());
                if (amount.signum() <= 0) continue;
                if (first == null || day.isBefore(first)) first = day;
                if (day.isBefore(today.minusDays(84))) continue;
                YearMonth month = YearMonth.from(day);
                if (current.equals(month)) spendDays.add(day);
                if (previous.equals(month)) priorActivity = true;
                int bucket = switch (item.getKey()) {
                    case "Loans & EMIs" -> 0;
                    case "Housing", "Subscriptions", "Insurance" -> 1;
                    case "Utilities" -> 2;
                    default -> -1;
                };
                if (bucket >= 0) {
                    if (previous.equals(month)) last[bucket] = last[bucket].add(amount);
                    if (current.equals(month)) paid[bucket] = paid[bucket].add(amount);
                } else {
                    if (day.isBefore(today)) history.merge(day, amount.doubleValue(), Double::sum);
                    if (current.equals(month)) everyday = everyday.add(amount);
                }
            }
        }
        BigDecimal detected = currentPay.signum() > 0 ? currentPay : previousPay.signum() > 0 ? previousPay : null;
        BigDecimal salary = setting(journal, current, "income", detected);
        BigDecimal nextSalary = setting(journal, next, "income", salary);
        BigDecimal available = salary == null ? null : salary.subtract(everyday);
        BigDecimal[] planned = new BigDecimal[3];
        boolean inferred = false;
        for (int i = 0; i < fields.length; i++) {
            inferred |= journal.get("plan:" + next + ":" + fields[i]).isEmpty() && journal.get("plan:" + current + ":" + fields[i]).isEmpty();
            BigDecimal base = setting(journal, current, fields[i], priorActivity ? last[i] : null);
            planned[i] = setting(journal, next, fields[i], base);
            available = available == null || base == null ? null : available.subtract(base.max(paid[i]));
        }
        var forecast = new ExpenseForecast(history, today, model);
        BigDecimal everydayForecast = forecast.sufficient() ? BigDecimal.valueOf(forecast.monthly(next)).setScale(0, RoundingMode.HALF_UP) : null;
        BigDecimal spend = everydayForecast;
        for (var fixed : planned) spend = spend == null || fixed == null ? null : spend.add(fixed);
        BigDecimal savings = nextSalary == null || spend == null ? null : nextSalary.subtract(spend);
        int points = 0;
        for (LocalDate day = current.atDay(1); first != null && day.isBefore(today); day = day.plusDays(1))
            if (!day.isBefore(first) && !spendDays.contains(day)) points++;
        return new MonthlyOutlook(planned[0], planned[1], planned[2], spend, savings, everydayForecast, available, points, first != null, nextSalary, inferred);
    }
}
