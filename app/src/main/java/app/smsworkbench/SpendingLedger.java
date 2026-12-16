package app.smsworkbench;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

/**
 * Canonical spending resolver and single pure-Java query engine (used by Room index syncing,
 * demo mode, and JVM tests so all spending aggregates strictly filter flowType == SPEND and active holds).
 */
final class SpendingLedger {
    record ResolvedRow(
        Ledger.Message message,
        FlowType flowType,
        FlowTypeSource flowTypeSource,
        String pairedTransactionId,
        Long heldUntilMs,
        long effectiveSpendPaise,
        Map<String, Long> categoryPaise,
        String category,
        String categorySource,
        String confidence,
        String merchantKey,
        String merchantDisplay,
        boolean creditCard,
        String methodName,
        String bank,
        String accountSuffix,
        String note,
        String tripTag
    ) {
        boolean countsAsSpend(long nowMs) {
            return flowType == FlowType.SPEND
                && effectiveSpendPaise > 0L
                && (heldUntilMs == null || nowMs >= heldUntilMs);
        }
    }

    private final List<ResolvedRow> allRows;
    private final Map<String, ResolvedRow> byFingerprint;
    private final Map<String, TransferDetector.Suggestion> suggestions;
    private final ZoneId zone;
    private final long nowMs;
    private boolean defaultRules;

    boolean usesDefaultRules() { return defaultRules; }

    private SpendingLedger(
            List<ResolvedRow> allRows,
            Map<String, ResolvedRow> byFingerprint,
            Map<String, TransferDetector.Suggestion> suggestions,
            ZoneId zone,
            long nowMs
    ) {
        this.allRows = Collections.unmodifiableList(allRows);
        this.byFingerprint = Collections.unmodifiableMap(byFingerprint);
        this.suggestions = Collections.unmodifiableMap(suggestions);
        this.zone = zone == null ? ZoneId.systemDefault() : zone;
        this.nowMs = nowMs;
    }

    static SpendingLedger build(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> payeeRules,
            Map<String, WorkbenchStoreFlowOverride> persistedUserFlows,
            Map<String, String> dictionary,
            boolean autoCategorize,
            ZoneId zone,
            long nowMs
    ) {
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        FinanceAdjustments safeAdj = adjustments == null ? FinanceAdjustments.EMPTY : adjustments;
        var dailyPayeeRules = PayeeRule.fromDaily(safeDaily);
        Map<String, PayeeRule> mergedRules = new LinkedHashMap<>(dailyPayeeRules);
        if (payeeRules != null) mergedRules.putAll(payeeRules);

        var detectedSuggestions = TransferDetector.detect(messages, safeDaily, safeAdj, mergedRules, zone);
        var rows = new ArrayList<ResolvedRow>(messages == null ? 0 : messages.size());
        var byFp = new HashMap<String, ResolvedRow>();

        if (messages == null) {
            return new SpendingLedger(rows, byFp, detectedSuggestions, zone, nowMs);
        }

        var creditCards = new HashSet<CardAccounts.Id>();
        for (var account : CardAccounts.index(messages, zone, safeAdj)) {
            if (account.credit()) creditCards.add(account.id());
        }
        var pairedCreditToDebit = buildPairedCreditToDebit(safeDaily, persistedUserFlows);

        for (var m : messages) {
            var resolved = resolveSingle(m, safeDaily, safeAdj, dailyPayeeRules, mergedRules,
                persistedUserFlows, pairedCreditToDebit, creditCards, detectedSuggestions, dictionary, autoCategorize);
            rows.add(resolved);
            byFp.put(resolved.message().fingerprint(), resolved);
        }

        var ledger = new SpendingLedger(rows, byFp, detectedSuggestions, zone, nowMs);
        ledger.defaultRules = mergedRules.equals(dailyPayeeRules) && persistedUserFlows == null
            && dictionary == null && autoCategorize;
        return ledger;
    }

    static Map<String, String> buildPairedCreditToDebit(
            DailyLedger daily,
            Map<String, WorkbenchStoreFlowOverride> persistedUserFlows
    ) {
        var pairedCreditToDebit = new HashMap<String, String>();
        if (persistedUserFlows != null) {
            for (var e : persistedUserFlows.entrySet()) {
                String pair = e.getValue().pairedTransactionId();
                if (pair != null && !pair.isEmpty()) pairedCreditToDebit.putIfAbsent(pair, e.getKey());
            }
        }
        if (daily != null) {
            for (String key : daily.keys()) {
                if (!key.startsWith("flowpair:")) continue;
                String fp = key.substring("flowpair:".length());
                String pair = daily.get(key);
                if (!pair.isEmpty()) pairedCreditToDebit.put(pair, fp);
            }
        }
        return pairedCreditToDebit;
    }

