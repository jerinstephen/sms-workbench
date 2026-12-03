package app.smsworkbench;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Background salary classification and typical monthly income/payday estimation.
 * Salary estimates stay strictly internal and never display on the commitments widget or add to available balance.
 */
final class SalaryDetector {
    static final String OVERRIDE_PREFIX = "salaryov:";

    private static final Pattern STRONG_SALARY = Pattern.compile(
        "(?i)\\b(?:salary|payroll|wages|sal\\s*(?:cr|credit)|monthly\\s+pay|stipend|cms/[^\\n]{0,40}sal(?:ary)?)\\b");
    private static final Pattern NON_SALARY_CREDIT = Pattern.compile(
        "(?i)\\b(?:interest|dividend|refund|cashback|reversal|repayment|maturity|redemption|loan\\s+disburs)\\b");
    private static final long MIN_RECURRING_SALARY_PAISE = 5_000_00L;

    private SalaryDetector() {}

    static boolean isUserForcedSalary(Ledger.Message m, DailyLedger daily) {
        return m != null && daily != null && "1".equals(daily.get(OVERRIDE_PREFIX + m.fingerprint()));
    }

    static boolean isUserRejectedSalary(Ledger.Message m, DailyLedger daily) {
        return m != null && daily != null && "0".equals(daily.get(OVERRIDE_PREFIX + m.fingerprint()));
    }

    static boolean isKeywordSalary(Ledger.Message m) {
        if (m == null || m.body == null) return false;
        return ("Salary".equals(MonthAnalytics.source(m.body)) || STRONG_SALARY.matcher(m.body).find())
            && !NON_SALARY_CREDIT.matcher(m.body).find();
    }

