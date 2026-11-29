package app.smsworkbench;

import java.util.*;

final class ReviewBatch {
    final List<Ledger.Message> pending = new ArrayList<>();
    private final Map<String,Map<String,Integer>> corrections = new HashMap<>();

    ReviewBatch(List<Ledger.Message> rows, DailyLedger data, FinanceAdjustments adjusted) {
        var seen = new HashSet<String>();
        for (var row : rows) {
            String vendor = merchant(row);
            String saved = data.category(row);
            if (!saved.isEmpty()) { record(vendor,saved); continue; }
            if (!CategoryReview.eligible(row) || row.hasPeople() || FinanceSms.cardPayment(row.body)) continue;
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

    static java.math.BigDecimal uncategorizedTotal(List<Ledger.Message> pending, DailyLedger data, FinanceAdjustments adjusted) {
        var total = java.math.BigDecimal.ZERO;
        for (var item : pending) total = total.add(Ledger.total(data.allocations(adjusted, item)));
        return total;
    }

    static String merchant(Ledger.Message row) { return DailyLedger.key(CategoryReview.merchant(row.body)); }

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
