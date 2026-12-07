package app.smsworkbench;

import app.smsworkbench.core.format.MoneyFormat;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/**
 * Pure-JVM acceptance suite covering every Balance After Commitments calculation,
 * double-deduction guard, rollover, backup/restore survival, privacy, and 30k-message performance.
 */
public final class CommitmentsWidgetCheck {
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private static void assertTrue(boolean cond, String label) {
        if (!cond) throw new AssertionError("Expected true: " + label);
    }

    private static void assertEq(Object actual, Object expected, String label) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError(label + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    public static void main(String[] args) throws Exception {
        testExampleCalculationTwentyThousand();
        testShortfallShowsNegativeBalance();
        testDuplicateSmsNeverDeductTwice();
        testPaidAndPartialPaymentUpdates();
        testCardFinancedCommitmentNotDoubleDeducted();
        testCardRepaymentsRefundsAndOwnTransfers();
        testCardDoesNotSubtractPaymentAlreadyInStatement();
        testSalaryHiddenAndNeverCountedTwice();
        testMissingBalanceAndEstimatedRecurring();
        testMonthRolloverKeepsOverdueAndGeneratesRecurringOnce();
        testManualCorrectionsSurviveBackupRestoreAndImports();
        testSnapshotCodecRoundTripAndPrivacyMasking();
        testUncertainCandidateMatchSurfacedForReview();
        testCreditCardBalanceAndLimitNeverCountedAsBankBalance();
        testThirtyThousandMessagesResponsiveness();
        System.out.println("CommitmentsWidgetCheck: ALL PASSED");
    }

    private static Ledger.Message sms(String sender, String body, LocalDate day, int hour, int minute) {
        long ms = day.atTime(hour, minute).atZone(ZONE).toInstant().toEpochMilli();
        return new Ledger.Message(sender, body, ms, 1, false, null);
    }

    private static void testExampleCalculationTwentyThousand() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        // Bank reported balance ₹50,000 + Card statement ₹15,000 + EMI ₹10,000 + Electricity ₹4,000 + Sub ₹1,000
        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00", today, 9, 0);
        var cardStmt = sms("HDFCBK", "HDFC Credit Card XX4321 statement generated: Total amount due INR 15,000.00 due on 20-Dec-26", today.minusDays(2), 10, 0);

        DailyLedger daily = DailyLedger.EMPTY;
        daily = CommitmentEngine.addManualCommitment(
            daily, CommitmentModels.CommitmentCategory.EMI_LOAN, "Home Loan EMI",
            10_000_00L, today.plusDays(5), CommitmentModels.CommitmentRecurrence.MONTHLY, "HDFC ••6897");
        daily = CommitmentEngine.addManualCommitment(
            daily, CommitmentModels.CommitmentCategory.UTILITY, "BESCOM Electricity",
            4_000_00L, today.plusDays(6), CommitmentModels.CommitmentRecurrence.MONTHLY, "HDFC ••6897");
        daily = CommitmentEngine.addManualCommitment(
            daily, CommitmentModels.CommitmentCategory.SUBSCRIPTION, "Streaming & Cloud",
            1_000_00L, today.plusDays(8), CommitmentModels.CommitmentRecurrence.MONTHLY, "HDFC ••6897");

        var snap = CommitmentEngine.compute(
            List.of(bankSms, cardStmt), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        assertTrue(snap.hasBankBalance(), "Bank balance present");
        assertEq(snap.bankBalancePaise(), 50_000_00L, "Bank balance ₹50,000");
        assertEq(snap.emiLoanPaise(), 10_000_00L, "EMI ₹10,000");
        assertEq(snap.cardOutstandingPaise(), 15_000_00L, "Credit card ₹15,000");
        assertEq(snap.utilitiesPaise(), 4_000_00L, "Utilities ₹4,000");
        assertEq(snap.subscriptionsPaise(), 1_000_00L, "Subscriptions ₹1,000");
        assertEq(snap.availablePaise(), 20_000_00L, "Example available = ₹20,000");
        assertTrue(!snap.shortfall(), "No shortfall for positive ₹20,000");
        assertEq(MoneyFormat.wholePaise(snap.availablePaise()), "₹20,000", "Indian formatting ₹20,000");
    }

    private static void testShortfallShowsNegativeBalance() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();
        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 12,000.00", today, 9, 0);
        var cardStmt = sms("HDFCBK", "HDFC Credit Card XX4321 Total Outstanding INR 15,000.00", today, 8, 0);
        DailyLedger daily = CommitmentEngine.addManualCommitment(
            DailyLedger.EMPTY, CommitmentModels.CommitmentCategory.EMI_LOAN, "Car Loan EMI",
            10_000_00L, today.plusDays(4), CommitmentModels.CommitmentRecurrence.MONTHLY, "");

        var snap = CommitmentEngine.compute(
            List.of(bankSms, cardStmt), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        assertEq(snap.availablePaise(), -13_000_00L, "Negative shortfall -₹13,000 not clamped to zero");
        assertTrue(snap.shortfall(), "Shortfall flag true");
        assertEq(MoneyFormat.wholePaise(snap.availablePaise()), "−₹13,000", "Shortfall renders negative sign");
    }

    private static void testDuplicateSmsNeverDeductTwice() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00", today, 9, 0);
        var emiBill1 = sms("HDFCBK", "EMI of INR 10,000.00 is scheduled to be deducted for HDFC Loan on 2026-12-15. Total loan balance INR 4,50,000.00", today, 9, 30);
        var emiBill2 = sms("HDFCBK", "EMI of INR 10,000.00 is scheduled to be deducted for HDFC Loan on 2026-12-15. Total loan balance INR 4,50,000.00", today, 9, 31);
        var postDebit1 = sms("HDFCBK", "Amt Sent Rs.2,000.00 From HDFCBK A/c *6897 To Cafe via UPI Ref 9988776655", today, 12, 0);
        var postDebit2 = sms("HDFCBK", "Rs.2,000.00 debited from HDFC Bank A/c **6897 to Cafe via UPI Ref 9988776655", today, 12, 1);

        var adj = new FinanceAdjustments(Set.of(emiBill2.fingerprint()), Collections.emptyMap(), Collections.emptySet(), Collections.emptyMap());
        var snap = CommitmentEngine.compute(
            List.of(bankSms, emiBill1, emiBill2, postDebit1, postDebit2),
            DailyLedger.EMPTY, adj, Collections.emptyMap(), null,
            Collections.emptySet(), today, ZONE, nowMs
        );

        assertEq(snap.bankBalancePaise(), 48_000_00L, "Duplicate post-snapshot debit deducted only once (50k - 2k)");
        assertEq(snap.emiLoanPaise(), 10_000_00L, "Loan deducts ₹10k instalment (not ₹4.5L principal, and not doubled)");
        assertEq(snap.availablePaise(), 38_000_00L, "Available reflects deduplicated balance & EMI");
    }

