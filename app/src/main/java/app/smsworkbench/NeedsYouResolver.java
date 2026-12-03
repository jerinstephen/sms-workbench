package app.smsworkbench;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Pure-Java single source of truth for Needs You priority across Today and Home Widgets. */
final class NeedsYouResolver {
    enum Kind {
        SUGGESTED_TRANSFER,
        UNUSUAL_DEBIT,
        UNLABELED_LARGE,
        UPCOMING_BILL_SHORTFALL
    }

    record PendingItem(
        Kind kind,
        TransferDetector.Suggestion suggestion,
        Ledger.Message message,
        DueReminder bill,
        String fingerprint,
        BigDecimal amount,
        String payeeName,
        String categoryName,
        String reason,
        String pairedCreditFingerprint,
        BigDecimal shortfall,
        int matchCount
    ) {}

    private NeedsYouResolver() {}

    static boolean isAlreadyResolved(DailyLedger daily, String fingerprint) {
        if (daily == null || fingerprint == null || fingerprint.isEmpty()) return true;
        if (FlowTypeSource.USER.name().equals(daily.get("flowsrc:" + fingerprint))) return true;
        return "1".equals(daily.get("needsdismiss:" + fingerprint));
    }

    static PendingItem resolveTransactionOnly(
            List<Ledger.Message> messages,
            DailyLedger daily,
            SpendingLedger spending,
            LocalDate today,
            ZoneId zone,
            long nowMs
    ) {
        return resolve(messages, daily, spending, null, today, zone, nowMs, false);
    }

    static PendingItem resolveForApp(
            List<Ledger.Message> messages,
            DailyLedger daily,
            SpendingLedger spending,
            PaydayPlan.PaceSnapshot snap,
            LocalDate today,
            ZoneId zone,
            long nowMs
    ) {
        return resolve(messages, daily, spending, snap, today, zone, nowMs, true);
    }

    static int countTransactionPrompts(
            DailyLedger daily,
            SpendingLedger spending,
            LocalDate today,
            ZoneId zone,
            long nowMs
    ) {
        if (spending == null) return 0;
        int total = spending.activeSuggestions().size();
        var item = resolve(Collections.emptyList(), daily, spending, null, today, zone, nowMs, false);
        if (item == null) return 0;
        if (item.kind() == Kind.SUGGESTED_TRANSFER) return Math.max(1, total);
        return 1;
    }

