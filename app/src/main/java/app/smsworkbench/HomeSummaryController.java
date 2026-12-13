package app.smsworkbench;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Background home projection: ordinary cold starts never hydrate personal texts. */
final class HomeSummaryController {
    record BalanceCardProjection(
        long revision,
        DailyLedger daily,
        FinanceAdjustments adjustments,
        List<BankBalances.History> balances,
        List<CardAccounts.Account> cards
    ) {}

    /** Lightweight Accounts/Balance projection when Home summary is absent: skips totals, analytics, payday plan, and actions. */
    BalanceCardProjection refreshBalancesAndCards(WorkbenchStore store, ZoneId zone) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            var fast = store.readFastBalanceCardProjection(zone);
            if (fast != null) {
                if (fast.revision() != WorkbenchStore.revision()) continue;
                return fast;
            }
            long t0 = System.nanoTime();
            var source = store.readBalanceCardSource();
            long t1 = System.nanoTime();
            var rows = source.financialMessages();
            var journal = source.daily();
            var adjusted = source.adjustments();
            var balances = BankBalances.history(rows, zone, journal);
            long t2 = System.nanoTime();
            var cards = CardAccounts.index(rows, zone, adjusted, journal);
            long t3 = System.nanoTime();
            android.util.Log.i("SmsWorkbenchPerf", String.format(Locale.ENGLISH,
                "balance_card_fallback rows=%d read_ms=%.1f balances_ms=%.1f cards_ms=%.1f total_ms=%.1f",
                rows.size(), (t1 - t0) / 1e6, (t2 - t1) / 1e6, (t3 - t2) / 1e6, (t3 - t0) / 1e6));
            if (source.revision() != WorkbenchStore.revision()) continue;
            return new BalanceCardProjection(source.revision(), journal, adjusted, balances, cards);
        }
        throw new java.io.IOException("Messages changed during accounts projection. Try again.");
    }

    HomeSummaryCodec.Summary refresh(WorkbenchStore store, ZoneId zone) throws Exception {
        return build(store, zone);
    }

    private HomeSummaryCodec.Summary build(WorkbenchStore store, ZoneId zone) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            long revision = WorkbenchStore.revision();
            var state = store.readFinanceState();
            var data = state.data();
            var rows = data.inbox().messages();
            var journal = data.daily();
            var adjusted = data.adjustments();
            var saved = store.readHomeSummary();
            boolean reuse = saved != null && !store.summaryNeedsRefresh()
                && saved.dataRevision() == revision && saved.parserVersion() == ParsedSmsIndex.PARSER_VERSION
                && saved.rulesVersion() == ParsedSmsIndex.rulesVersion(journal, adjusted, store.autoCategorizeEnabled());
            var changedMonths = store.changedSummaryMonths();
            boolean partial = saved != null && changedMonths != null
                && saved.parserVersion() == ParsedSmsIndex.PARSER_VERSION
                && saved.rulesVersion() == ParsedSmsIndex.rulesVersion(journal, adjusted, store.autoCategorizeEnabled());
            var affected = partial ? rows.stream().filter(message -> changedMonths.contains(
                YearMonth.from(Trip.effectiveInstant(message, zone).atZone(zone)))).collect(java.util.stream.Collectors.toList()) : rows;
            Map<YearMonth, Map<String, BigDecimal>> totals;
            if (reuse) totals = saved.totals();
            else {
                totals = partial ? new TreeMap<>(saved.totals()) : new TreeMap<>();
                if (partial) changedMonths.forEach(totals::remove);
                var touchedMonths = new LinkedHashSet<YearMonth>();
                for (var message : affected) {
                    touchedMonths.add(YearMonth.from(Trip.effectiveInstant(message, zone).atZone(zone)));
                }
                if (store.hasTransactionIndex()) {
                    for (var ym : touchedMonths) {
                        var catMap = store.spendCategoryTotals(ym, zone);
                        if (!catMap.isEmpty()) totals.put(ym, catMap);
                    }
                } else {
                    for (var message : affected) {
                        var period = YearMonth.from(Trip.effectiveInstant(message, zone).atZone(zone));
                        var bucket = totals.computeIfAbsent(period, key -> new HashMap<>());
                        journal.allocations(adjusted, message).forEach((key, value) -> bucket.merge(key, value, BigDecimal::add));
                    }
                }
            }
            Map<YearMonth, MonthAnalytics> analytics;
            if (reuse) analytics = saved.analytics();
            else {
                analytics = partial ? new TreeMap<>(saved.analytics()) : new TreeMap<>();
                if (partial) changedMonths.forEach(analytics::remove);
                analytics.putAll(MonthAnalytics.index(affected, zone, adjusted, journal));
            }
            var balances = reuse ? saved.balances() : BankBalances.history(rows, zone, journal);
            var cards = reuse ? saved.cards() : CardAccounts.index(rows, zone, adjusted, journal);
            var plan = PaydayPlan.today(journal, rows, adjusted, LocalDate.now(zone), zone, balances);
            if (revision != WorkbenchStore.revision()) continue;
            var summary = store.computeHomeSummary(state.messageCount(), store.autoCategorizedCount(),
                journal, adjusted, zone, totals, analytics, balances, cards, plan);
            store.saveHomeActions(HomeActionSummary.compute(revision, rows, journal, adjusted, zone));
            store.saveHomeSummary(summary);
            return summary;
        }
        throw new java.io.IOException("Messages changed during refresh. Try again.");
    }
}
