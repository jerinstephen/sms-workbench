package app.smsworkbench;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

final class MonthAnalytics {
    static final class Flow {
        BigDecimal bankIn = BigDecimal.ZERO, bankOut = BigDecimal.ZERO;
        BigDecimal incoming = BigDecimal.ZERO;
        BigDecimal income = BigDecimal.ZERO;

        BigDecimal repayments = BigDecimal.ZERO;

        BigDecimal otherCredits() { return incoming.subtract(income).subtract(repayments); }
        BigDecimal expenses = BigDecimal.ZERO;
    }

    private static final Pattern SALARY = Pattern.compile("(?i)\\b(salary|payroll|wages)\\b");
    private static final Pattern INTEREST = Pattern.compile("(?i)\\b(interest|dividend)\\b");
    private static final Pattern PENSION = Pattern.compile("(?i)\\bpension\\b");

    final Flow total = new Flow();
    final Flow[] weeks = {new Flow(), new Flow(), new Flow(), new Flow(), new Flow()};
    final Map<String, Integer> inboxCounts = new TreeMap<>();
    final Map<String, BigDecimal> incomingSources = new TreeMap<>();
    final Map<Integer, BigDecimal> expenseByDay = new TreeMap<>();
    record Movement(Ledger.Message message, String creditCategory, BigDecimal amount) {}
    final Map<Integer, java.util.List<Movement>> movementsByDay = new TreeMap<>();
    final Map<Integer, java.util.List<Ledger.Message>> nonSpendByDay = new TreeMap<>();
    final java.util.Set<Integer> activeDays = new java.util.HashSet<>();
    int messages, incomeCount, expenseCount;

    boolean hasDay(int day) {
        return activeDays.contains(day) || movementsByDay.containsKey(day);
    }

    static Map<YearMonth, MonthAnalytics> index(Iterable<Ledger.Message> messages, ZoneId zone) {
        return index(messages, zone, FinanceAdjustments.EMPTY);
    }

    static Map<YearMonth, MonthAnalytics> index(Iterable<Ledger.Message> messages, ZoneId zone, FinanceAdjustments adjustments) {
        return index(messages, zone, adjustments, DailyLedger.EMPTY);
    }

    static Map<YearMonth, MonthAnalytics> index(Iterable<Ledger.Message> messages, ZoneId zone, FinanceAdjustments adjustments, DailyLedger daily) {
        Map<YearMonth, MonthAnalytics> result = new TreeMap<>();
        var matched = PeopleSplit.linkedCredits(messages);
        matched.addAll(adjustments.repayments());
        var counted = new java.util.HashSet<String>();
        var payeeRules = PayeeRule.fromDaily(daily);
        long nowMs = System.currentTimeMillis();
        var holds = TransferDetector.activeHolds(messages, daily, adjustments, nowMs);
        for (var item : messages) {
            var date = Trip.effectiveInstant(item, zone).atZone(zone);
            FlowType flow = daily == null ? FlowType.inferDefault(item.transaction(), item.categoryOverride, item.body)
                : daily.flowType(item, payeeRules);
            boolean held = flow == FlowType.SPEND && holds.containsKey(item.fingerprint());
            boolean repayment = !matched.isEmpty() && item.transaction() != null
                && item.transaction().kind == FinanceSms.Kind.CREDIT && matched.contains(CategoryReview.fingerprint(item));
            boolean includeCredit = !repayment || counted.add(CategoryReview.fingerprint(item));
            if (!adjustments.duplicates().isEmpty() && adjustments.duplicates().contains(item.fingerprint())) continue;
            var stats = result.computeIfAbsent(YearMonth.from(date), key -> new MonthAnalytics());
            BigDecimal expense = (flow == FlowType.SPEND && !held) ? adjustments.expense(item) : null;
            stats.add(item, date.getDayOfMonth(), repayment, includeCredit, expense, flow);
            var tx = item.transaction();
            if (tx != null && !BankBalances.accountLabel(item).isEmpty()
                    && !adjustments.duplicates().contains(CategoryReview.fingerprint(item))) {
                var movement = BankBalances.signedAmount(tx, item.body);
                if (movement != null && movement.signum() < 0) stats.total.bankOut = stats.total.bankOut.subtract(movement);
                else if (movement != null) stats.total.bankIn = stats.total.bankIn.add(movement);
            }
        }
        return result;
    }

    private void add(Ledger.Message item, int day, boolean repayment, boolean includeCredit, BigDecimal expense, FlowType flow) {
        int week = (day - 1) / 7;
        messages++;
        inboxCounts.merge(Ledger.label(item), 1, Integer::sum);
        if (flow == FlowType.TRANSFER || flow == FlowType.EXCLUDED || flow == FlowType.NOT_ME) {
            var tx = item.transaction();
            if (tx != null && tx.kind != FinanceSms.Kind.BILL) {
                nonSpendByDay.computeIfAbsent(day, key -> new java.util.ArrayList<>()).add(item);
            }
        }
        if (expense != null && expense.signum() > 0 && flow == FlowType.SPEND) {
            activeDays.add(day);
            movementsByDay.computeIfAbsent(day, key -> new java.util.ArrayList<>()).add(new Movement(item, null, expense));
            expenseCount++;
            expenseByDay.merge(day, expense, BigDecimal::add);
            total.expenses = total.expenses.add(expense);
            weeks[week].expenses = weeks[week].expenses.add(expense);
        }
        var parsed = item.transaction();
        if (!includeCredit || parsed == null || parsed.kind != FinanceSms.Kind.CREDIT || item.toll || flow == FlowType.TRANSFER || flow == FlowType.EXCLUDED || flow == FlowType.NOT_ME) return;
        activeDays.add(day);
        total.incoming = total.incoming.add(parsed.amount);
        weeks[week].incoming = weeks[week].incoming.add(parsed.amount);
        String type = repayment ? "Repayments" : source(item.body);
        movementsByDay.computeIfAbsent(day, key -> new java.util.ArrayList<>()).add(new Movement(item, type, parsed.amount));
        incomingSources.merge(type, parsed.amount, BigDecimal::add);
        if (repayment) {
            total.repayments = total.repayments.add(parsed.amount);
            weeks[week].repayments = weeks[week].repayments.add(parsed.amount);
        } else if (!"Unclassified credits".equals(type)) {
            incomeCount++;
            total.income = total.income.add(parsed.amount);
            weeks[week].income = weeks[week].income.add(parsed.amount);
        }
    }

    static boolean isUnclassifiedCredit(Ledger.Message item) { return "Unclassified credits".equals(source(item.body)); }

    static String source(String body) {
        if (SALARY.matcher(body).find()) return "Salary";
        if (INTEREST.matcher(body).find()) return "Interest or dividend";
        if (PENSION.matcher(body).find()) return "Pension";
        return "Unclassified credits";
    }
}
