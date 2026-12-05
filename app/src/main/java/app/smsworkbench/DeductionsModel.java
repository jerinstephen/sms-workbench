package app.smsworkbench;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure-JVM preparation for the Deductions screen.
 * Separates commitment partitioning and 45-day payment SMS candidate filtering off the UI thread.
 */
final class DeductionsModel {
    record Prepared(
        CommitmentModels.CommitmentsSnapshot snapshot,
        boolean hasManualAccount,
        List<CommitmentModels.CommitmentRecord> activeCommitments,
        List<CommitmentModels.CommitmentRecord> settledCommitments,
        List<CommitmentModels.ExcludedOrPaidItem> visibleExcludedItems,
        List<Ledger.Message> linkablePaymentSms,
        long computedAt
    ) {
        long contentSignature() {
            int snapHash = 0;
            if (snapshot != null) {
                snapHash = Objects.hash(
                    snapshot.period(),
                    snapshot.hasBankBalance(),
                    snapshot.overallBalanceKind(),
                    snapshot.bankBalancePaise(),
                    snapshot.emiLoanPaise(),
                    snapshot.cardOutstandingPaise(),
                    snapshot.utilitiesPaise(),
                    snapshot.subscriptionsPaise(),
                    snapshot.totalCommitmentsPaise(),
                    snapshot.availablePaise(),
                    snapshot.shortfall(),
                    snapshot.staleData(),
                    snapshot.bankAccounts(),
                    snapshot.cards(),
                    snapshot.commitments(),
                    snapshot.excludedItems(),
                    snapshot.uncertainMatches(),
                    snapshot.salaryEstimate()
                );
            }
            return Objects.hash(
                snapHash,
                hasManualAccount,
                activeCommitments,
                settledCommitments,
                visibleExcludedItems,
                linkablePaymentSms == null ? 0 : linkablePaymentSms.size()
            );
        }
    }

    private DeductionsModel() {}

    static Prepared prepare(
            CommitmentModels.CommitmentsSnapshot snapshot,
            List<Ledger.Message> financialMessages,
            long nowMs
    ) {
        if (snapshot == null) {
            return new Prepared(null, false, Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), nowMs);
        }
        boolean hasManual = false;
        for (var acct : snapshot.bankAccounts()) {
            if (acct.sourceKind() == CommitmentModels.BalanceSourceKind.MANUAL) {
                hasManual = true;
                break;
            }
        }

        var activeList = new ArrayList<CommitmentModels.CommitmentRecord>();
        var settledList = new ArrayList<CommitmentModels.CommitmentRecord>();
        var settledIds = new HashSet<String>();
        for (var rec : snapshot.commitments()) {
            if (rec.includedInTotal() && rec.remainingUnpaidPaise() > 0L) {
                activeList.add(rec);
            } else {
                settledList.add(rec);
                settledIds.add(rec.id());
            }
        }

        var visibleExcluded = new ArrayList<CommitmentModels.ExcludedOrPaidItem>();
        for (var ex : snapshot.excludedItems()) {
            if (!settledIds.contains(ex.id())) {
                visibleExcluded.add(ex);
            }
        }

        long cutoff = nowMs - 45L * 86_400_000L;
        var candidates = new ArrayList<Ledger.Message>();
        if (financialMessages != null) {
            for (var m : financialMessages) {
                if (m.date < cutoff || m.transaction() == null) continue;
                var k = m.transaction().kind;
                if (k != FinanceSms.Kind.EXPENSE && k != FinanceSms.Kind.TRANSFER) continue;
                if (FinanceSms.cardPayment(m.body)) continue;
                candidates.add(m);
            }
        }

        candidates.sort((a, b) -> Long.compare(b.date, a.date));
        List<Ledger.Message> topCandidates = candidates.size() <= 25 ? candidates : new ArrayList<>(candidates.subList(0, 25));

        return new Prepared(
            snapshot,
            hasManual,
            Collections.unmodifiableList(activeList),
            Collections.unmodifiableList(settledList),
            Collections.unmodifiableList(visibleExcluded),
            Collections.unmodifiableList(topCandidates),
            snapshot.updatedAtMs() > 0L ? snapshot.updatedAtMs() : nowMs
        );
    }
}
