package app.smsworkbench;

import java.util.Set;

/** Pure-JVM calculator for credit card liability balances without double-counting billed charges. */
final class CardLiabilityCalculator {
    private CardLiabilityCalculator() {}

    static boolean isCardHidden(CardAccounts.Id id, Set<String> hiddenKeys) {
        if (id == null || hiddenKeys == null || hiddenKeys.isEmpty()) return false;
        return hiddenKeys.contains(id.toString()) || hiddenKeys.contains(id.issuer() + "|" + id.lastFour());
    }

    static CommitmentModels.CardLiability compute(CardAccounts.Account card) {
        String cardId = card.id().issuer() + "|" + card.id().lastFour();
        String label = card.id().issuer() + " · •••• " + card.id().lastFour();

        var out = card.outstanding();
        var stmt = card.statement();
        long stmtPaise = stmt == null ? 0L : CategorySplit.paise(stmt.amount());
        long repOutPaise = out == null ? 0L : CategorySplit.paise(out.amount());

        long basePaise;
        long baseTimeMs;
        String baseDesc;
        CommitmentModels.BalanceSourceKind baseKind;

        if (out != null && (stmt == null || out.source().date >= stmt.source().date)) {
            basePaise = repOutPaise;
            baseTimeMs = out.source().date;
            baseDesc = "Reported Outstanding";
            baseKind = CommitmentModels.BalanceSourceKind.REPORTED;
        } else if (stmt != null) {
            basePaise = stmtPaise;
            baseTimeMs = stmt.source().date;
            baseDesc = CardAccounts.isBillOffer(stmt.source().body) ? "Quoted Statement" : "Statement Balance";
            baseKind = CommitmentModels.BalanceSourceKind.REPORTED;
        } else {
            basePaise = 0L;
            baseTimeMs = 0L;
            baseDesc = "Unbilled Card Charges";
            baseKind = CommitmentModels.BalanceSourceKind.ESTIMATED;
        }

        String baseFp = out != null && (stmt == null || out.source().date >= stmt.source().date)
            ? out.source().fingerprint()
            : (stmt != null ? stmt.source().fingerprint() : "");

        long postCharges = 0L;
        long postRepayments = 0L;
        long postRefunds = 0L;
        long latestEventMs = baseTimeMs;

        for (var event : card.events()) {
            var msg = event.message();
            if (msg == null || msg.transaction() == null) continue;
            if (!baseFp.isEmpty() && baseFp.equals(msg.fingerprint())) continue;
            // Transactions occurring/received at or before baseline SMS are already baked into baseline.
            if (baseTimeMs > 0L && msg.date <= baseTimeMs) continue;

            latestEventMs = Math.max(latestEventMs, msg.date);
            long absPaise = CategorySplit.paise(event.amount().abs());
            if (msg.transaction().kind == FinanceSms.Kind.TRANSFER && FinanceSms.cardPayment(msg.body)) {
                postRepayments += absPaise;
            } else if (msg.transaction().kind == FinanceSms.Kind.REFUND) {
                postRefunds += absPaise;
            } else if (msg.transaction().kind == FinanceSms.Kind.EXPENSE) {
                postCharges += absPaise;
            }
        }

        long totalPaise = Math.max(0L, basePaise + postCharges - postRepayments - postRefunds);
        CommitmentModels.BalanceSourceKind finalKind = (baseTimeMs == 0L || postCharges > 0L || postRepayments > 0L || postRefunds > 0L)
            ? CommitmentModels.BalanceSourceKind.ESTIMATED
            : baseKind;

        String reason = baseDesc + ((postCharges > 0L || postRepayments > 0L || postRefunds > 0L)
            ? " Adjusted For Subsequent Card Activity"
            : "");

        return new CommitmentModels.CardLiability(
            cardId, label, totalPaise, stmtPaise, repOutPaise,
            postCharges, postRepayments, postRefunds, finalKind, latestEventMs, reason
        );
    }
}