    private static void testPaidAndPartialPaymentUpdates() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 40,000.00", today, 9, 0);
        var bescomPaid = sms("HDFCBK", "Amt Sent Rs.3,000.00 From HDFCBK A/c *6897 To BESCOM via UPI Ref 777111222", today, 11, 0);
        var partEmiPaid = sms("HDFCBK", "Paid Rs.4,000.00 from A/c *6897 towards HDFC Home Loan Ref 777111333", today, 12, 0);

        DailyLedger daily = DailyLedger.EMPTY;
        daily = CommitmentEngine.addManualCommitment(
            daily, CommitmentModels.CommitmentCategory.UTILITY, "BESCOM",
            3_000_00L, today.plusDays(2), CommitmentModels.CommitmentRecurrence.MONTHLY, "");
        daily = CommitmentEngine.addManualCommitment(
            daily, CommitmentModels.CommitmentCategory.EMI_LOAN, "HDFC Home Loan",
            10_000_00L, today.plusDays(4), CommitmentModels.CommitmentRecurrence.MONTHLY, "");

        var snap = CommitmentEngine.compute(
            List.of(bankSms, bescomPaid, partEmiPaid), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        // Bank balance already went down 40k - 3k - 4k = 33k.
        // BESCOM paid in full -> 0 unpaid reserve. HDFC Home Loan paid 4k -> 6k remaining!
        assertEq(snap.bankBalancePaise(), 33_000_00L, "Bank balance reduced by 3k + 4k = 33k");
        assertEq(snap.utilitiesPaise(), 0L, "Paid BESCOM removes reserve once reflected in bank balance");
        assertEq(snap.emiLoanPaise(), 6_000_00L, "Partially paid EMI reserves only remaining ₹6,000");
        assertEq(snap.availablePaise(), 27_000_00L, "Available = 33k - 6k = 27k");
    }

