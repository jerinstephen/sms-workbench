package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Financial calculations shared independently from Activity views and lifecycle. */
final class FinancialProjection {
    final List<Ledger.Message> items;
    final Set<String> deleted;
    final Map<YearMonth, Map<String, BigDecimal>> totals;
    final Map<YearMonth, MonthAnalytics> analytics;
    final List<BankBalances.History> balances;
    final List<CardAccounts.Account> cards;
    final FinanceAdjustments adjusted;
    final DailyLedger finance;
    final PaydayPlan.Today plan;
    final List<ParsedSmsIndex.Row> derived;
    final List<Ledger.Message> financial;
    private final ZoneId zone;

    final SpendingLedger spending;

    FinancialProjection(Archive.State state, FinanceAdjustments adjusted, DailyLedger finance,
            WorkbenchStore store, boolean demo, ZoneId zone) {
        this.zone = zone;

        this.items = state.messages();
        this.deleted = state.deleted();
        this.adjusted = adjusted;
        this.finance = finance;
        long t0 = System.nanoTime();
        boolean canQueryStore = store != null && !demo && !items.isEmpty()
            && android.os.Looper.myLooper() != android.os.Looper.getMainLooper();
        var financialItems = canQueryStore
            ? store.financialMessages(items, finance, adjusted, zone)
            : ParsedSmsIndex.filterFinancial(items);
        this.financial = financialItems;
        long t1 = System.nanoTime();
        long nowMs = System.currentTimeMillis();
        var payeeRules = canQueryStore ? store.allPayeeRules() : PayeeRule.fromDaily(finance);
        this.spending = SpendingLedger.build(financialItems, finance, adjusted, payeeRules, null, null, true, zone, nowMs);
        this.totals = new TreeMap<>();
        if (canQueryStore && store.hasTransactionIndex()) {
            var months = new LinkedHashSet<YearMonth>();
            for (var m : financialItems) months.add(YearMonth.from(Trip.effectiveInstant(m, zone).atZone(zone)));
            for (var ym : months) {
                var catMap = store.spendCategoryTotals(ym, zone);
                if (!catMap.isEmpty()) totals.put(ym, catMap);
            }
        } else {
            for (var r : spending.allRows()) {
                if (!r.countsAsSpend(nowMs)) continue;
                var period = YearMonth.from(Trip.effectiveInstant(r.message(), zone).atZone(zone));
                var buckets = totals.computeIfAbsent(period, k -> new HashMap<>());
                r.categoryPaise().forEach((k, p) -> buckets.merge(k, CategorySplit.rupees(p), BigDecimal::add));
            }
        }
        long t2 = System.nanoTime();
        this.analytics = MonthAnalytics.index(financialItems, zone, adjusted, finance);
        long t3 = System.nanoTime();
        this.balances = BankBalances.history(financialItems, zone, finance);
        long t4 = System.nanoTime();
        this.plan = PaydayPlan.today(finance, financialItems, adjusted, LocalDate.now(zone), zone, balances,
            spending.usesDefaultRules() ? spending : null);
        long t5 = System.nanoTime();
        this.cards = CardAccounts.index(financialItems, zone, adjusted, finance);
        this.derived = canQueryStore
            ? store.derivedFinancialRows(financialItems, finance, adjusted, zone)
            : parseDerived(financialItems, finance, adjusted);
        long t6 = System.nanoTime();
        android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
            "phases_ms financial=%d/%d filter=%.1f totals=%.1f analytics=%.1f balances=%.1f payday=%.1f cards=%.1f",
            financialItems.size(), items.size(),
            (t1 - t0) / 1e6, (t2 - t1) / 1e6, (t3 - t2) / 1e6, (t4 - t3) / 1e6, (t5 - t4) / 1e6, (t6 - t5) / 1e6));
    }

    private List<ParsedSmsIndex.Row> parseDerived(List<Ledger.Message> rows, DailyLedger finance, FinanceAdjustments adj) {
        int rulesVer = ParsedSmsIndex.rulesVersion(finance, adj);
        var out = new ArrayList<ParsedSmsIndex.Row>(rows.size());
        for (var m : rows) out.add(ParsedSmsIndex.parse(m, finance, adj, zone, ParsedSmsIndex.PARSER_VERSION, rulesVer));
        return out;
    }
}