    static DailyLedger setSalaryOverride(DailyLedger daily, Ledger.Message m, Boolean salaryOrNull) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        if (m == null) return base;
        String key = OVERRIDE_PREFIX + m.fingerprint();
        if (salaryOrNull == null) return base.with(key, "");
        return base.with(key, salaryOrNull ? "1" : "0");
    }

    static CommitmentModels.SalaryEstimate detect(
            List<Ledger.Message> messages,
            SpendingLedger spending,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            ZoneId zone
    ) {
        if (messages == null || messages.isEmpty()) {
            return new CommitmentModels.SalaryEstimate(false, 0, 0L, 0);
        }
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        FinanceAdjustments safeAdj = adjustments == null ? FinanceAdjustments.EMPTY : adjustments;
        Set<String> repayments = new HashSet<>(safeAdj.repayments());
        repayments.addAll(PeopleSplit.linkedCredits(messages));

        var recurringBuckets = new HashMap<String, List<CreditSample>>();
        var explicitMatches = new ArrayList<CreditSample>();

        for (var m : messages) {
            if (m == null || m.type != 1 || m.toll) continue;
            var tx = m.transaction();
            if (tx == null || tx.kind != FinanceSms.Kind.CREDIT || tx.amount == null || tx.amount.signum() <= 0) {
                continue;
            }
            String fp = m.fingerprint();
            if (safeAdj.duplicates().contains(fp) || repayments.contains(fp)) continue;

            var row = spending == null ? null : spending.rowFor(fp);
            FlowType flow = row != null ? row.flowType() : safeDaily.flowType(m);
            if (flow == FlowType.TRANSFER || flow == FlowType.EXCLUDED || flow == FlowType.NOT_ME) continue;

            if (isUserRejectedSalary(m, safeDaily)) continue;

            long amountPaise = CategorySplit.paise(tx.amount);
            if (amountPaise <= 0L) continue;
            var zdt = Instant.ofEpochMilli(m.date).atZone(zone);
            var sample = new CreditSample(fp, m, amountPaise, YearMonth.from(zdt), zdt.getDayOfMonth());

            if (isUserForcedSalary(m, safeDaily) || isKeywordSalary(m)) {
                explicitMatches.add(sample);
                continue;
            }
            if (NON_SALARY_CREDIT.matcher(m.body).find() || amountPaise < MIN_RECURRING_SALARY_PAISE) continue;
            String bucketKey = remitterKey(m);
            if (!bucketKey.isEmpty()) {
                recurringBuckets.computeIfAbsent(bucketKey, k -> new ArrayList<>()).add(sample);
            }
        }

        var salarySamples = new LinkedHashMap<String, CreditSample>();
        for (var s : explicitMatches) salarySamples.put(s.fingerprint(), s);

        for (var entry : recurringBuckets.values()) {
            if (entry.size() < 2) continue;
            var distinctMonths = new HashSet<YearMonth>();
            for (var s : entry) distinctMonths.add(s.month());
            if (distinctMonths.size() < 2) continue;

            var sortedAmounts = new ArrayList<Long>(entry.size());
            var days = new ArrayList<Integer>(entry.size());
            for (var s : entry) {
                sortedAmounts.add(s.amountPaise());
                days.add(s.dayOfMonth());
            }
            Collections.sort(sortedAmounts);
            Collections.sort(days);
            long medianAmt = sortedAmounts.get(sortedAmounts.size() / 2);
            int medianDay = days.get(days.size() / 2);

            boolean consistent = true;
            for (var s : entry) {
                long diff = Math.abs(s.amountPaise() - medianAmt);
                if (diff * 100L > medianAmt * 25L) {
                    consistent = false;
                    break;
                }
                int dayDiff = circularDayDistance(s.dayOfMonth(), medianDay);
                if (dayDiff > 6) {
                    consistent = false;
                    break;
                }
            }
            if (consistent) {
                for (var s : entry) salarySamples.putIfAbsent(s.fingerprint(), s);
            }
        }

        if (salarySamples.isEmpty()) {
            return new CommitmentModels.SalaryEstimate(false, 0, 0L, 0);
        }

        var byMonth = new TreeMap<YearMonth, Long>();
        var days = new ArrayList<Integer>();
        for (var s : salarySamples.values()) {
            byMonth.merge(s.month(), s.amountPaise(), Long::sum);
            days.add(s.dayOfMonth());
        }
        var monthTotals = new ArrayList<>(byMonth.values());
        Collections.sort(monthTotals);
        Collections.sort(days);
        long medianMonthly = monthTotals.get(monthTotals.size() / 2);
        int typicalDay = days.get(days.size() / 2);
        return new CommitmentModels.SalaryEstimate(true, typicalDay, medianMonthly, salarySamples.size());
    }

    static boolean isClassifiedSalary(Ledger.Message m, DailyLedger daily, CommitmentModels.SalaryEstimate estimate) {
        if (m == null || m.transaction() == null || m.transaction().kind != FinanceSms.Kind.CREDIT) return false;
        if (isUserRejectedSalary(m, daily)) return false;
        if (isUserForcedSalary(m, daily) || isKeywordSalary(m)) return true;
        if (estimate == null || !estimate.detected() || NON_SALARY_CREDIT.matcher(m.body).find()) return false;
        long paise = CategorySplit.paise(m.transaction().amount);
        return estimate.medianMonthlyPaise() > 0L
            && Math.abs(paise - estimate.medianMonthlyPaise()) * 100L <= estimate.medianMonthlyPaise() * 25L;
    }

    private static int circularDayDistance(int a, int b) {
        int raw = Math.abs(a - b);
        return Math.min(raw, 30 - raw);
    }

    private static String remitterKey(Ledger.Message m) {
        String merchant = DailyLedger.key(CategoryReview.merchant(m));
        if (!merchant.isEmpty() && !merchant.equals("self") && merchant.length() >= 3) {
            return "m:" + merchant;
        }
        String sender = SenderHeader.normalize(m.sender);
        return sender == null ? "" : "s:" + sender.toLowerCase(Locale.ROOT);
    }

    private record CreditSample(String fingerprint, Ledger.Message message, long amountPaise, YearMonth month, int dayOfMonth) {}
}
