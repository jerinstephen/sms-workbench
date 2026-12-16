package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Detects candidate transfers without auto-applying them:
 * 1) A debit and credit of identical amount on the same account (or user's own accounts) within 24 hours.
 * 2) A debit SMS that names the user's own account or configured self IDs.
 */
final class TransferDetector {
    static final long WINDOW_MILLIS = 86_400_000L;
    static final long HOLD_MILLIS = 3L * 86_400_000L;

    private static final Pattern OWN_ACCOUNT_PHRASE = Pattern.compile(
        "(?i)\\b(?:own\\s+(?:a/c|acct|account)|self\\s+transfer|transfer(?:red)?\\s+to\\s+self|to\\s+(?:your\\s+)?self)\\b");
    private static final Pattern TO_ACCT_DIGITS = Pattern.compile(
        "(?i)\\b(?:to|into)\\s+(?:your\\s+)?(?:(?:hdfc|icici|axis|sbi|kotak)(?:\\s+bank)?\\s+)?(?:a/c|acct|account)(?:\\s*(?:no\\.?|number|ending(?:\\s+in)?))?\\s*[:#-]?\\s*[x*]*([0-9]{3,19})\\b");

    record Suggestion(
        Ledger.Message debit,
        Ledger.Message credit,
        String reason,
        long heldUntilMs
    ) {
        boolean isHeldAt(long nowMs) {
            return nowMs < heldUntilMs;
        }
    }

    private TransferDetector() {}

    static Map<String, Suggestion> activeHolds(
            Iterable<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            long nowMs
    ) {
        if (messages == null) return Collections.emptyMap();
        var list = new ArrayList<Ledger.Message>();
        for (var m : messages) list.add(m);
        var detected = detect(list, daily, adjustments, PayeeRule.fromDaily(daily), ZoneId.systemDefault());
        if (detected.isEmpty()) return Collections.emptyMap();
        var active = new LinkedHashMap<String, Suggestion>();
        for (var e : detected.entrySet()) {
            if (e.getValue().isHeldAt(nowMs)) active.put(e.getKey(), e.getValue());
        }
        return active;
    }

    static Suggestion findSuggestionFor(
            Ledger.Message message,
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> payeeRules,
            ZoneId zone
    ) {
        if (message == null || messages == null) return null;
        return lookup(message, detect(messages, daily, adjustments, payeeRules, zone == null ? ZoneId.systemDefault() : zone));
    }

    static Suggestion lookup(Ledger.Message message, Map<String, Suggestion> all) {
        String fp = message.fingerprint();
        var direct = all.get(fp);
        if (direct != null) return direct;
        for (var s : all.values()) {
            if (s.credit() != null && fp.equals(s.credit().fingerprint())) return s;
        }
        return null;
    }

