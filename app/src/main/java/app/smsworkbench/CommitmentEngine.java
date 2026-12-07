package app.smsworkbench;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure-JVM orchestrator for Balance After Commitments, delegating liability math,
 * double-deduction resolution, rollover collection, and payment matching to focused collaborators.
 */
final class CommitmentEngine {
    static final String KEY_COMMIT = "commit:";
    static final String KEY_COMMIT_OV = "commitov:";
    static final String KEY_COMMIT_PAY = "commitpay:";
    static final String KEY_COMMIT_SKIP = "commitskip:";
    static final String KEY_COMMIT_REJ = "commitrej:";
    static final String KEY_MANUAL_BAL = "commit:balance_override";

    private static final DateTimeFormatter PERIOD_LABEL = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH);
    private static final long STALE_THRESHOLD_MS = 14L * 86_400_000L;

    private CommitmentEngine() {}

    static CommitmentModels.CommitmentsSnapshot compute(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> payeeRules,
            List<BankBalances.History> rawHistories,
            Set<String> hiddenCardKeys,
            LocalDate today,
            ZoneId zone,
            long nowMs
    ) {
        List<Ledger.Message> safeMessages = messages == null ? Collections.emptyList() : messages;
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        FinanceAdjustments safeAdj = adjustments == null ? FinanceAdjustments.EMPTY : adjustments;
        YearMonth period = YearMonth.from(today);
        String periodLabel = PERIOD_LABEL.format(period);

        var dedupedMessages = DoubleDeductionResolver.deduplicateMessages(safeMessages, safeAdj);
        var spending = SpendingLedger.build(
            dedupedMessages, safeDaily, safeAdj, payeeRules, null, null, true, zone, nowMs);

        // 1. Bank balance (never silent zero when missing)
        List<BankBalances.History> histories = rawHistories != null
            ? rawHistories
            : BankBalances.history(dedupedMessages, zone, safeDaily);

        var bankAccounts = new ArrayList<CommitmentModels.BankAccountBalance>();
        long totalBankPaise = 0L;
        CommitmentModels.BalanceSourceKind overallBalanceKind = CommitmentModels.BalanceSourceKind.MISSING;
        long newestBalanceObsMs = 0L;

        boolean hasEstimatedAccount = false;
        boolean hasReportedAccount = false;
        for (var h : histories) {
            var latest = h.latest();
            var est = h.estimate();
            long amtPaise = est != null && est.amount() != null
                ? CategorySplit.paise(est.amount())
                : latest != null && latest.amount() != null ? CategorySplit.paise(latest.amount()) : 0L;
            int moves = est == null ? 0 : est.movements();
            CommitmentModels.BalanceSourceKind kind = moves > 0
                ? CommitmentModels.BalanceSourceKind.ESTIMATED
                : CommitmentModels.BalanceSourceKind.REPORTED;
            if (kind == CommitmentModels.BalanceSourceKind.ESTIMATED) hasEstimatedAccount = true;
            else hasReportedAccount = true;
            long obsMs = Math.max(
                latest == null ? 0L : Math.max(latest.effectiveAt(), latest.received()),
                est == null ? 0L : est.updated()
            );
            newestBalanceObsMs = Math.max(newestBalanceObsMs, obsMs);
            String label = latest == null ? "Bank Account"
                : latest.bank() + (latest.account().isEmpty() ? "" : " · •••• " + latest.account());
            String key = latest == null ? label : latest.bank() + "|" + latest.account();
            String detail = moves > 0
                ? "Reported + " + moves + (moves == 1 ? " Subsequent SMS Movement" : " Subsequent SMS Movements")
                : "Latest Reported Balance SMS";
            bankAccounts.add(new CommitmentModels.BankAccountBalance(key, label, amtPaise, kind, moves, obsMs, detail));
            totalBankPaise += amtPaise;
        }

        String manualBalanceRaw = safeDaily.get(KEY_MANUAL_BAL);
        boolean hasBankBalance = !bankAccounts.isEmpty();
        if (!hasBankBalance && !manualBalanceRaw.isEmpty()) {
            BigDecimal parsedManual = RolloverCalculator.parseManualAmount(manualBalanceRaw);
            if (parsedManual != null) {
                hasBankBalance = true;
                totalBankPaise = CategorySplit.paise(parsedManual);
                overallBalanceKind = CommitmentModels.BalanceSourceKind.MANUAL;
                long ts = safeDaily.number(safeDaily.get(KEY_MANUAL_BAL + ":at"));
                newestBalanceObsMs = ts > 0L ? ts : nowMs;
                bankAccounts.add(new CommitmentModels.BankAccountBalance(
                    "manual", "Manual Bank Balance", totalBankPaise,
                    CommitmentModels.BalanceSourceKind.MANUAL, 0, newestBalanceObsMs, "Entered Manually"));
            }
        } else if (hasBankBalance && !manualBalanceRaw.isEmpty()) {
            // Explicit user override takes precedence if set after newest SMS observation.
            long overrideAt = safeDaily.number(safeDaily.get(KEY_MANUAL_BAL + ":at"));
            BigDecimal parsedManual = RolloverCalculator.parseManualAmount(manualBalanceRaw);
            if (parsedManual != null && overrideAt > newestBalanceObsMs) {
                long overridePaise = CategorySplit.paise(parsedManual);
                bankAccounts.clear();
                bankAccounts.add(new CommitmentModels.BankAccountBalance(
                    "manual", "Manual Bank Balance Override", overridePaise,
                    CommitmentModels.BalanceSourceKind.MANUAL, 0, overrideAt, "Manual Override After SMS"));
                totalBankPaise = overridePaise;
                overallBalanceKind = CommitmentModels.BalanceSourceKind.MANUAL;
                newestBalanceObsMs = overrideAt;
            }
        }
        if (hasBankBalance && overallBalanceKind == CommitmentModels.BalanceSourceKind.MISSING) {
            overallBalanceKind = hasEstimatedAccount
                ? CommitmentModels.BalanceSourceKind.ESTIMATED
                : (hasReportedAccount ? CommitmentModels.BalanceSourceKind.REPORTED : CommitmentModels.BalanceSourceKind.MISSING);
        }

        // 2. Credit card liabilities
        var cardAccounts = CardAccounts.index(dedupedMessages, zone, safeAdj, safeDaily);
        var cards = new ArrayList<CommitmentModels.CardLiability>();
        long totalCardPaise = 0L;
        for (var card : cardAccounts) {
            if (!card.credit()) continue;
            if (CardLiabilityCalculator.isCardHidden(card.id(), hiddenCardKeys)) continue;
            var liability = CardLiabilityCalculator.compute(card);
            cards.add(liability);
            totalCardPaise += liability.totalLiabilityPaise();
            newestBalanceObsMs = Math.max(newestBalanceObsMs, liability.asOfMs());
        }

        // 3. Background salary estimate (internal only)
        CommitmentModels.SalaryEstimate salaryEstimate = SalaryDetector.detect(dedupedMessages, spending, safeDaily, safeAdj, zone);

        // 4. Collect commitments & rollovers
        var candidates = RolloverCalculator.collectCommitments(dedupedMessages, spending, safeDaily, period, today, zone);

        // 5. Reconcile candidate payments without double deductions
        var resolvedCommitments = new ArrayList<CommitmentModels.CommitmentRecord>();
        var excludedItems = new ArrayList<CommitmentModels.ExcludedOrPaidItem>();
        var uncertainMap = new LinkedHashMap<String, List<CommitmentModels.CandidatePayment>>();
        var usedPaymentFingerprints = new HashSet<String>();
        var rowByFp = new HashMap<String, SpendingLedger.ResolvedRow>(spending.allRows().size() * 2 + 1);
        for (var r : spending.allRows()) rowByFp.put(r.message().fingerprint(), r);

        long totalEmiPaise = 0L;
        long totalUtilityPaise = 0L;
        long totalSubPaise = 0L;
        var preClaimed = DoubleDeductionResolver.collectPreClaimedFingerprints(candidates, safeDaily);

        for (var draft : candidates) {
            var res = CommitmentMatcher.reconcile(
                draft, spending, rowByFp, safeDaily, period, zone, preClaimed, usedPaymentFingerprints
            );
            CommitmentModels.CommitmentRecord finalRec = res.record();
            resolvedCommitments.add(finalRec);
            if (!res.uncertain().isEmpty()) {
                uncertainMap.put(finalRec.id(), Collections.unmodifiableList(res.uncertain()));
            }
            if (finalRec.includedInTotal() && finalRec.remainingUnpaidPaise() > 0L) {
                switch (finalRec.category()) {
                    case EMI_LOAN -> totalEmiPaise += finalRec.remainingUnpaidPaise();
                    case UTILITY -> totalUtilityPaise += finalRec.remainingUnpaidPaise();
                    case SUBSCRIPTION -> totalSubPaise += finalRec.remainingUnpaidPaise();
                }
            } else if (!finalRec.includedInTotal() || finalRec.status() == CommitmentModels.CommitmentStatus.PAID
                    || finalRec.status() == CommitmentModels.CommitmentStatus.SKIPPED || finalRec.cardFinanced()) {
                String ref = finalRec.linkedPaymentIds().isEmpty() ? finalRec.sourceRef() : String.join(", ", finalRec.linkedPaymentIds());
                excludedItems.add(new CommitmentModels.ExcludedOrPaidItem(
                    finalRec.id(), finalRec.title(), finalRec.amountPaise(),
                    finalRec.category().label, finalRec.reason(), ref
                ));
            }
        }

        // Surface own-account transfers excluded from commitments/spending for transparency
        for (var row : spending.allRows()) {
            var m = row.message();
            if (row.flowType() == FlowType.TRANSFER && !FinanceSms.cardPayment(m.body)
                    && YearMonth.from(Instant.ofEpochMilli(m.date).atZone(zone)).equals(period)) {
                long amt = m.transaction() == null ? 0L : CategorySplit.paise(m.transaction().amount);
                if (amt > 0L) {
                    String title = DailyLedger.vendor(m);
                    excludedItems.add(new CommitmentModels.ExcludedOrPaidItem(
                        "xfer:" + m.fingerprint(),
                        title.isEmpty() ? "Own-Account Transfer" : title,
                        amt,
                        "Transfer",
                        "Excluded Transfer Between Own Accounts",
                        m.fingerprint()
                    ));
                }
            }
        }

        long totalCommitmentsPaise = totalEmiPaise + totalCardPaise + totalUtilityPaise + totalSubPaise;
        long availablePaise = hasBankBalance ? (totalBankPaise - totalCommitmentsPaise) : 0L;
        boolean shortfall = hasBankBalance && availablePaise < 0L;

        boolean staleData = hasBankBalance && newestBalanceObsMs > 0L && (nowMs - newestBalanceObsMs) > STALE_THRESHOLD_MS;
        String warning = "";
        if (!hasBankBalance) {
            warning = "No Bank Balance SMS Found Yet. Connect SMS or Enter Your Balance Manually.";
        } else if (staleData) {
            warning = "Latest Balance Observation Is Over 14 Days Old; Available Figure May Be Stale.";
        }

        resolvedCommitments.sort(Comparator
            .comparing((CommitmentModels.CommitmentRecord r) -> !r.includedInTotal())
            .thenComparing(r -> r.dueDate() == null ? LocalDate.MAX : r.dueDate())
            .thenComparing(CommitmentModels.CommitmentRecord::title));

        return new CommitmentModels.CommitmentsSnapshot(
            period, periodLabel, hasBankBalance, overallBalanceKind, totalBankPaise,
            totalEmiPaise, totalCardPaise, totalUtilityPaise, totalSubPaise, totalCommitmentsPaise,
            availablePaise, shortfall, staleData, warning, nowMs,
            Collections.unmodifiableList(bankAccounts),
            Collections.unmodifiableList(cards),
            Collections.unmodifiableList(resolvedCommitments),
            Collections.unmodifiableList(excludedItems),
            Collections.unmodifiableMap(uncertainMap),
            salaryEstimate
        );
    }

    // ---- DailyLedger Persistence Mutations ----

    static DailyLedger addManualCommitment(
            DailyLedger daily,
            CommitmentModels.CommitmentCategory category,
            String title,
            long amountPaise,
            LocalDate dueDate,
            CommitmentModels.CommitmentRecurrence recurrence,
            String accountHint
    ) {
        String id = "cman_" + UUID.randomUUID().toString().substring(0, 8);
        return saveManualOrUpdated(daily, id, category, title, amountPaise, dueDate, recurrence, accountHint, "manual:" + dueDate);
    }

    static DailyLedger saveManualOrUpdated(
            DailyLedger daily,
            String id,
            CommitmentModels.CommitmentCategory category,
            String title,
            long amountPaise,
            LocalDate dueDate,
            CommitmentModels.CommitmentRecurrence recurrence,
            String accountHint,
            String sourceRef
    ) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        String baseId = RolloverCalculator.baseIdOf(id);
        String cleanTitle = title == null || title.trim().isEmpty() ? "Commitment" : title.trim();
        String mKey = PayeeRule.normalizeKey(cleanTitle);
        long safePaise = Math.max(0L, amountPaise);
        LocalDate safeDue = dueDate == null ? LocalDate.now() : dueDate;
        YearMonth ym = YearMonth.from(safeDue);

        if (baseId.startsWith("cman_")) {
            String encoded = "v1|" + category.name() + "|" + RolloverCalculator.escape(cleanTitle)
                + "|" + RolloverCalculator.escape(mKey) + "|" + safePaise + "|" + safeDue + "|" + recurrence.name()
                + "|" + RolloverCalculator.escape(accountHint == null ? "" : accountHint)
                + "|" + RolloverCalculator.escape(sourceRef == null ? "manual" : sourceRef);
            return base.with(KEY_COMMIT + baseId, encoded);
        }
        String ovValue = "v1|" + CommitmentModels.CommitmentStatus.CONFIRMED.name()
            + "|" + safePaise + "|" + safeDue + "|" + category.name() + "|" + RolloverCalculator.escape(cleanTitle);
        return base.with(KEY_COMMIT_OV + baseId + ":" + ym, ovValue)
            .with(KEY_COMMIT_OV + baseId + ":global", "v1|" + CommitmentModels.CommitmentStatus.CONFIRMED.name()
                + "|" + safePaise + "||" + category.name() + "|" + RolloverCalculator.escape(cleanTitle));
    }

    static DailyLedger markPaid(
            DailyLedger daily,
            CommitmentModels.CommitmentRecord record,
            YearMonth period,
            long paidPaise,
            String linkedFingerprint
    ) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        if (record == null) return base;
        String baseId = RolloverCalculator.baseIdOf(record.id());
        YearMonth targetYm = RolloverCalculator.extractPeriod(record.id(), period);

        var fps = new LinkedHashSet<>(record.linkedPaymentIds());
        if (linkedFingerprint != null && !linkedFingerprint.isEmpty()) fps.add(linkedFingerprint);

        boolean full = paidPaise <= 0L || paidPaise >= record.amountPaise();
        long finalPaid = full ? record.amountPaise() : Math.max(0L, paidPaise);
        String payVal = "v1|" + finalPaid + "|" + String.join(",", fps);

        DailyLedger next = base.with(KEY_COMMIT_PAY + baseId + ":" + targetYm, payVal)
            .with(KEY_COMMIT_SKIP + baseId + ":" + targetYm, "");
        String statusStr = full ? "PAID" : "CONFIRMED";
        next = next.with(KEY_COMMIT_OV + baseId + ":" + targetYm,
            "v1|" + statusStr + "|" + record.amountPaise() + "||" + record.category().name() + "|" + RolloverCalculator.escape(record.title()));
        if (linkedFingerprint != null && !linkedFingerprint.isEmpty() && (baseId.startsWith("cdue_") || baseId.startsWith("cmanbill_"))) {
            String remId = baseId.startsWith("cdue_") ? baseId.substring(5) : baseId.substring(9);
            if (full) next = next.with("paid:" + remId, "1");
            next = next.with("billmatch:" + remId, linkedFingerprint);
        } else if (full && baseId.startsWith("cemi_")) {
            next = next.with("emipaid:" + baseId.substring(5) + ":" + targetYm, "1");
        }
        return next;
    }

    static DailyLedger setSkipped(DailyLedger daily, CommitmentModels.CommitmentRecord record, YearMonth period, boolean skipped) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        if (record == null) return base;
        String baseId = RolloverCalculator.baseIdOf(record.id());
        YearMonth targetYm = RolloverCalculator.extractPeriod(record.id(), period);
        DailyLedger next = base.with(KEY_COMMIT_SKIP + baseId + ":" + targetYm, skipped ? "1" : "");
        if (!skipped) {
            next = next.with(KEY_COMMIT_OV + baseId + ":" + targetYm, "")
                .with(KEY_COMMIT_PAY + baseId + ":" + targetYm, "");
            if (baseId.startsWith("cdue_") || baseId.startsWith("cmanbill_")) {
                String remId = baseId.startsWith("cdue_") ? baseId.substring(5) : baseId.substring(9);
                next = next.with("paid:" + remId, "").with("billmatch:" + remId, "");
            } else if (baseId.startsWith("cemi_")) {
                next = next.with("emipaid:" + baseId.substring(5) + ":" + targetYm, "");
            }
        }
        return next;
    }

    static DailyLedger rejectCandidate(DailyLedger daily, CommitmentModels.CommitmentRecord record, String candidateFp) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        if (record == null || candidateFp == null || candidateFp.isEmpty()) return base;
        return base.with(KEY_COMMIT_REJ + RolloverCalculator.baseIdOf(record.id()) + ":" + candidateFp, "1");
    }

    static DailyLedger setManualBankBalance(DailyLedger daily, long paise, long nowMs) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        return base.with(KEY_MANUAL_BAL, CategorySplit.rupees(paise).toPlainString())
            .with(KEY_MANUAL_BAL + ":at", Long.toString(nowMs));
    }

    static DailyLedger clearManualBankBalance(DailyLedger daily) {
        DailyLedger base = daily == null ? DailyLedger.EMPTY : daily;
        return base.with(KEY_MANUAL_BAL, "").with(KEY_MANUAL_BAL + ":at", "");
    }
}
