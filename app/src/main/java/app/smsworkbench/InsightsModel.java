package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Pure-JVM view-model preparation for the Insights screen.
 * Keeps SpendingReport, category sorting, clarity math, and DerivedInsights off the UI thread.
 */
final class InsightsModel {
    private static final DateTimeFormatter FULL_FMT = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    record CategoryRow(String key, String label, BigDecimal amount, float ratio, int colorSlot, boolean generic) {}

    record ClarityData(boolean visible, int labelledPct, int unlabelledPct, String genericBucket) {}

    enum CalloutAction { NONE, CATEGORY, PAUSE_BEFORE_BUYING, SAVINGS_WHAT_IF }

    record CalloutData(String label, String body, CalloutAction action, String categoryTarget) {}

    record Prepared(
        YearMonth month,
        SpendingReport report,
        int expenseCount,
        boolean hasAnyHistory,
        ClarityData clarity,
        List<CategoryRow> categories,
        CalloutData callout,
        long computedAt
    ) {
        long contentSignature() {
            return Objects.hash(
                month,
                report == null ? BigDecimal.ZERO : report.total,
                report == null ? null : report.previousTotal,
                report == null ? 0 : report.counts,
                report != null && report.personalShares,
                expenseCount,
                hasAnyHistory,
                clarity,
                categories,
                callout
            );
        }
    }

    private InsightsModel() {}

    static Prepared prepare(
            YearMonth month,
            Map<YearMonth, Map<String, BigDecimal>> spendingByMonth,
            SpendingLedger prebuiltSpending,
            List<Ledger.Message> messages,
            List<ParsedSmsIndex.Row> derivedRows,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> rules,
            long skippedPaise,
            ZoneId zone,
            long nowMs
    ) {
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        Map<YearMonth, Map<String, BigDecimal>> allTotals = spendingByMonth == null ? Map.of() : spendingByMonth;
        Map<String, BigDecimal> totals = allTotals.getOrDefault(month, Map.of());
        Map<String, BigDecimal> prior = allTotals.get(month.minusMonths(1));
        BigDecimal priorTotal = prior == null ? null : Ledger.total(prior);

        SpendingLedger ledger = prebuiltSpending != null
            ? prebuiltSpending
            : SpendingLedger.build(
                ParsedSmsIndex.filterFinancial(messages == null ? Collections.emptyList() : messages),
                safeDaily, adjustments, rules, null, null, true, zone, nowMs);
        SpendingReport report = new SpendingReport(month, totals, priorTotal, ledger, zone);
        String habit = derivedRows != null && !derivedRows.isEmpty()
            ? DerivedInsights.habitTimeInsight(derivedRows, month.atDay(1), zone)
            : "";
        return buildPrepared(month, !allTotals.isEmpty(), totals, prior, report, habit, safeDaily, skippedPaise, zone, nowMs);
    }

    static Prepared prepareFromAggregates(
            YearMonth month,
            Map<String, BigDecimal> roomMonthTotals,
            Map<String, Integer> roomCategoryCounts,
            int roomExpenseCount,
            boolean personalShares,
            Map<String, BigDecimal> priorMonthTotals,
            boolean hasAnyHistory,
            String habitInsight,
            DailyLedger daily,
            long skippedPaise,
            ZoneId zone,
            long nowMs
    ) {
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        Map<String, BigDecimal> totals = roomMonthTotals == null ? Map.of() : roomMonthTotals;
        BigDecimal priorTotal = priorMonthTotals == null ? null : Ledger.total(priorMonthTotals);
        SpendingReport report = new SpendingReport(month, totals, roomCategoryCounts, roomExpenseCount, personalShares, priorTotal);
        return buildPrepared(month, hasAnyHistory || !totals.isEmpty(), totals, priorMonthTotals, report,
            habitInsight == null ? "" : habitInsight, safeDaily, skippedPaise, zone, nowMs);
    }

