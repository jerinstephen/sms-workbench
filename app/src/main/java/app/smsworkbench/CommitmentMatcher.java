package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Pure-JVM matcher reconciling commitment drafts against observed SMS/card transactions. */
final class CommitmentMatcher {
    private static final DateTimeFormatter PERIOD_LABEL = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH);

    record ReconcileResult(
            CommitmentModels.CommitmentRecord record,
            List<CommitmentModels.CandidatePayment> uncertain
    ) {}

    private CommitmentMatcher() {}

    static ReconcileResult reconcile(
            RolloverCalculator.DraftCommitment draft,
            SpendingLedger spending,
            Map<String, SpendingLedger.ResolvedRow> rowByFp,
            DailyLedger daily,
            YearMonth period,
            ZoneId zone,
            Set<String> preClaimed,
            Set<String> usedAutoMatches
    ) {
        String id = draft.id();
        String baseId = RolloverCalculator.baseIdOf(id);
        YearMonth targetPeriod = draft.instancePeriod();
        boolean skipped = "1".equals(daily.get(CommitmentEngine.KEY_COMMIT_SKIP + baseId + ":" + targetPeriod));

        String ovRaw = daily.get(CommitmentEngine.KEY_COMMIT_OV + baseId + ":" + targetPeriod);
        CommitmentModels.CommitmentStatus explicitStatus = null;
        if (ovRaw.startsWith("v1|")) {
            String[] p = ovRaw.split("\\|", -1);
            if (p.length >= 2 && !p[1].isEmpty()) {
                try {
                    explicitStatus = CommitmentModels.CommitmentStatus.valueOf(p[1]);
                } catch (IllegalArgumentException ignored) {
                    /* Preserve existing fallback for malformed optional status. */
                }
            }
        }
        if (explicitStatus == CommitmentModels.CommitmentStatus.SKIPPED) skipped = true;

        if (skipped) {
            var rec = new CommitmentModels.CommitmentRecord(
                id, draft.category(), draft.title(), draft.merchantKey(),
                draft.amountPaise(), draft.dueDate(), draft.accountHint(), draft.sourceRef(),
                draft.recurrence(), CommitmentModels.CommitmentStatus.SKIPPED,
                Collections.emptyList(), 0L, 0L, draft.estimated(), false, draft.overdue(),
                false, "Skipped For " + PERIOD_LABEL.format(targetPeriod), Collections.emptyList()
            );
            return new ReconcileResult(rec, Collections.emptyList());
        }

        // Gather explicit linked payments from commitpay, billmatch, emipaid, paid:<id>.
        var linkedFps = new LinkedHashSet<String>();
        long manualPaidOverridePaise = 0L;
        String commitPayRaw = daily.get(CommitmentEngine.KEY_COMMIT_PAY + baseId + ":" + targetPeriod);
        if (commitPayRaw.startsWith("v1|")) {
            String[] p = commitPayRaw.split("\\|", -1);
            if (p.length >= 3) {
                try {
                    manualPaidOverridePaise = Math.max(0L, Long.parseLong(p[1]));
                } catch (NumberFormatException ignored) {
                    /* Preserve existing fallback for malformed optional amount. */
                }
                if (!p[2].isEmpty()) {
                    for (String fp : p[2].split(",")) if (!fp.isEmpty()) linkedFps.add(fp);
                }
            }
        }
        if (id.startsWith("cdue_") || id.startsWith("cmanbill_")) {
            String remId = id.startsWith("cdue_") ? id.substring(5) : id.substring(9);
            String billMatch = daily.get("billmatch:" + remId);
            if (!billMatch.isEmpty()) linkedFps.add(billMatch);
            if (daily.on("paid", remId) && explicitStatus == null) {
                explicitStatus = CommitmentModels.CommitmentStatus.PAID;
            }
        }
        if (baseId.startsWith("cemi_")) {
            String uuid = baseId.substring(5);
            if (!daily.get("emipaid:" + uuid + ":" + targetPeriod).isEmpty() && explicitStatus == null) {
                explicitStatus = CommitmentModels.CommitmentStatus.PAID;
            }
        }

        long linkedBankPaidPaise = 0L;
        boolean cardFinanced = false;
        for (String fp : linkedFps) {
            var r = rowByFp.get(fp);
            if (r == null || r.message().transaction() == null) continue;
            long amt = CategorySplit.paise(r.message().transaction().amount);
            if (r.creditCard()) cardFinanced = true;
            linkedBankPaidPaise += amt;
        }

        var uncertain = new ArrayList<CommitmentModels.CandidatePayment>();
        if (linkedFps.isEmpty() && explicitStatus != CommitmentModels.CommitmentStatus.PAID && spending != null) {
            LocalDate monthStart = targetPeriod.atDay(1);
            LocalDate windowStart = draft.dueDate() != null && draft.dueDate().minusDays(10).isBefore(monthStart)
                ? draft.dueDate().minusDays(10)
                : monthStart;
            LocalDate windowEnd = targetPeriod.atEndOfMonth().plusDays(3);

            SpendingLedger.ResolvedRow bestExact = null;
            SpendingLedger.ResolvedRow bestPartial = null;

            for (var r : spending.allRows()) {
                var m = r.message();
                var tx = m.transaction();
                if (tx == null || tx.amount == null) continue;
                if (tx.kind != FinanceSms.Kind.EXPENSE && tx.kind != FinanceSms.Kind.TRANSFER) continue;
                if (FinanceSms.cardPayment(m.body)) continue;
                if (r.flowType() == FlowType.NOT_ME || r.flowType() == FlowType.EXCLUDED) continue;
                if (r.flowType() == FlowType.TRANSFER && draft.category() != CommitmentModels.CommitmentCategory.EMI_LOAN) {
                    if (!RolloverCalculator.isLoanOrEmiText(m.body)) continue;
                }

                String fp = m.fingerprint();
                if (preClaimed.contains(fp) || usedAutoMatches.contains(fp)) continue;
                if ("1".equals(daily.get(CommitmentEngine.KEY_COMMIT_REJ + baseId + ":" + fp))) continue;

                LocalDate txDay = Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate();
                if (txDay.isBefore(windowStart) || txDay.isAfter(windowEnd)) continue;

                long txPaise = CategorySplit.paise(tx.amount);
                boolean merchantMatch = DoubleDeductionResolver.merchantsOverlap(draft.merchantKey(), draft.title(), m);
                boolean amountMatch = Math.abs(txPaise - draft.amountPaise()) <= 100L; // Within ₹1 rounding.

                if (merchantMatch && amountMatch) {
                    if (bestExact == null || m.date > bestExact.message().date) bestExact = r;
                } else if (merchantMatch && txPaise > 0L && txPaise < draft.amountPaise()
                        && (r.flowType() == FlowType.SPEND || RolloverCalculator.isLoanOrEmiText(m.body))) {
                    if (bestPartial == null || m.date > bestPartial.message().date) bestPartial = r;
                } else if (amountMatch || (merchantMatch && Math.abs(txPaise - draft.amountPaise()) * 100L <= draft.amountPaise() * 50L)) {
                    double conf = merchantMatch ? 0.65 : 0.45;
                    String mName = DailyLedger.vendor(m);
                    uncertain.add(new CommitmentModels.CandidatePayment(
                        fp, mName.isEmpty() ? m.sender : mName, txPaise, txDay,
                        r.creditCard() ? "Credit Card" : (r.methodName().isEmpty() ? "Bank/UPI" : r.methodName()),
                        r.creditCard(), r.flowType() == FlowType.TRANSFER, conf,
                        merchantMatch ? "Similar Merchant, Different Amount" : "Same Amount, Unconfirmed Payee"
                    ));
                }
            }

            if (bestExact != null) {
                linkedFps.add(bestExact.message().fingerprint());
                usedAutoMatches.add(bestExact.message().fingerprint());
                long amt = CategorySplit.paise(bestExact.message().transaction().amount);
                linkedBankPaidPaise += amt;
                if (bestExact.creditCard()) cardFinanced = true;
            } else if (bestPartial != null && draft.explicitDefinition()) {
                linkedFps.add(bestPartial.message().fingerprint());
                usedAutoMatches.add(bestPartial.message().fingerprint());
                long amt = CategorySplit.paise(bestPartial.message().transaction().amount);
                linkedBankPaidPaise += amt;
                if (bestPartial.creditCard()) cardFinanced = true;
            }
        }

        long paidPaise = Math.max(linkedBankPaidPaise, manualPaidOverridePaise);
        CommitmentModels.CommitmentStatus finalStatus;
        long remainingUnpaid;
        boolean included;
        String reason;

        if (explicitStatus == CommitmentModels.CommitmentStatus.PAID) {
            paidPaise = Math.max(paidPaise, draft.amountPaise());
            remainingUnpaid = 0L;
            finalStatus = CommitmentModels.CommitmentStatus.PAID;
            included = false;
            reason = linkedFps.isEmpty()
                ? "Marked Paid Manually"
                : (cardFinanced ? "Paid By Credit Card (Included In Card Outstanding)" : "Paid · Reflected In Bank Balance");
        } else if (cardFinanced && paidPaise >= draft.amountPaise()) {
            remainingUnpaid = 0L;
            finalStatus = CommitmentModels.CommitmentStatus.PAID;
            included = false;
            reason = "Charged To Credit Card (Included In Card Outstanding)";
        } else if (paidPaise >= draft.amountPaise() && draft.amountPaise() > 0L) {
            remainingUnpaid = 0L;
            finalStatus = CommitmentModels.CommitmentStatus.PAID;
            included = false;
            reason = "Paid · Matched SMS Payment (Reflected In Balance)";
        } else if (paidPaise > 0L && paidPaise < draft.amountPaise()) {
            remainingUnpaid = Math.max(0L, draft.amountPaise() - paidPaise);
            finalStatus = draft.estimated() ? CommitmentModels.CommitmentStatus.ESTIMATED : CommitmentModels.CommitmentStatus.CONFIRMED;
            included = true;
            reason = "Partially Paid (" + MoneyFormat.wholePaise(paidPaise) + " Paid; " + MoneyFormat.wholePaise(remainingUnpaid) + " Remaining)";
        } else {
            remainingUnpaid = draft.amountPaise();
            finalStatus = explicitStatus != null ? explicitStatus
                : (draft.estimated() ? CommitmentModels.CommitmentStatus.ESTIMATED : CommitmentModels.CommitmentStatus.CONFIRMED);
            included = remainingUnpaid > 0L;
            reason = draft.overdue()
                ? "Overdue Unpaid Reserve"
                : (finalStatus == CommitmentModels.CommitmentStatus.ESTIMATED
                    ? "Estimated Recurring Charge"
                    : "Unpaid Reserve For " + PERIOD_LABEL.format(period));
        }

        var uncertainIds = new ArrayList<String>(uncertain.size());
        for (var u : uncertain) uncertainIds.add(u.fingerprint());

        var record = new CommitmentModels.CommitmentRecord(
            id, draft.category(), draft.title(), draft.merchantKey(),
            draft.amountPaise(), draft.dueDate(), draft.accountHint(), draft.sourceRef(),
            draft.recurrence(), finalStatus, new ArrayList<>(linkedFps),
            paidPaise, remainingUnpaid, draft.estimated(), cardFinanced,
            draft.overdue(), included, reason, Collections.unmodifiableList(uncertainIds)
        );
        return new ReconcileResult(record, uncertain);
    }
}