    private static void testCardFinancedCommitmentNotDoubleDeducted() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00", today, 9, 0);
        var cardOut = sms("HDFCBK", "HDFC Credit Card XX4321 Total Outstanding INR 15,000.00 on 08-Dec-26", today.minusDays(2), 10, 0);
        var netflixOnCard = sms("HDFCBK", "Spent INR 649.00 on HDFC Credit Card XX4321 at NETFLIX on 05-Dec-26", today.minusDays(5), 14, 0);

        DailyLedger daily = CommitmentEngine.addManualCommitment(
            DailyLedger.EMPTY, CommitmentModels.CommitmentCategory.SUBSCRIPTION, "Netflix",
            649_00L, today.minusDays(5), CommitmentModels.CommitmentRecurrence.MONTHLY, "HDFC XX4321");

        var snap = CommitmentEngine.compute(
            List.of(bankSms, cardOut, netflixOnCard), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        assertEq(snap.cardOutstandingPaise(), 15_000_00L, "Card outstanding 15k (already includes prior Dec 5 Netflix charge)");
        assertEq(snap.subscriptionsPaise(), 0L, "Card-financed subscription not deducted again");
        assertEq(snap.availablePaise(), 35_000_00L, "Available = 50k - 15k = 35k (no double count)");
    }

    private static void testCardRepaymentsRefundsAndOwnTransfers() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 45,000.00", today.minusDays(5), 9, 0);
        var stmt = sms("HDFCBK", "HDFC Credit Card XX4321 statement generated: Bill amount INR 15,000.00 due 20-Dec-26", today.minusDays(4), 10, 0);
        var cardRepay = sms("HDFCBK", "Payment of INR 5,000.00 received towards your HDFC Credit Card XX4321 Ref 444555666", today.minusDays(2), 11, 0);
        var cardRefund = sms("HDFCBK", "Refund of INR 1,000.00 credited to HDFC Credit Card XX4321 Ref 444555777", today.minusDays(1), 12, 0);
        var newCharge = sms("HDFCBK", "Spent INR 2,000.00 on HDFC Credit Card XX4321 at Amazon on 10-Dec-26 Ref 444555888", today, 10, 0);
        var ownXferDebit = sms("HDFCBK", "Amt Sent Rs.8,000.00 From HDFCBK A/c *6897 To Self via UPI Ref 444555999", today.minusDays(6), 13, 0);

        DailyLedger daily = DailyLedger.EMPTY
            .with("flow:" + ownXferDebit.fingerprint(), FlowType.TRANSFER.name())
            .with("flowsrc:" + ownXferDebit.fingerprint(), FlowTypeSource.USER.name());

        var snap = CommitmentEngine.compute(
            List.of(bankSms, stmt, cardRepay, cardRefund, newCharge, ownXferDebit),
            daily, FinanceAdjustments.EMPTY, Collections.emptyMap(), null,
            Collections.emptySet(), today, ZONE, nowMs
        );

