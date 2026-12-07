package app.smsworkbench;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Pure-JVM deduplication, pre-claim tracking, and double-deduction guard for commitments. */
final class DoubleDeductionResolver {
    private static final Pattern REFERENCE = Pattern.compile(
        "(?i)\\b(?:ref(?:erence)?(?:[ \\t]+(?:no\\.?|id))?|utr|rrn)[.:# \\t-]*([0-9A-Za-z]{6,22})\\b");

    private DoubleDeductionResolver() {}

    static List<Ledger.Message> deduplicateMessages(List<Ledger.Message> messages, FinanceAdjustments adjustments) {
        var out = new ArrayList<Ledger.Message>(messages.size());
        var seenFps = new HashSet<String>();
        var seenRefs = new HashSet<String>();
        var recentKeys = new HashMap<String, List<Long>>();
        for (var m : messages) {
            if (m == null) continue;
            String fp = m.fingerprint();
            if (!seenFps.add(fp)) continue;
            if (adjustments != null && adjustments.duplicates().contains(fp)) continue;
            var tx = m.transaction();
            if (tx != null && tx.amount != null && tx.kind != FinanceSms.Kind.BILL) {
                var refMatcher = REFERENCE.matcher(m.body);
                if (refMatcher.find()) {
                    String bank = BankBalances.bankFor(m);
                    String refKey = tx.kind + "|" + (bank == null ? "" : bank) + "|"
                        + refMatcher.group(1).toUpperCase(Locale.ROOT) + "|" + tx.amount.stripTrailingZeros().toPlainString();
                    if (!seenRefs.add(refKey)) continue;
                } else {
                    String merchant = DailyLedger.key(DailyLedger.vendor(m));
                    String nearKey = tx.kind + "|" + (BankBalances.bankFor(m) == null ? "" : BankBalances.bankFor(m))
                        + "|" + merchant + "|" + tx.amount.stripTrailingZeros().toPlainString();
                    var times = recentKeys.computeIfAbsent(nearKey, k -> new ArrayList<>());
                    boolean nearDup = false;
                    for (long prevMs : times) {
                        if (Math.abs(prevMs - m.date) <= 2L * 3_600_000L) {
                            nearDup = true;
                            break;
                        }
                    }
                    if (nearDup) continue;
                    times.add(m.date);
                }
            }
            out.add(m);
        }
        return out;
    }

    static Set<String> collectPreClaimedFingerprints(
            List<RolloverCalculator.DraftCommitment> drafts,
            DailyLedger daily
    ) {
        var claimed = new HashSet<String>();
        for (var d : drafts) {
            String baseId = RolloverCalculator.baseIdOf(d.id());
            String payRaw = daily.get(CommitmentEngine.KEY_COMMIT_PAY + baseId + ":" + d.instancePeriod());
            if (!payRaw.isEmpty() && payRaw.startsWith("v1|")) {
                String[] parts = payRaw.split("\\|", -1);
                if (parts.length >= 3 && !parts[2].isEmpty()) {
                    for (String fp : parts[2].split(",")) {
                        if (!fp.isEmpty()) claimed.add(fp);
                    }
                }
            }
            if (d.id().startsWith("cdue_") || d.id().startsWith("cmanbill_")) {
                String remId = d.id().startsWith("cdue_") ? d.id().substring(5) : d.id().substring(9);
                String matchFp = daily.get("billmatch:" + remId);
                if (!matchFp.isEmpty()) claimed.add(matchFp);
            }
        }
        return claimed;
    }

    static boolean hasOverlappingObligation(
            Collection<RolloverCalculator.DraftCommitment> existing,
            CommitmentModels.CommitmentCategory category,
            String merchantKey,
            long paise,
            YearMonth period
    ) {
        if (merchantKey == null || merchantKey.isEmpty()) return false;
        for (var e : existing) {
            if (!e.instancePeriod().equals(period)) continue;
            if (e.category() != category) continue;
            if (e.merchantKey().equals(merchantKey) || tokensOverlap(e.merchantKey(), merchantKey)) {
                long diff = Math.abs(e.amountPaise() - paise);
                if (paise <= 0L || e.amountPaise() <= 0L || diff * 100L <= Math.max(e.amountPaise(), paise) * 25L) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean merchantsOverlap(String merchantKey, String title, Ledger.Message m) {
        String msgKey = PayeeRule.normalizeKey(m);
        String vendorKey = DailyLedger.key(DailyLedger.vendor(m));
        String bodyLower = m.body == null ? "" : m.body.toLowerCase(Locale.ROOT);
        if (!merchantKey.isEmpty()) {
            if (merchantKey.equals(msgKey) || merchantKey.equals(vendorKey)) return true;
            if (tokensOverlap(merchantKey, msgKey) || tokensOverlap(merchantKey, vendorKey)) return true;
            if (merchantKey.length() >= 4 && bodyLower.contains(merchantKey)) return true;
        }
        String titleKey = DailyLedger.key(title == null ? "" : title);
        return !titleKey.isEmpty() && (tokensOverlap(titleKey, msgKey) || tokensOverlap(titleKey, vendorKey));
    }

    static boolean tokensOverlap(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        String[] ta = a.split("[^a-z0-9]+");
        String[] tb = b.split("[^a-z0-9]+");
        for (String wa : ta) {
            if (wa.length() < 3 || "emi".equals(wa) || "bill".equals(wa) || "loan".equals(wa) || "ltd".equals(wa)) continue;
            for (String wb : tb) {
                if (wa.equals(wb)) return true;
            }
        }
        return false;
    }
}