    static Map<String, Suggestion> detect(
            List<Ledger.Message> messages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            Map<String, PayeeRule> payeeRules,
            ZoneId zone
    ) {
        if (messages == null || messages.isEmpty()) return Collections.emptyMap();
        var userLinkedCredits = PeopleSplit.linkedCredits(messages);
        if (adjustments != null) userLinkedCredits.addAll(adjustments.repayments());

        var ownSuffixes = collectOwnAccountSuffixes(messages);
        var creditsByAmount = new HashMap<BigDecimal, List<Ledger.Message>>();
        var debits = new ArrayList<Ledger.Message>();

        for (var m : messages) {
            if (m == null || m.type != 1 || m.toll) continue;
            var tx = m.transaction();
            if (tx == null || tx.amount == null || tx.amount.signum() <= 0) continue;
            String fp = m.fingerprint();
            if (adjustments != null && adjustments.duplicates().contains(fp)) continue;

            FlowType explicitFlow = resolveExplicitFlow(m, daily, payeeRules);
            if (explicitFlow != null) continue; // User-decided or rule-decided rows are never re-suggested.
            if (daily != null && "1".equals(daily.get("flowdismiss:" + fp))) continue;

            if (tx.kind == FinanceSms.Kind.CREDIT && !userLinkedCredits.contains(fp)) {
                creditsByAmount.computeIfAbsent(tx.amount.stripTrailingZeros(), k -> new ArrayList<>()).add(m);
            } else if (tx.kind == FinanceSms.Kind.EXPENSE && !FinanceSms.cardPayment(m.body)) {
                debits.add(m);
            }
        }

        // Order debits newest first so latest pairs take precedence when matching credits one-to-one.
        debits.sort(Comparator.comparingLong((Ledger.Message m) -> m.date).reversed());
        var usedCredits = new HashSet<String>();
        var result = new LinkedHashMap<String, Suggestion>();

        for (var debit : debits) {
            String fp = debit.fingerprint();
            long heldUntil = debit.date + HOLD_MILLIS;
            var key = debit.transaction().amount.stripTrailingZeros();
            var candidates = creditsByAmount.getOrDefault(key, Collections.emptyList());

            Ledger.Message bestCredit = null;
            int bestScore = -1;
            long bestDelta = Long.MAX_VALUE;
            String debitBank = BankBalances.bankFor(debit);
            String debitLabel = BankBalances.accountLabel(debit, daily);

            for (var credit : candidates) {
                if (usedCredits.contains(credit.fingerprint())) continue;
                long delta = Math.abs(credit.date - debit.date);
                if (delta > WINDOW_MILLIS) continue;

                String creditBank = BankBalances.bankFor(credit);
                String creditLabel = BankBalances.accountLabel(credit, daily);
                int score = 0;
                if (!debitLabel.isEmpty() && debitLabel.equals(creditLabel)) {
                    score = 3; // Exact same account within 24h
                } else if (!debitLabel.isEmpty() && !creditLabel.isEmpty()) {
                    score = 2; // Two known own bank accounts within 24h
                } else if (debitBank != null && debitBank.equals(creditBank)) {
                    score = 1; // Same bank within 24h
                }
                if (score <= 0) continue;
                if (score > bestScore || (score == bestScore && delta < bestDelta)) {
                    bestScore = score;
                    bestDelta = delta;
                    bestCredit = credit;
                }
            }

            if (bestCredit != null) {
                usedCredits.add(bestCredit.fingerprint());
                String amt = MoneyFormat.compact(debit.transaction().amount);
                LocalDate debitDay = Instant.ofEpochMilli(debit.date).atZone(zone).toLocalDate();
                LocalDate creditDay = Instant.ofEpochMilli(bestCredit.date).atZone(zone).toLocalDate();
                String timing;
                if (debitDay.equals(creditDay)) {
                    timing = bestCredit.date <= debit.date ? "earlier today" : "today";
                } else {
                    timing = "within 24 hours";
                }
                String reason = amt + " also came in " + timing;
                result.put(fp, new Suggestion(debit, bestCredit, reason, heldUntil));
                continue;
            }

            if (mentionsOwnAccount(debit, daily, ownSuffixes)) {
                result.put(fp, new Suggestion(debit, null, "Mentions your own account", heldUntil));
            }
        }
        return result;
    }

    static FlowType resolveExplicitFlow(Ledger.Message m, DailyLedger daily, Map<String, PayeeRule> payeeRules) {
        String fp = m.fingerprint();
        if (daily != null) {
            String storedFlow = daily.get("flow:" + fp);
            String storedSrc = daily.get("flowsrc:" + fp);
            if (!storedFlow.isEmpty() && FlowTypeSource.USER.name().equals(storedSrc)) {
                return FlowType.fromStored(storedFlow, null);
            }
        }
        if (Ledger.EXCLUDED.equals(m.categoryOverride)) return FlowType.EXCLUDED;
        if (payeeRules != null && !payeeRules.isEmpty()) {
            String pKey = PayeeRule.normalizeKey(m);
            if (!pKey.isEmpty() && payeeRules.containsKey(pKey)) {
                var rule = payeeRules.get(pKey);
                if (rule.flowType() != FlowType.SPEND && rule.flowType() != FlowType.NOT_ME) {
                    return rule.flowType();
                }
            }
        }
        return null;
    }

    private static boolean mentionsOwnAccount(Ledger.Message debit, DailyLedger daily, Set<String> ownSuffixes) {
        if (debit.body == null) return false;
        if (OWN_ACCOUNT_PHRASE.matcher(debit.body).find()) return true;
        String merchant = CategoryReview.merchant(debit);
        if (VendorRules.matchesSelfId(merchant, daily)) return true;
        var m = TO_ACCT_DIGITS.matcher(debit.body);
        while (m.find()) {
            String digits = m.group(1);
            String suffix = digits.substring(Math.max(0, digits.length() - 4));
            if (ownSuffixes.contains(suffix)) return true;
        }
        return false;
    }

    private static Set<String> collectOwnAccountSuffixes(List<Ledger.Message> messages) {
        var suffixes = new HashSet<String>();
        for (var h : BankBalances.history(messages, ZoneId.systemDefault())) {
            if (h.latest() != null && h.latest().account() != null && !h.latest().account().isEmpty()) {
                suffixes.add(h.latest().account());
            }
        }
        return suffixes;
    }
}
