package app.smsworkbench;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class PeopleSplit {
    static final int MAX_PEOPLE = 16;
    static final int MAX_PAYMENTS = 250;
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final Pattern SMS_KEY = Pattern.compile("[a-f0-9]{64}");

    record Share(String name, long paise) {}
    record Repayment(String person, long paise, long date, String smsKey) {}
    record Plan(List<Share> shares, List<Repayment> repayments) {
        Plan {
            shares = Collections.unmodifiableList(new ArrayList<>(shares));
            repayments = Collections.unmodifiableList(new ArrayList<>(repayments));
        }

        boolean active() { return !shares.isEmpty(); }
        long personal() { return shares.get(0).paise(); }

        long due(Share share) {
            long remaining = share.paise();
            for (var payment : repayments) {
                if (payment.person().equals(key(share.name()))) remaining -= payment.paise();
            }
            return remaining;
        }
    }

    static final Plan REMOVED = new Plan(Collections.emptyList(), Collections.emptyList());

    static String name(String raw) {
        return SPACE.matcher(raw.trim()).replaceAll(" ");
    }

    static String key(String raw) {
        return name(raw).toLowerCase(Locale.ROOT);
    }

    static void validate(Plan plan, BigDecimal amount, long debitDate) {
        if (!plan.active() && plan.repayments().isEmpty()) return;
        if (amount == null || plan.shares().size() < 2 || plan.shares().size() > MAX_PEOPLE
                || !"Me".equals(plan.shares().get(0).name()) || plan.repayments().size() > MAX_PAYMENTS) {
            throw new IllegalArgumentException("Add yourself and at least one other person.");
        }
        long total = 0;
        var remaining = new HashMap<String, Long>();
        for (var share : plan.shares()) {
            String person = key(share.name());
            if (person.isEmpty() || share.name().length() > 64 || share.paise() < 0
                    || (share.paise() == 0 && !"me".equals(person))
                    || remaining.putIfAbsent(person, share.paise()) != null) {
                throw new IllegalArgumentException("Use distinct names and a positive share for each other person.");
            }
            total = Math.addExact(total, share.paise());
        }
        if (total != CategorySplit.paise(amount)) throw new IllegalArgumentException("Shares must match the original debit.");
        var linked = new HashSet<String>();
        for (var payment : plan.repayments()) {
            long left = remaining.getOrDefault(payment.person(), 0L);
            if (payment.paise() <= 0 || payment.paise() > left || payment.date() < debitDate || "me".equals(payment.person())
                    || payment.smsKey() != null && (!SMS_KEY.matcher(payment.smsKey()).matches() || !linked.add(payment.smsKey()))) {
                throw new IllegalArgumentException("Existing repayments must stay within each person's share.");
            }
            remaining.put(payment.person(), left - payment.paise());
        }
    }

    static long[] apportioned(long total, long[] weights) {
        BigInteger divisor = BigInteger.ZERO;
        for (long weight : weights) {
            if (weight < 0) throw new IllegalArgumentException("Shares cannot be negative.");
            divisor = divisor.add(BigInteger.valueOf(weight));
        }
        if (divisor.signum() == 0) throw new IllegalArgumentException("Enter at least one positive share.");
        long remaining = total;
        var amounts = new long[weights.length];
        var remainders = new BigInteger[weights.length];
        var order = new Integer[weights.length];
        for (int i = 0; i < weights.length; i++) {
            var part = BigInteger.valueOf(total).multiply(BigInteger.valueOf(weights[i])).divideAndRemainder(divisor);
            amounts[i] = part[0].longValueExact();
            remainders[i] = part[1];
            remaining -= amounts[i];
            order[i] = i;
        }
        Arrays.sort(order, Comparator.<Integer, BigInteger>comparing(i -> remainders[i]).reversed().thenComparingInt(i -> i));
        for (int i = 0; i < remaining; i++) amounts[order[i]]++;
        return amounts;
    }

    static Set<String> linkedCredits(Iterable<Ledger.Message> messages) {
        var result = new HashSet<String>();
        for (var message : messages) {
            if (!message.hasPeople()) continue;
            for (var payment : message.people.repayments()) {
                if (payment.smsKey() != null && !result.add(payment.smsKey())) {
                    throw new IllegalArgumentException("A repayment SMS is already linked to another split.");
                }
            }
        }
        return result;
    }

    static void validateLinks(List<Ledger.Message> messages) throws IOException {
        try {
            var linked = linkedCredits(messages);
            if (linked.isEmpty()) return;
            Map<String, Ledger.Message> credits = new HashMap<>();
            for (var message : messages) {
                if (message.transaction() != null && message.transaction().kind == FinanceSms.Kind.CREDIT) {
                    String key = CategoryReview.fingerprint(message);
                    if (linked.contains(key)) credits.put(key, message);
                }
            }
            for (var message : messages) {
                if (!message.hasPeople()) continue;
                for (var payment : message.people.repayments()) {
                    var credit = credits.get(payment.smsKey());
                    if (credit != null && (credit.date != payment.date()
                            || credit.transaction().amount.compareTo(CategorySplit.rupees(payment.paise())) != 0)) {
                        throw new IllegalArgumentException("A repayment link no longer matches the original credit.");
                    }
                }
            }
        } catch (IllegalArgumentException error) {
            throw new IOException(error.getMessage(), error);
        }
    }

    static List<Ledger.Message> suggestions(Iterable<Ledger.Message> messages, Ledger.Message debit, Share share,
            Set<String> alreadyLinked, int limit) {
        return suggestions(messages, debit.date, share.name(), CategorySplit.rupees(debit.people.due(share)), alreadyLinked, limit);
    }

    static List<Ledger.Message> suggestions(Iterable<Ledger.Message> messages, long start, String person,
            BigDecimal due, Set<String> alreadyLinked, int limit) {
        var candidates = new ArrayList<Ledger.Message>();
        if (due.signum() == 0) return candidates;
        var payer = Pattern.compile("(?iu)\\b(?:from|by)\\s+" + Pattern.quote(name(person))
            + "(?![\\p{L}\\p{N}])");
        for (var message : messages) {
            var transaction = message.transaction();
            if (message.date < start || transaction == null || transaction.kind != FinanceSms.Kind.CREDIT || message.toll
                    || transaction.amount.signum() <= 0 || transaction.amount.compareTo(due) > 0
                    || !MonthAnalytics.isUnclassifiedCredit(message)
                    || !payer.matcher(name(message.body)).find()
                    || alreadyLinked.contains(CategoryReview.fingerprint(message))) continue;
            candidates.add(message);
            if (candidates.size() == limit) break;
        }
        return candidates;
    }
}
