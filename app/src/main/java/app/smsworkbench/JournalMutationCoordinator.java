package app.smsworkbench;
import app.smsworkbench.domain.journal.JournalDiff;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Coordinates in-memory incremental InboxData projections after DailyLedger and PayeeRule
 * mutations so single-transaction and merchant-scoped saves avoid O(N) full rebuilds.
 */
final class JournalMutationCoordinator {
    record IncrementalProjection(
            DailyLedger finance,
            Map<YearMonth, Map<String, BigDecimal>> totals,
            Map<YearMonth, MonthAnalytics> analytics,
            List<BankBalances.History> balances,
            List<CardAccounts.Account> cards,
            PaydayPlan.Today plan,
            SpendingLedger spending
    ) {}

    private JournalMutationCoordinator() {}

    static IncrementalProjection projectDailyUpdate(
            WorkbenchStore store,
            boolean demo,
            ZoneId zone,
            DailyLedger prevDaily,
            DailyLedger nextDaily,
            FinanceAdjustments adjusted,
            List<Ledger.Message> financialItems,
            SpendingLedger prevSpending,
            Map<YearMonth, Map<String, BigDecimal>> prevTotals,
            Map<YearMonth, MonthAnalytics> prevAnalytics,
            List<BankBalances.History> prevBalances,
            List<CardAccounts.Account> prevCards
    ) {
        long nowMs = System.currentTimeMillis();
        var rules = store != null && !demo ? store.allPayeeRules() : PayeeRule.fromDaily(nextDaily);
        JournalDiff.Plan diff = JournalDiff.analyze(prevDaily, nextDaily);

        boolean canUpdateIncremental = !diff.requiresGlobalRebuild()
            && prevSpending != null
            && prevTotals != null
            && prevAnalytics != null
            && (!demo && store != null);

        if (canUpdateIncremental) {
            var affectedFps = new LinkedHashSet<String>(diff.affectedFps());
            var touchedFinancial = new ArrayList<Ledger.Message>();
            var touchedMonths = new LinkedHashSet<YearMonth>();
            boolean cardAffected = false;
            boolean balanceAffected = cardPayLinksChanged(prevDaily, nextDaily);

            // Direct overrides already identify the affected ledger rows.
            Iterable<Ledger.Message> candidates = financialItems;
            if (diff.merchantSince().isEmpty() && diff.payeeRuleKeys().isEmpty()) {
                var direct = new ArrayList<Ledger.Message>(affectedFps.size());
                for (String id : affectedFps) {
                    var row = prevSpending.rowFor(id);
                    if (row != null) direct.add(row.message());
                }
                candidates = direct;
            }
            for (var m : candidates) {
                String fp = m.fingerprint();
                boolean matched = affectedFps.contains(fp);
                if (!matched && !diff.merchantSince().isEmpty()) {
                    String vk = DailyLedger.key(CategoryReview.merchant(m));
                    Long since = diff.merchantSince().get(vk);
                    if (since != null && m.date >= since) matched = true;
                }
                if (!matched && !diff.payeeRuleKeys().isEmpty()) {
                    String pk = PayeeRule.normalizeKey(m);
                    if (!pk.isEmpty() && diff.payeeRuleKeys().contains(pk)) matched = true;
                }
                if (matched) {
                    touchedFinancial.add(m);
                    touchedMonths.add(YearMonth.from(Trip.effectiveInstant(m, zone).atZone(zone)));
                    if (TransactionParties.hasCardDetails(m.body) || BankBalances.bankFor(m) != null) {
                        balanceAffected |= diff.flowChanged();
                        cardAffected |= diff.flowChanged();
                    }
                }
            }

            if (touchedFinancial.isEmpty() && diff.merchantSince().isEmpty() && diff.payeeRuleKeys().isEmpty()) {
                var balances = balanceAffected ? BankBalances.history(financialItems, zone, nextDaily) : prevBalances;
                var cards = cardAffected ? CardAccounts.index(financialItems, zone, adjusted, nextDaily) : prevCards;
                var plan = PaydayPlan.today(nextDaily, financialItems, adjusted, LocalDate.now(zone), zone, balances);
                return new IncrementalProjection(nextDaily, prevTotals, prevAnalytics, balances, cards, plan, prevSpending);
            }

            var creditCards = new HashSet<CardAccounts.Id>();
            for (var card : prevCards) {
                if (card.id() != null) creditCards.add(card.id());
            }
            var mergedRules = new LinkedHashMap<String, PayeeRule>(PayeeRule.fromDaily(nextDaily));
            if (rules != null) mergedRules.putAll(rules);
            var dailyPayeeRules = PayeeRule.fromDaily(nextDaily);
            var pairedCreditToDebit = SpendingLedger.buildPairedCreditToDebit(nextDaily, Collections.emptyMap());
            var updates = new HashMap<String, SpendingLedger.ResolvedRow>(touchedFinancial.size() * 2 + 1);
            for (var m : touchedFinancial) {
                var oldRow = prevSpending.rowFor(m.fingerprint());
                var resolved = SpendingLedger.resolveSingle(
                    m, nextDaily, adjusted, dailyPayeeRules, mergedRules, Collections.emptyMap(),
                    pairedCreditToDebit, creditCards, prevSpending.suggestions(), null, true
                );
                Long preservedHold = (!diff.flowChanged() && oldRow != null
                    && resolved.flowType() == FlowType.SPEND && resolved.flowTypeSource() == FlowTypeSource.AUTO)
                    ? oldRow.heldUntilMs() : resolved.heldUntilMs();
                if (!Objects.equals(preservedHold, resolved.heldUntilMs())) {
                    resolved = new SpendingLedger.ResolvedRow(
                        resolved.message(), resolved.flowType(), resolved.flowTypeSource(), resolved.pairedTransactionId(),
                        preservedHold, resolved.effectiveSpendPaise(), resolved.categoryPaise(),
                        resolved.category(), resolved.categorySource(), resolved.confidence(),
                        resolved.merchantKey(), resolved.merchantDisplay(), resolved.creditCard(),
                        resolved.methodName(), resolved.bank(), resolved.accountSuffix(),
                        resolved.note(), resolved.tripTag()
                    );
                }
                updates.put(m.fingerprint(), resolved);
            }

            // A category-only edit leaves transfer suggestions and card identities intact.
            // The payday calculation uses journal rules only, never additional Room overrides.
            boolean categoryOnly = prevSpending.usesDefaultRules() && mergedRules.equals(dailyPayeeRules)
                && !updates.isEmpty() && onlyCategoryKeysChanged(prevDaily, nextDaily);
            SpendingLedger nextSpending = prevSpending.withUpdatedRows(updates, nowMs, categoryOnly);
            var nextTotals = new TreeMap<>(prevTotals);
            for (var ym : touchedMonths) {
                var catMap = store.spendCategoryTotals(ym, zone);
                if (catMap.isEmpty()) nextTotals.remove(ym);
                else nextTotals.put(ym, catMap);
            }
            var monthMsgs = new ArrayList<Ledger.Message>();
            if (touchedMonths.size() == 1) {
                monthMsgs.addAll(prevSpending.messagesInMonth(touchedMonths.iterator().next(), zone));
            } else {
                for (var m : financialItems) {
                    if (touchedMonths.contains(YearMonth.from(Trip.effectiveInstant(m, zone).atZone(zone)))) monthMsgs.add(m);
                }
            }
            var nextAnalytics = new TreeMap<>(prevAnalytics);
            for (var ym : touchedMonths) nextAnalytics.remove(ym);
            nextAnalytics.putAll(MonthAnalytics.index(monthMsgs, zone, adjusted, nextDaily));
            var balances = balanceAffected ? BankBalances.history(financialItems, zone, nextDaily) : prevBalances;
            var cards = cardAffected ? CardAccounts.index(financialItems, zone, adjusted, nextDaily) : prevCards;
            var plan = PaydayPlan.today(nextDaily, financialItems, adjusted, LocalDate.now(zone), zone, balances,
                categoryOnly ? nextSpending : null);
            return new IncrementalProjection(nextDaily, nextTotals, nextAnalytics, balances, cards, plan, nextSpending);
        }

        // Full rebuild fallback (demo mode, global self_ids/teach-rule changes, or cold previous cache)
        var spending = SpendingLedger.build(financialItems, nextDaily, adjusted, rules, null, null, true, zone, nowMs);
        var totals = new TreeMap<YearMonth, Map<String, BigDecimal>>();
        for (var r : spending.allRows()) {
            if (!r.countsAsSpend(nowMs)) continue;
            var period = YearMonth.from(Trip.effectiveInstant(r.message(), zone).atZone(zone));
            var buckets = totals.computeIfAbsent(period, k -> new HashMap<>());
            r.categoryPaise().forEach((k, paise) -> buckets.merge(k, CategorySplit.rupees(paise), BigDecimal::add));
        }
        var analytics = MonthAnalytics.index(financialItems, zone, adjusted, nextDaily);
        var balances = cardPayLinksChanged(prevDaily, nextDaily)
            ? BankBalances.history(financialItems, zone, nextDaily)
            : prevBalances;
        var plan = PaydayPlan.today(nextDaily, financialItems, adjusted, LocalDate.now(zone), zone, balances,
            spending.usesDefaultRules() ? spending : null);
        return new IncrementalProjection(nextDaily, totals, analytics, balances, prevCards, plan, spending);
    }