    private static Prepared buildPrepared(
            YearMonth month,
            boolean hasAnyHistory,
            Map<String, BigDecimal> totals,
            Map<String, BigDecimal> prior,
            SpendingReport report,
            String habitInsight,
            DailyLedger safeDaily,
            long skippedPaise,
            ZoneId zone,
            long nowMs
    ) {

        double coverage = SpendingLedger.labelCoverageShare(totals);
        ClarityData clarity;
        if (report.total.signum() > 0 && coverage < 0.70) {
            int labelledPct = Math.max(0, Math.min(100, (int) Math.round(coverage * 100.0)));
            int unlabelledPct = Math.max(1, 100 - labelledPct);
            clarity = new ClarityData(true, labelledPct, unlabelledPct, dominantGenericName(report, safeDaily));
        } else {
            clarity = new ClarityData(false, 100, 0, "Payments");
        }

        List<Map.Entry<String, BigDecimal>> nonZero = new ArrayList<>();
        for (var e : report.ranked) {
            if (e.getValue() != null && e.getValue().signum() > 0) nonZero.add(e);
        }
        List<CategoryRow> categoryRows = new ArrayList<>(nonZero.size());
        if (!nonZero.isEmpty()) {
            BigDecimal maxAmount = nonZero.get(0).getValue();
            int colorIdx = 0;
            for (var entry : nonZero) {
                String catKey = entry.getKey();
                BigDecimal amount = entry.getValue();
                boolean generic = SpendingLedger.isGenericCategory(catKey);
                int slot = generic ? -1 : (colorIdx++ % 4);
                float ratio = maxAmount.signum() > 0
                    ? Math.max(0.04f, Math.min(1f, amount.divide(maxAmount, 4, RoundingMode.HALF_UP).floatValue()))
                    : 0.04f;
                categoryRows.add(new CategoryRow(
                    catKey, safeDaily.displayName(catKey), amount, ratio, slot, generic
                ));
            }
        }

        CalloutData callout = computeCallout(month, zone, totals, prior, habitInsight, safeDaily, skippedPaise);
        return new Prepared(
            month, report, report.count(), hasAnyHistory,
            clarity, Collections.unmodifiableList(categoryRows), callout, nowMs
        );
    }

    private static CalloutData computeCallout(
            YearMonth month, ZoneId zone, Map<String, BigDecimal> totals, Map<String, BigDecimal> prior,
            String habitInsight, DailyLedger daily, long skippedPaise) {
        String subKey = null;
        BigDecimal subAmount = BigDecimal.ZERO;
        for (var e : totals.entrySet()) {
            String key = e.getKey();
            if (key != null && (key.equalsIgnoreCase("Subscriptions") || key.equalsIgnoreCase("Subscription")
                    || daily.displayName(key).equalsIgnoreCase("Subscriptions"))) {
                if (e.getValue() != null && e.getValue().compareTo(subAmount) > 0) {
                    subAmount = e.getValue();
                    subKey = key;
                }
            }
        }
        if (subKey != null && subAmount.signum() > 0) {
            String body = MoneyFormat.whole(subAmount) + " a month is "
                + MoneyFormat.whole(subAmount.multiply(BigDecimal.valueOf(12)))
                + " a year. Worth a look at your subscriptions?";
            return new CalloutData("Worth a Look", body, CalloutAction.CATEGORY, subKey);
        }

        if (prior != null && !prior.isEmpty() && !totals.isEmpty()
                && SpendingLedger.labelCoverageShare(totals) >= 0.70
                && SpendingLedger.labelCoverageShare(prior) >= 0.70) {
            BigDecimal curTotal = Ledger.total(totals);
            BigDecimal prevTotal = Ledger.total(prior);
            if (curTotal.signum() > 0 && prevTotal.signum() > 0) {
                BigDecimal diff = curTotal.subtract(prevTotal);
                int pct = diff.abs().multiply(BigDecimal.valueOf(100)).divide(prevTotal, 0, RoundingMode.HALF_UP).intValue();
                String prevName = month.minusMonths(1).format(FULL_FMT);
                String body = pct < 3
                    ? "Spending is right in line with " + prevName + "."
                    : MoneyFormat.whole(diff.abs())
                        + (diff.signum() > 0 ? " higher than " : " lower than ")
                        + prevName + " (" + pct + "%).";
                return new CalloutData("Month on Month", body, CalloutAction.NONE, null);
            }
        }

        if (skippedPaise > 0) {
            String body = MoneyFormat.whole(CategorySplit.rupees(skippedPaise))
                + " stayed with you because you paused before buying.";
            return new CalloutData("Saved by Waiting", body, CalloutAction.PAUSE_BEFORE_BUYING, null);
        }

        if (habitInsight != null && !habitInsight.isEmpty()) {
            return new CalloutData("Spending Rhythm", habitInsight + ".", CalloutAction.NONE, null);
        }

        return new CalloutData(
            "Explore Your Cushion",
            "See how trimming a category shifts your monthly savings with What-If.",
            CalloutAction.SAVINGS_WHAT_IF,
            null
        );
    }

    private static String dominantGenericName(SpendingReport report, DailyLedger daily) {
        for (var e : report.ranked) {
            if (e.getValue() != null && e.getValue().signum() > 0 && SpendingLedger.isGenericCategory(e.getKey())) {
                return daily.displayName(e.getKey());
            }
        }
        return "Payments";
    }
}