        // Card: 15,000 - 5,000 (repayment) - 1,000 (refund) + 2,000 (new spend) = ₹11,000
        assertEq(snap.cardOutstandingPaise(), 11_000_00L, "Card liability reflects repayment, refund, and post-statement charge");
        assertEq(snap.bankBalancePaise(), 45_000_00L, "Own transfer before balance obs ignored; bank balance untouched");
        assertTrue(snap.excludedItems().stream().anyMatch(e -> e.reason().contains("Transfer")), "Own transfer surfaced in excluded list");
    }

    private static void testCardDoesNotSubtractPaymentAlreadyInStatement() {
        var today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();
        var bank = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00", today, 9, 0);
        var payment = sms("HDFCBK", "Payment of INR 5,000.00 received towards your HDFC Credit Card XX4321 Ref 444555666", today.minusDays(2), 10, 0);
        var statement = sms("HDFCBK", "HDFC Credit Card XX4321 statement generated: Bill amount INR 15,000.00 due 20-Dec-26", today.minusDays(1), 10, 0);

        var snapshot = CommitmentEngine.compute(List.of(bank, payment, statement), DailyLedger.EMPTY,
            FinanceAdjustments.EMPTY, Map.of(), null, Set.of(), today, ZONE, nowMs);
        var widget = WidgetStateRepository.buildCommitmentsState(snapshot, false, false);

        assertEq(widget.cardOutstandingPaise(), 15_000_00L, "Repayment already reflected in the card statement");
        assertEq(widget.availablePaise(), 35_000_00L, "Widget subtracts the full outstanding statement balance");
    }

    private static void testSalaryHiddenAndNeverCountedTwice() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var octCredit = sms("HDFCBK", "INR 80,000.00 credited to A/c XX6897 via NEFT ACME CORP", today.minusMonths(2).withDayOfMonth(1), 10, 0);
        var novCredit = sms("HDFCBK", "INR 80,000.00 credited to A/c XX6897 via NEFT ACME CORP", today.minusMonths(1).withDayOfMonth(1), 10, 0);
        var decSalary = sms("HDFCBK", "INR 80,000.00 credited to A/c XX6897 via NEFT ACME CORP. Avl Bal INR 85,000.00", today.withDayOfMonth(1), 10, 0);
        var nonSalaryCredit = sms("HDFCBK", "INR 25,000.00 credited to A/c XX6897 from Rahul Ref 11223344", today.minusDays(3), 15, 0);

        DailyLedger daily = SalaryDetector.setSalaryOverride(DailyLedger.EMPTY, decSalary, true);
        var snap = CommitmentEngine.compute(
            List.of(octCredit, novCredit, decSalary, nonSalaryCredit), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        assertTrue(snap.salaryEstimate().detected(), "Salary detected in background");
        assertEq(snap.salaryEstimate().typicalDay(), 1, "Typical salary day = 1");
        assertEq(snap.salaryEstimate().medianMonthlyPaise(), 80_000_00L, "Median monthly salary ₹80,000");
        assertTrue(!SalaryDetector.isClassifiedSalary(nonSalaryCredit, daily, snap.salaryEstimate()),
            "Ordinary peer credit not classified as salary");
        // Bank balance = 85k reported on Dec 1 + 25k peer credit on Dec 7 = 110k (received salary NOT added twice; future salary NOT added!)
        assertEq(snap.bankBalancePaise(), 110_000_00L, "Bank balance does not double-add already-credited salary");
        assertEq(snap.availablePaise(), 110_000_00L, "Future salary not added onto available balance");

        var widgetState = WidgetStateRepository.buildCommitmentsState(snap, false, false);
        assertEq(widgetState.availablePaise(), 110_000_00L, "Widget available matches snapshot without salary addition");
    }

    private static void testMissingBalanceAndEstimatedRecurring() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var octNet = sms("HDFCBK", "Amt Sent Rs.999.00 From HDFCBK A/c *6897 To ACT Fibernet via UPI Ref 500001", today.minusMonths(2).withDayOfMonth(15), 11, 0);
        var novNet = sms("HDFCBK", "Amt Sent Rs.999.00 From HDFCBK A/c *6897 To ACT Fibernet via UPI Ref 500002", today.minusMonths(1).withDayOfMonth(15), 11, 0);

        var snap = CommitmentEngine.compute(
            List.of(octNet, novNet), DailyLedger.EMPTY, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        assertTrue(!snap.hasBankBalance(), "Missing bank balance does not silently become zero");
        assertEq(snap.overallBalanceKind(), CommitmentModels.BalanceSourceKind.MISSING, "Source kind MISSING");
        assertEq(snap.utilitiesPaise(), 999_00L, "Detected recurring utility estimated for Dec");
        assertTrue(snap.commitments().stream().anyMatch(c -> c.estimated() && c.category() == CommitmentModels.CommitmentCategory.UTILITY),
            "Recurring ACT Fibernet marked ESTIMATED");
    }

    private static void testMonthRolloverKeepsOverdueAndGeneratesRecurringOnce() {
        LocalDate nov = LocalDate.of(2026, 11, 15);
        LocalDate dec = LocalDate.of(2026, 12, 5);
        long nowMs = dec.atTime(10, 0).atZone(ZONE).toInstant().toEpochMilli();

        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00", dec, 9, 0);
        DailyLedger daily = CommitmentEngine.addManualCommitment(
            DailyLedger.EMPTY, CommitmentModels.CommitmentCategory.EMI_LOAN, "Bike EMI",
            5_000_00L, nov, CommitmentModels.CommitmentRecurrence.MONTHLY, "");
        daily = CommitmentEngine.addManualCommitment(
            daily, CommitmentModels.CommitmentCategory.SUBSCRIPTION, "Future Annual Plan",
            2_000_00L, dec.plusMonths(1).withDayOfMonth(10), CommitmentModels.CommitmentRecurrence.ONE_TIME, "");

        var snap = CommitmentEngine.compute(
            List.of(bankSms), daily, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, Collections.emptySet(), dec, ZONE, nowMs
        );

        // Dec Bike EMI (5,000) + Overdue Nov Bike EMI (5,000) = 10,000 (future Jan annual plan excluded)
        long bikeCount = snap.commitments().stream().filter(c -> c.title().startsWith("Bike EMI")).count();
        assertEq(bikeCount, 2L, "One Dec instance + one overdue Nov instance generated once");
        assertTrue(snap.commitments().stream().anyMatch(c -> c.overdue() && c.includedInTotal()), "Overdue carried forward");
        assertEq(snap.subscriptionsPaise(), 0L, "Future-month one-time item not deducted in Dec");
        assertEq(snap.emiLoanPaise(), 10_000_00L, "Current + overdue EMI total ₹10,000");
    }

    private static void testManualCorrectionsSurviveBackupRestoreAndImports() throws Exception {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var octSpot = sms("HDFCBK", "Amt Sent Rs.119.00 From HDFCBK A/c *6897 To Spotify via UPI Ref 600001", today.minusMonths(2).withDayOfMonth(12), 11, 0);
        var novSpot = sms("HDFCBK", "Amt Sent Rs.119.00 From HDFCBK A/c *6897 To Spotify via UPI Ref 600002", today.minusMonths(1).withDayOfMonth(12), 11, 0);
        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 30,000.00", today, 9, 0);

        DailyLedger daily = CommitmentEngine.addManualCommitment(
            DailyLedger.EMPTY, CommitmentModels.CommitmentCategory.UTILITY, "Water Tax",
            600_00L, today.plusDays(3), CommitmentModels.CommitmentRecurrence.MONTHLY, "");

        var initialSnap = CommitmentEngine.compute(
            List.of(octSpot, novSpot, bankSms), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );
        var spotifyRec = initialSnap.commitments().stream()
            .filter(c -> c.category() == CommitmentModels.CommitmentCategory.SUBSCRIPTION)
            .findFirst().orElseThrow();

        // User edits Spotify estimate from ₹119 -> ₹179
        daily = CommitmentEngine.saveManualOrUpdated(
            daily, spotifyRec.id(), CommitmentModels.CommitmentCategory.SUBSCRIPTION,
            "Spotify Family", 179_00L, spotifyRec.dueDate(),
            CommitmentModels.CommitmentRecurrence.MONTHLY, "", spotifyRec.sourceRef());

        // Round-trip via WorkbenchData backup/restore + Play filter + future SMS import merge
        var msgs = List.of(octSpot, novSpot, bankSms);
        var exported = new WorkbenchData(new Archive.State(msgs, Collections.emptySet()), Collections.emptyList(), daily);
        byte[] encodedBackup = exported.encode();
        WorkbenchData decoded = WorkbenchData.decode(encodedBackup);

        var newSms = sms("HDFCBK", "Amt Sent Rs.50.00 From HDFCBK A/c *6897 To Tea Stall via UPI Ref 600003", today, 16, 0);
        var mergedInbox = Archive.merge(decoded.inbox().messages(), List.of(newSms), Collections.emptySet());
        DailyLedger postPlayRestoreDaily = decoded.daily().withMessageDetailsFor(mergedInbox);

        var afterRestoreSnap = CommitmentEngine.compute(
            mergedInbox, postPlayRestoreDaily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        assertEq(afterRestoreSnap.subscriptionsPaise(), 179_00L, "Edited recurring subscription amount survived backup, restore, and new SMS import");
        assertEq(afterRestoreSnap.utilitiesPaise(), 600_00L, "Manual Water Tax commitment survived Play restore");
    }

    private static void testSnapshotCodecRoundTripAndPrivacyMasking() throws Exception {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();
        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00", today, 9, 0);
        DailyLedger daily = CommitmentEngine.addManualCommitment(
            DailyLedger.EMPTY, CommitmentModels.CommitmentCategory.EMI_LOAN, "Loan",
            10_000_00L, today.plusDays(2), CommitmentModels.CommitmentRecurrence.MONTHLY, "");
        var snap = CommitmentEngine.compute(
            List.of(bankSms), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        byte[] encoded = CommitmentsSnapshotCodec.encode(
            new CommitmentsSnapshotCodec.PersistedEnvelope(12L, 4L, "sig", snap));
        var decoded = CommitmentsSnapshotCodec.decode(encoded);
        assertEq(decoded.dataRevision(), 12L, "Codec dataRevision");
        assertEq(decoded.snapshot().availablePaise(), 40_000_00L, "Codec round-trip available paise");
        assertEq(decoded.snapshot().commitments().size(), 1, "Codec round-trip commitments size");

        var hiddenWidget = WidgetStateRepository.buildCommitmentsState(snap, false, true);
        assertTrue(hiddenWidget.hidden(), "Widget honors privacy/PIN hideAmounts");
        assertEq(WidgetStateRepository.formatMoney(hiddenWidget.availablePaise(), hiddenWidget.hidden()),
            WidgetStateRepository.MASKED, "Hidden widget returns masked string");
    }

    private static void testUncertainCandidateMatchSurfacedForReview() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 30,000.00", today.minusDays(2), 9, 0);
        var ambiguousDebit = sms("HDFCBK", "Amt Sent Rs.1,199.00 From HDFCBK A/c *6897 To Bharti Telecom via UPI Ref 888999000", today, 14, 0);
        DailyLedger daily = CommitmentEngine.addManualCommitment(
            DailyLedger.EMPTY, CommitmentModels.CommitmentCategory.UTILITY, "Airtel Broadband",
            1_199_00L, today.plusDays(4), CommitmentModels.CommitmentRecurrence.MONTHLY, "");

        var snap = CommitmentEngine.compute(
            List.of(bankSms, ambiguousDebit), daily, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );

        assertTrue(!snap.uncertainMatches().isEmpty(), "Exact-amount different-merchant debit surfaced as uncertain candidate");
        assertEq(snap.utilitiesPaise(), 1_199_00L, "Uncertain candidate does not silently auto-settle unpaid reserve");
    }

    private static void testCreditCardBalanceAndLimitNeverCountedAsBankBalance() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();

        var bankSms = sms("HDFCBK", "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00", today.minusDays(1), 9, 0);
        var debitCardSms = sms("HDFCBK", "Rs. 500.00 spent on Debit Card XX5555 linked to A/c XX6897. Avl Bal INR 49,500.00", today, 8, 0);
        var cardAcSms = sms("HDFCBK", "INR 1,200.00 spent on HDFC Card A/c XX4321 at Store. Avl Bal INR 1,45,000.00", today, 10, 0);
        var ccAcSms = sms("AXISBK", "Statement for CC Account XX8888 generated. Total Amount Due INR 8,000.00. Avl Bal INR 92,000.00", today, 11, 0);
        var dotBalCard = sms("ICICIB", "Rs. 750.00 spent on ICICI Card XX7777 at Mart. Avl.Bal:Rs.88,250.00", today, 12, 0);
        var maskedCard = sms("KOTAKB", "Rs. 600.00 spent on Kotak Card 43xx xxxx 9999 at Cafe. Avl Bal INR 75,000.00", today, 13, 0);
        var noSuffixCard = sms("SBIINB", "Payment of Rs. 2,000.00 received on your SBI Card. Avl Bal INR 65,000.00", today, 14, 0);

        var snap = CommitmentEngine.compute(
            List.of(bankSms, debitCardSms, cardAcSms, ccAcSms, dotBalCard, maskedCard, noSuffixCard),
            DailyLedger.EMPTY, FinanceAdjustments.EMPTY, Collections.emptyMap(),
            null, Collections.emptySet(), today, ZONE, nowMs
        );

        assertEq(snap.bankAccounts().size(), 1, "Only real bank savings A/c XX6897 included");
        assertEq(snap.bankBalancePaise(), 49_500_00L, "Debit Card update reflected in A/c XX6897; CC balances excluded");
        assertEq(snap.cardOutstandingPaise(), 10_550_00L, "Axis CC statement + unbilled card charges summed accurately");
        assertEq(snap.availablePaise(), 38_950_00L, "Balance After Commitments = 49,500 bank - 10,550 cards");
    }

    private static void testThirtyThousandMessagesResponsiveness() {
        LocalDate today = LocalDate.of(2026, 12, 10);
        long nowMs = today.atTime(18, 0).atZone(ZONE).toInstant().toEpochMilli();
        var messages = new ArrayList<Ledger.Message>(30_000);
        long baseMs = today.minusDays(365).atTime(9, 0).atZone(ZONE).toInstant().toEpochMilli();
        for (int i = 0; i < 30_000; i++) {
            long ts = baseMs + (i * 1_050_000L);
            String body;
            if (i == 29_990) {
                body = "HDFC Bank A/c XX6897: Avl bal is INR 50,000.00";
            } else if (i % 500 == 0) {
                body = "HDFC Credit Card XX4321 Total Outstanding INR 15,000.00";
            } else if (i % 3 == 0) {
                body = "Amt Sent Rs.250.00 From HDFCBK A/c *6897 To Swiggy via UPI Ref " + (100_000_000L + i);
            } else {
                body = "Reminder: Delivery update #" + i + " arriving soon.";
            }
            messages.add(new Ledger.Message("HDFCBK", body, ts, 1, false, null));
        }

        long t0 = System.nanoTime();
        var snap = CommitmentEngine.compute(
            messages, DailyLedger.EMPTY, FinanceAdjustments.EMPTY,
            Collections.emptyMap(), null, Collections.emptySet(),
            today, ZONE, nowMs
        );
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(snap.hasBankBalance(), "30k inbox computed bank balance");
        assertTrue(elapsedMs < 8_000L, "30k computation completed in " + elapsedMs + " ms (threshold < 8000 ms)");
        System.out.println("30k-message CommitmentEngine benchmark: " + elapsedMs + " ms");
    }
}