    static ResolvedRow resolveSingle(
            Ledger.Message m,
            DailyLedger safeDaily,
            FinanceAdjustments safeAdj,
            Map<String, PayeeRule> dailyPayeeRules,
            Map<String, PayeeRule> mergedRules,
            Map<String, WorkbenchStoreFlowOverride> persistedUserFlows,
            Map<String, String> pairedCreditToDebit,
            Set<CardAccounts.Id> creditCards,
            Map<String, TransferDetector.Suggestion> detectedSuggestions,
            Map<String, String> dictionary,
            boolean autoCategorize
    ) {
        String fp = m.fingerprint();
        var tx = m.transaction();
        boolean isDup = safeAdj.duplicates().contains(fp);

        FlowType flowType = null;
        FlowTypeSource flowSource = FlowTypeSource.AUTO;
        String pairedId = null;

        // 1. Persisted Room USER override (never overwritten by re-parsing/imports)
        boolean cashUserDecision = ManualCash.isManual(m)
            && FlowTypeSource.USER.name().equals(safeDaily.get("flowsrc:" + fp))
            && FlowType.fromStored(safeDaily.get("flow:" + fp), null) != null;
        if (!cashUserDecision && persistedUserFlows != null && persistedUserFlows.containsKey(fp)) {
            var ov = persistedUserFlows.get(fp);
            if (ov.flowTypeSource() == FlowTypeSource.USER) {
                flowType = ov.flowType();
                flowSource = FlowTypeSource.USER;
                pairedId = ov.pairedTransactionId();
            }
        }
        // 2. DailyLedger USER override (backup/restore + in-memory edits)
        if (flowType == null) {
            String storedFlow = safeDaily.get("flow:" + fp);
            String storedSrc = safeDaily.get("flowsrc:" + fp);
            if (!storedFlow.isEmpty() && FlowTypeSource.USER.name().equals(storedSrc)) {
                flowType = FlowType.fromStored(storedFlow, null);
                if (flowType != null) {
                    flowSource = FlowTypeSource.USER;
                    String pair = safeDaily.get("flowpair:" + fp);
                    pairedId = pair.isEmpty() ? null : pair;
                }
            }
        }
        // 3. Explicit legacy EXCLUDED override
        if (flowType == null && Ledger.EXCLUDED.equals(m.categoryOverride)) {
            flowType = FlowType.EXCLUDED;
            flowSource = FlowTypeSource.USER;
        }
        // 4. Credit leg linked to a user-marked transfer
        if (flowType == null && pairedCreditToDebit != null && pairedCreditToDebit.containsKey(fp)) {
            flowType = FlowType.TRANSFER;
            flowSource = FlowTypeSource.USER;
            pairedId = pairedCreditToDebit.get(fp);
        }
        // 5. Existing FinanceAdjustments (confirmed review Own transfer / Card repayment / Duplicate)
        if (flowType == null && isDup) {
            flowType = FlowType.EXCLUDED;
            flowSource = FlowTypeSource.USER;
        }
        // Manual cash defaults to confirmed spending, after explicit user decisions.
        if (flowType == null && ManualCash.isManual(m)) {
            flowType = FlowType.SPEND;
            flowSource = FlowTypeSource.USER;
        }
        // 6. PayeeRule (only applies when not USER-overridden on this row)
        String payeeKey = PayeeRule.normalizeKey(m);
        PayeeRule rule = payeeKey.isEmpty() ? null : mergedRules.get(payeeKey);
        if (flowType == null && rule != null && rule.flowType() != FlowType.NOT_ME) {
            if (tx != null && tx.kind == FinanceSms.Kind.EXPENSE) {
                flowType = rule.flowType();
                flowSource = FlowTypeSource.AUTO;
            }
        }
        // 7. AutoCategorizer / VendorRules non-spending exclusion
        String merchantDisplay = ManualCash.isManual(m) ? ManualCash.merchantLabel(m) : CategoryReview.merchant(m);
        String merchantKey = DailyLedger.key(merchantDisplay);
        var catResult = AutoCategorizer.classify(m, safeDaily, dailyPayeeRules, dictionary, autoCategorize);
        if (flowType == null && Ledger.EXCLUDED.equals(catResult.category())) {
            flowType = FlowType.EXCLUDED;
            flowSource = FlowTypeSource.AUTO;
        }
        // 8. Default inferred flowType from parsed SMS
        if (flowType == null) {
            flowType = FlowType.inferDefault(tx, m.categoryOverride, m.body);
            flowSource = FlowTypeSource.AUTO;
        }

        // Hold suggested-transfer debits for 3 days unless user answered or dismissed.
        Long heldUntil = null;
        if (flowType == FlowType.SPEND && flowSource == FlowTypeSource.AUTO && detectedSuggestions != null) {
            var suggestion = detectedSuggestions.get(fp);
            if (suggestion != null) {
                heldUntil = suggestion.heldUntilMs();
            }
        }

        // Compute effective spend paise & category allocations strictly when flowType == SPEND
        long effectivePaise = 0L;
        var catPaise = new LinkedHashMap<String, Long>();
        String resolvedCategory = catResult.applied() ? catResult.category() : null;
        String catSource = catResult.source();
        String confidence = catResult.confidence();

        if (flowType == FlowType.SPEND && tx != null && tx.kind == FinanceSms.Kind.EXPENSE && !isDup) {
            var net = safeAdj.expense(m);
            if (net != null && net.signum() > 0) {
                long personal = m.hasPeople() ? m.people.personal() : -1L;
                if (personal == 0L) {
                    effectivePaise = 0L;
                } else if (m.hasSplit()) {
                    long[] portions = m.split.stream().mapToLong(CategorySplit.Part::paise).toArray();
                    if (personal > 0L) portions = PeopleSplit.apportioned(personal, portions);
                    BigDecimal original = Ledger.expense(m);
                    if (original != null && original.signum() > 0 && net.compareTo(original) != 0) {
                        long baseSum = Arrays.stream(portions).sum();
                        long scaled = CategorySplit.paise(BigDecimal.valueOf(baseSum, 2)
                            .multiply(net).divide(original, 2, RoundingMode.HALF_UP));
                        portions = PeopleSplit.apportioned(scaled, portions);
                    }
                    for (int i = 0; i < portions.length; i++) {
                        if (portions[i] > 0L) {
                            catPaise.merge(m.split.get(i).category(), portions[i], Long::sum);
                            effectivePaise += portions[i];
                        }
                    }
                } else {
                    long basePaise = personal > 0L ? personal : CategorySplit.paise(net);
                    if (personal > 0L) {
                        BigDecimal original = Ledger.expense(m);
                        if (original != null && original.signum() > 0 && net.compareTo(original) != 0) {
                            basePaise = CategorySplit.paise(CategorySplit.rupees(personal)
                                .multiply(net).divide(original, 2, RoundingMode.HALF_UP));
                        }
                    }
                    effectivePaise = Math.max(0L, basePaise);
                    if (effectivePaise > 0L) {
                        String explicitCat = safeDaily.category(m);
                        String ruleCat = (rule != null && rule.flowType() == FlowType.SPEND && rule.category() != null)
                            ? rule.category() : null;
                        String cat = !explicitCat.isEmpty() ? explicitCat
                            : ruleCat != null ? ruleCat
                            : resolvedCategory != null && !resolvedCategory.isEmpty() ? resolvedCategory
                            : Ledger.category(m);
                        if (ruleCat != null && explicitCat.isEmpty() && m.categoryOverride == null) {
                            resolvedCategory = ruleCat;
                            catSource = AutoCategorizer.SOURCE_RULE;
                            confidence = AutoCategorizer.CONF_HIGH;
                        } else if (resolvedCategory == null || resolvedCategory.isEmpty()) {
                            resolvedCategory = cat;
                        }
                        catPaise.put(cat, effectivePaise);
                    }
                }
            }
        }

        var method = safeAdj.method(m);
        boolean isCard = false;
        String suffix = null;
        if (TransactionParties.hasCardDetails(m.body) && !CardAccounts.isDebitCard(m.body)) {
            suffix = TransactionParties.cardSuffix(m.body);
            String bank = BankBalances.bankFor(m);
            isCard = CardAccounts.isCreditCard(m.body)
                || (bank != null && creditCards != null && creditCards.contains(new CardAccounts.Id(bank, suffix)));
            if (method == Trip.Method.UNKNOWN && isCard) method = Trip.Method.CARD;
        }
        String bank = BankBalances.bankFor(m);
        String note = safeDaily.note(m);
        String tripTag = safeDaily.get("triptag:" + fp);
        if (tripTag.isEmpty()) tripTag = safeDaily.tags(m);

        return new ResolvedRow(
            m, flowType, flowSource, pairedId, heldUntil, effectivePaise,
            Collections.unmodifiableMap(catPaise), resolvedCategory, catSource, confidence,
            merchantKey, merchantDisplay, isCard, method == null ? "" : method.name(),
            bank, suffix, note.isEmpty() ? null : note, tripTag.isEmpty() ? null : tripTag
        );
    }

