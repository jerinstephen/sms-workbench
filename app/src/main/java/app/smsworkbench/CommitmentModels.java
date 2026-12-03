package app.smsworkbench;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/** Pure-Java domain models for Balance After Commitments and editable Deductions. */
final class CommitmentModels {
    private CommitmentModels() {}

    enum CommitmentCategory {
        EMI_LOAN("EMIs & Loan Payments"),
        UTILITY("Monthly Utilities"),
        SUBSCRIPTION("Subscriptions");

        final String label;

        CommitmentCategory(String label) {
            this.label = label;
        }
    }

    enum CommitmentStatus {
        ESTIMATED("Estimated"),
        CONFIRMED("Confirmed"),
        PAID("Paid"),
        SKIPPED("Skipped");

        final String label;

        CommitmentStatus(String label) {
            this.label = label;
        }
    }

    enum CommitmentRecurrence {
        MONTHLY("Monthly"),
        ONE_TIME("One-Time");

        final String label;

        CommitmentRecurrence(String label) {
            this.label = label;
        }
    }

    enum BalanceSourceKind {
        REPORTED("Reported"),
        ESTIMATED("Estimated"),
        MANUAL("Manual"),
        MISSING("Missing");

        final String label;

        BalanceSourceKind(String label) {
            this.label = label;
        }
    }

    record BankAccountBalance(
        String accountKey,
        String label,
        long amountPaise,
        BalanceSourceKind sourceKind,
        int postSnapshotMovements,
        long asOfMs,
        String sourceDetail
    ) {}

    record CardLiability(
        String cardId,
        String label,
        long totalLiabilityPaise,
        long statementPaise,
        long reportedOutstandingPaise,
        long postSnapshotChargesPaise,
        long postSnapshotRepaymentsPaise,
        long postSnapshotRefundsPaise,
        BalanceSourceKind sourceKind,
        long asOfMs,
        String reason
    ) {}

    record CommitmentRecord(
        String id,
        CommitmentCategory category,
        String title,
        String merchantKey,
        long amountPaise,
        LocalDate dueDate,
        String accountHint,
        String sourceRef,
        CommitmentRecurrence recurrence,
        CommitmentStatus status,
        List<String> linkedPaymentIds,
        long paidPaise,
        long remainingUnpaidPaise,
        boolean estimated,
        boolean cardFinanced,
        boolean overdue,
        boolean includedInTotal,
        String reason,
        List<String> uncertainMatchIds
    ) {}

    record CandidatePayment(
        String fingerprint,
        String label,
        long amountPaise,
        LocalDate date,
        String methodLabel,
        boolean cardFinanced,
        boolean transferLike,
        double confidence,
        String note
    ) {}

    record ExcludedOrPaidItem(
        String id,
        String title,
        long amountPaise,
        String categoryLabel,
        String reason,
        String paymentRef
    ) {}

    /** Internal background income estimation; never rendered on the widget or added onto bank balance. */
    record SalaryEstimate(
        boolean detected,
        int typicalDay,
        long medianMonthlyPaise,
        int matchedCredits
    ) {}

    record CommitmentsSnapshot(
        YearMonth period,
        String reservationPeriodLabel,
        boolean hasBankBalance,
        BalanceSourceKind overallBalanceKind,
        long bankBalancePaise,
        long emiLoanPaise,
        long cardOutstandingPaise,
        long utilitiesPaise,
        long subscriptionsPaise,
        long totalCommitmentsPaise,
        long availablePaise,
        boolean shortfall,
        boolean staleData,
        String warningMessage,
        long updatedAtMs,
        List<BankAccountBalance> bankAccounts,
        List<CardLiability> cards,
        List<CommitmentRecord> commitments,
        List<ExcludedOrPaidItem> excludedItems,
        Map<String, List<CandidatePayment>> uncertainMatches,
        SalaryEstimate salaryEstimate
    ) {}
}