    static boolean cardPayLinksChanged(DailyLedger prev, DailyLedger next) {
        if (prev == next) return false;
        var keys = new HashSet<String>();
        if (prev != null) for (String k : prev.keys()) if (k.startsWith("cardpayacct:")) keys.add(k);
        if (next != null) for (String k : next.keys()) if (k.startsWith("cardpayacct:")) keys.add(k);
        for (String k : keys) {
            String a = prev == null ? "" : prev.get(k);
            String b = next == null ? "" : next.get(k);
            if (!a.equals(b)) return true;
        }
        return false;
    }

    static boolean dailySaveAffectsCommitments(DailyLedger prev, DailyLedger next) {
        var keys = new HashSet<>(prev.keys());
        keys.addAll(next.keys());
        for (String key : keys) {
            if (!Objects.equals(prev.get(key), next.get(key))) {
                if (key.startsWith("commit") || key.startsWith("expectedemi:") || key.startsWith("emipaid:")
                        || key.startsWith("manualbill:") || key.startsWith("paid:") || key.startsWith("billmatch:")
                        || key.startsWith("due") || key.startsWith("payday:") || key.startsWith("cardpayacct:")
                        || key.startsWith("salaryov:")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean onlyCategoryKeysChanged(DailyLedger before, DailyLedger after) {
        for (String key : before.keys())
            if (!key.startsWith("category:") && !before.get(key).equals(after.get(key))) return false;
        for (String key : after.keys())
            if (!key.startsWith("category:") && !before.get(key).equals(after.get(key))) return false;
        return true;
    }
}