    record WorkbenchStoreFlowOverride(FlowType flowType, FlowTypeSource flowTypeSource, String pairedTransactionId) {}

    // The index holds messages, not allocations. Reuse it across journal-only
    // updates, and resolve amounts and expiring holds against the current ledger.
    private volatile Map<YearMonth, List<Ledger.Message>> monthIndex;

    List<Ledger.Message> messagesInMonth(YearMonth month, ZoneId requestedZone) {
        var index = zone.equals(requestedZone) ? monthIndex : null;
        if (index == null) {
            index = new HashMap<>();
            for (var row : allRows) {
                var key = YearMonth.from(Trip.effectiveInstant(row.message(), requestedZone).atZone(requestedZone));
                index.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row.message());
            }
            index.replaceAll((key, values) -> Collections.unmodifiableList(values));
            if (zone.equals(requestedZone)) monthIndex = index;
        }
        return index.getOrDefault(month, Collections.emptyList());
    }

    List<ResolvedRow> allRows() { return allRows; }
    ResolvedRow rowFor(String fingerprint) { return byFingerprint.get(fingerprint); }
    Map<String, TransferDetector.Suggestion> suggestions() { return suggestions; }

    SpendingLedger withUpdatedRows(Map<String, ResolvedRow> updates, long updatedNowMs) {
        return withUpdatedRows(updates, updatedNowMs, false);
    }

    SpendingLedger withUpdatedRows(Map<String, ResolvedRow> updates, long updatedNowMs, boolean categoryOnly) {
        if (updates == null || updates.isEmpty()) return this;
        var nextRows = new ArrayList<ResolvedRow>(allRows.size());
        var nextByFp = new HashMap<String, ResolvedRow>(byFingerprint);
        for (var existing : allRows) {
            String fp = existing.message().fingerprint();
            var replacement = updates.get(fp);
            if (replacement != null) {
                nextRows.add(replacement);
                nextByFp.put(fp, replacement);
            } else {
                nextRows.add(existing);
            }
        }
        var next = new SpendingLedger(nextRows, nextByFp, suggestions, zone, updatedNowMs);
        next.monthIndex = monthIndex;
        next.defaultRules = defaultRules && categoryOnly;
        return next;
    }

    List<TransferDetector.Suggestion> activeSuggestions() {
        var active = new ArrayList<TransferDetector.Suggestion>();
        for (var s : suggestions.values()) {
            var row = byFingerprint.get(s.debit().fingerprint());
            if (row != null && row.flowType() == FlowType.SPEND && row.flowTypeSource() == FlowTypeSource.AUTO && s.isHeldAt(nowMs)) {
                active.add(s);
            }
        }
        return active;
    }

    long spendBetween(long startMs, long endMs) {
        long sum = 0L;
        for (var r : allRows) {
            long ts = Trip.effectiveMs(r.message(), zone);
            if (ts >= startMs && ts < endMs && r.countsAsSpend(nowMs)) {
                sum += r.effectiveSpendPaise();
            }
        }
        return sum;
    }

    BigDecimal spendRupeesOnDay(LocalDate day, ZoneId zone) {
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        return CategorySplit.rupees(spendBetween(start, end));
    }

    Map<String, BigDecimal> categoryTotals(YearMonth month, ZoneId zone) {
        long start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        return categoryTotalsBetween(start, end);
    }

    Map<String, BigDecimal> categoryTotalsBetween(long startMs, long endMs) {
        var totals = new TreeMap<String, BigDecimal>();
        for (var r : allRows) {
            long ts = Trip.effectiveMs(r.message(), zone);
            if (ts < startMs || ts >= endMs || !r.countsAsSpend(nowMs)) continue;
            r.categoryPaise().forEach((cat, paise) -> totals.merge(cat, CategorySplit.rupees(paise), BigDecimal::add));
        }
        return totals;
    }

    Set<LocalDate> spendDays(ZoneId zone) {
        var days = new HashSet<LocalDate>();
        for (var r : allRows) {
            if (r.countsAsSpend(nowMs)) {
                days.add(Trip.effectiveInstant(r.message(), zone).atZone(zone).toLocalDate());
            }
        }
        return days;
    }

    static double labelCoverageShare(Map<String, BigDecimal> categoryTotals) {
        if (categoryTotals == null || categoryTotals.isEmpty()) return 1.0;
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal labelled = BigDecimal.ZERO;
        for (var e : categoryTotals.entrySet()) {
            BigDecimal val = e.getValue();
            if (val == null || val.signum() <= 0) continue;
            total = total.add(val);
            if (!isGenericCategory(e.getKey())) {
                labelled = labelled.add(val);
            }
        }
        if (total.signum() == 0) return 1.0;
        return labelled.divide(total, 6, RoundingMode.HALF_UP).doubleValue();
    }

    static boolean isGenericCategory(String category) {
        if (category == null) return true;
        String trimmed = category.trim();
        return trimmed.isEmpty()
            || "Payments".equalsIgnoreCase(trimmed)
            || "Other".equalsIgnoreCase(trimmed)
            || "Unknown".equalsIgnoreCase(trimmed);
    }
}