    private static PendingItem resolve(
            List<Ledger.Message> messages,
            DailyLedger daily,
            SpendingLedger spending,
            PaydayPlan.PaceSnapshot snap,
            LocalDate today,
            ZoneId zone,
            long nowMs,
            boolean includeBills
    ) {
        if (spending == null) return null;

        // 1. Suggested transfer (highest priority)
        var activeHolds = spending.activeSuggestions();
        if (!activeHolds.isEmpty()) {
            var h = activeHolds.get(0);
            BigDecimal amt = h.debit().transaction() == null ? BigDecimal.ZERO : h.debit().transaction().amount;
            var party = TransactionParties.from(h.debit(), false);
            String who = party.to().isEmpty() ? party.toLabel() : party.to();
            String pairFp = h.credit() == null ? null : h.credit().fingerprint();
            return new PendingItem(
                Kind.SUGGESTED_TRANSFER,
                h,
                h.debit(),
                null,
                h.debit().fingerprint(),
                amt,
                who,
                "",
                h.reason(),
                pairFp,
                BigDecimal.ZERO,
                activeHolds.size()
            );
        }

        // 2. Unusual debit (last 72h >= ₹1,000 and >= 3x median over last 35d, still AUTO)
        var priorAmounts = new ArrayList<BigDecimal>();
        SpendingLedger.ResolvedRow unusualRow = null;
        long cutoffRecent = nowMs - 3L * 86_400_000L;
        for (var r : spending.allRows()) {
            if (!r.countsAsSpend(nowMs)) continue;
            if (r.message().date < cutoffRecent && r.message().date >= nowMs - 35L * 86_400_000L) {
                priorAmounts.add(CategorySplit.rupees(r.effectiveSpendPaise()));
            }
        }
        if (priorAmounts.size() >= 5) {
            Collections.sort(priorAmounts);
            BigDecimal median = priorAmounts.get(priorAmounts.size() / 2);
            BigDecimal threshold = median.multiply(BigDecimal.valueOf(3));
            for (var r : spending.allRows()) {
                var m = r.message();
                if (!r.countsAsSpend(nowMs) || m.date < cutoffRecent || r.flowTypeSource() != FlowTypeSource.AUTO) continue;
                if (daily != null && "1".equals(daily.get("needsdismiss:" + m.fingerprint()))) continue;
                BigDecimal amt = CategorySplit.rupees(r.effectiveSpendPaise());
                if (amt.compareTo(new BigDecimal("1000")) >= 0 && amt.compareTo(threshold) >= 0) {
                    if (unusualRow == null || amt.compareTo(CategorySplit.rupees(unusualRow.effectiveSpendPaise())) > 0) {
                        unusualRow = r;
                    }
                }
            }
        }
        if (unusualRow != null) {
            Ledger.Message um = unusualRow.message();
            BigDecimal amt = CategorySplit.rupees(unusualRow.effectiveSpendPaise());
            var party = TransactionParties.from(um, false);
            String who = party.to().isEmpty() ? party.toLabel() : party.to();
            return new PendingItem(
                Kind.UNUSUAL_DEBIT,
                null,
                um,
                null,
                um.fingerprint(),
                amt,
                who,
                "",
                "Larger than your usual payments",
                null,
                BigDecimal.ZERO,
                1
            );
        }

        // 3. Unlabeled large payment (>= ₹1,000 in Payments/Other without user category)
        long monthStart = YearMonth.from(today).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        SpendingLedger.ResolvedRow largeUnlabeled = null;
        for (var r : spending.allRows()) {
            var m = r.message();
            if (!r.countsAsSpend(nowMs) || m.date < monthStart) continue;
            if (r.effectiveSpendPaise() < 100_000L) continue;
            if (daily != null && (!daily.category(m).isEmpty() || "1".equals(daily.get("needsdismiss:" + m.fingerprint())))) continue;
            if (!SpendingLedger.isGenericCategory(r.category())) continue;
            if (largeUnlabeled == null || r.effectiveSpendPaise() > largeUnlabeled.effectiveSpendPaise()) {
                largeUnlabeled = r;
            }
        }
        if (largeUnlabeled != null) {
            Ledger.Message lm = largeUnlabeled.message();
            BigDecimal amt = CategorySplit.rupees(largeUnlabeled.effectiveSpendPaise());
            String who = largeUnlabeled.merchantDisplay() != null && !largeUnlabeled.merchantDisplay().isEmpty()
                ? largeUnlabeled.merchantDisplay() : TransactionParties.from(lm, false).toLabel();
            String catName = largeUnlabeled.category() == null ? "Payments" : largeUnlabeled.category();
            return new PendingItem(
                Kind.UNLABELED_LARGE,
                null,
                lm,
                null,
                lm.fingerprint(),
                amt,
                who,
                catName,
                "Sitting in \"" + catName + "\" this month",
                null,
                BigDecimal.ZERO,
                1
            );
        }

        // 4. Upcoming-bill problem (shortfall vs currentBalance within next 7 days, app only)
        if (includeBills && snap != null && snap.hasBalance() && messages != null) {
            DueReminder problem = null;
            for (var m : messages) {
                var b = DueReminder.from(m, daily);
                if (b == null || b.closed(daily) || b.paise() <= 0) continue;
                if (daily != null && "1".equals(daily.get("needsdismiss:" + b.id()))) continue;
                long days = ChronoUnit.DAYS.between(today, b.at().toLocalDate());
                if (days < 0 || days > 7) continue;
                if (DueReminder.shortfall(b.paise(), snap.currentBalance()).signum() > 0) {
                    if (problem == null || b.at().isBefore(problem.at())) problem = b;
                }
            }
            if (problem != null) {
                BigDecimal shortAmt = DueReminder.shortfall(problem.paise(), snap.currentBalance());
                return new PendingItem(
                    Kind.UPCOMING_BILL_SHORTFALL,
                    null,
                    problem.message(),
                    problem,
                    problem.id(),
                    CategorySplit.rupees(problem.paise()),
                    problem.label(),
                    "",
                    "Short of balance",
                    null,
                    shortAmt,
                    1
                );
            }
        }
        return null;
    }
}
