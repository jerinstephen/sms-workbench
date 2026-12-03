package app.smsworkbench;

import java.util.*;

final class ReviewBatch {
    final List<Ledger.Message> pending = new ArrayList<>();
    private final Map<String,Map<String,Integer>> corrections = new HashMap<>();

    ReviewBatch(List<Ledger.Message> rows, DailyLedger data, FinanceAdjustments adjusted) {
        var seen = new HashSet<String>();
        var payeeRules = PayeeRule.fromDaily(data);
        for (var row : rows) {
            if (ManualCash.isManual(row)) continue;
            if (data != null && !data.countsAsSpend(row, payeeRules)) continue;
            var payee = row.payee();
            if (payee.kind() == VendorExtractor.Kind.CARD_PAYMENT) continue;
            String vendor = payee.name().isEmpty() ? merchant(row) : DailyLedger.key(payee.name());
            String saved = data.category(row);
            if (!saved.isEmpty()) { record(vendor,saved); continue; }
            if (!CategoryReview.eligible(row) || row.hasPeople() || FinanceSms.cardPayment(row.body)) continue;
            var ruleMatch = VendorRules.match(payee.name(), data);
            if (ruleMatch != null && (ruleMatch.outcome() == VendorRules.Outcome.CARD_PAYMENT
                    || ruleMatch.outcome() == VendorRules.Outcome.EXCLUDE_NON_SPENDING)) continue;
            var net = adjusted.expense(row);
            if (net == null || net.signum() <= 0) continue;
            var alloc = data.allocations(adjusted, row);
            if (alloc.isEmpty()) continue;
            String since = data.get("merchantdate:"+vendor);
            if (!since.isEmpty() && row.date >= data.number(since) && !data.get("merchant:"+vendor).isEmpty()) continue;
            String dedupKey = CategorySplit.paise(net) + "|" + (row.date / 60_000L) + "|" + vendor;
            if (!seen.add(dedupKey)) continue;
            pending.add(row);
        }
    }

    record Group(String key, String title, String methodLabel, List<Ledger.Message> items,
                 long totalPaise, long mostCommonPaise, long minDate, long maxDate,
                 Ledger.Message latest, String suggestedCategory, String suggestionReason,
                 boolean merchantUnknown, boolean noNameGroup, boolean personLike) {}

    List<Group> groups(DailyLedger data, FinanceAdjustments adjusted) {
        var byKey = new LinkedHashMap<String, List<Ledger.Message>>();
        for (var row : pending) {
            var payee = row.payee();
            String key;
            if (payee.kind() == VendorExtractor.Kind.ACCOUNT_ONLY
                    || payee.kind() == VendorExtractor.Kind.UNKNOWN
                    || payee.name().isEmpty()) {
                String bankKey = SenderHeader.normalize(row.sender);
                key = "bank:" + (bankKey.isEmpty() ? "BANK" : bankKey);
            } else {
                key = "p:" + DailyLedger.key(payee.name());
            }
            byKey.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }
        var out = new ArrayList<Group>(byKey.size());
        for (var entry : byKey.entrySet()) {
            var items = entry.getValue();
            var latest = items.get(0);
            long total = 0L, minDate = Long.MAX_VALUE, maxDate = Long.MIN_VALUE;
            var freq = new HashMap<Long, Integer>();
            for (var m : items) {
                if (m.date > latest.date) latest = m;
                if (m.date < minDate) minDate = m.date;
                if (m.date > maxDate) maxDate = m.date;
                long p = CategorySplit.paise(Ledger.total(data.allocations(adjusted, m)));
                total += p;
                freq.merge(p, 1, Integer::sum);
            }
            long common = 0L;
            int best = 0;
            for (var f : freq.entrySet()) {
                if (f.getValue() > best) { best = f.getValue(); common = f.getKey(); }
            }
            boolean noName = entry.getKey().startsWith("bank:");
            var latestPayee = latest.payee();
            String title = noName ? SenderHeader.bankLabel(latest.sender) + " · No Name in SMS"
                : (!latestPayee.name().isEmpty() ? latestPayee.name() : DailyLedger.vendor(latest));
            String methodLabel = adjusted.method(latest).label;
            var ruleMatch = noName ? null : VendorRules.match(title, data);
            boolean personLike = !noName && ruleMatch == null && AutoCategorizer.isLikelyPersonName(title);
            String suggested;
            String reason;
            if (personLike) {
                suggested = "";
                reason = "Person";
            } else if (ruleMatch != null && ruleMatch.outcome() == VendorRules.Outcome.CATEGORY) {
                suggested = ruleMatch.category();
                reason = ruleMatch.reason();
            } else if (noName) {
                suggested = "Other";
                reason = "No Name in SMS";
            } else {
                var fallback = suggest(latest);
                suggested = fallback.category();
                reason = fallback.reason();
            }
            out.add(new Group(entry.getKey(), title, methodLabel, items, total, common, minDate, maxDate,
                latest, suggested, reason, noName, noName, personLike));
        }
        out.sort((a, b) -> {
            int lastCmp = Boolean.compare(a.noNameGroup(), b.noNameGroup());
            if (lastCmp != 0) return lastCmp;
            int cmp = Integer.compare(b.items().size(), a.items().size());
            return cmp != 0 ? cmp : Long.compare(b.totalPaise(), a.totalPaise());
        });
        return out;
    }

    static Map<String, Integer> categoryUsage(List<Ledger.Message> rows, DailyLedger data, FinanceAdjustments adjusted) {
        var counts = new LinkedHashMap<String, Integer>();
        for (String cat : data.categories()) counts.put(cat, 0);
        for (var m : rows) {
            for (String cat : data.allocations(adjusted, m).keySet()) {
                if (!"Other".equals(cat) && !"Payments".equals(cat)) counts.merge(cat, 1, Integer::sum);
            }
        }
        return counts;
    }

    static java.math.BigDecimal uncategorizedTotal(List<Ledger.Message> pending, DailyLedger data, FinanceAdjustments adjusted) {
        var total = java.math.BigDecimal.ZERO;
        for (var item : pending) total = total.add(Ledger.total(data.allocations(adjusted, item)));
        return total;
    }

    static String merchant(Ledger.Message row) { return DailyLedger.key(CategoryReview.merchant(row)); }

    boolean record(String merchant,String category) {
        return !merchant.isEmpty() && corrections.computeIfAbsent(merchant,k -> new TreeMap<>())
            .merge(category,1,Integer::sum) == 2;
    }

    record Suggestion(String category,String reason) {}
    Suggestion suggest(Ledger.Message row) {
        var prior = corrections.get(merchant(row));
        if (prior != null && prior.size() == 1)
            return new Suggestion(prior.keySet().iterator().next(),"You chose this category for this merchant before.");
        String hint = CategoryReview.hint(row.body);
        var keywords = Map.of("food","Food","dining","Food","taxi","Transport","rent","Housing",
            "tuition","Education","medical","Health","retail","Shopping","insurance","Insurance");
        for (var word : new TreeMap<>(keywords).entrySet())
            if (hint.toLowerCase(Locale.ROOT).contains(word.getKey()))
                return new Suggestion(word.getValue(),"The SMS mentions “" + word.getKey()+"”.");
        return new Suggestion(Ledger.category(row),FinanceSms.isUpi(row.body) ? "The SMS identifies a UPI payment." :
            "The SMS has no more specific category cue.");
    }
}
