package app.smsworkbench;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class BulkCategorizer {
    record Rule(Pattern merchant, String category) {}
    record Result(List<Ledger.Message> messages, int changed, int unresolved) {}

    private static final List<Rule> RULES = java.util.Arrays.asList(
        rule("bharat petroleum|bpcl|parsons fuels|hindustan petroleum|hpcl|indian oil|iocl|nayara energy", "Transport"),
        rule("grace super market|supermarket|super market", "Groceries"),
        rule("popeyes|kfc|mcdonalds|mcdonald's|burger king", "Food"),
        rule("thamizhaga internet", "Utilities"),
        rule("openai chatgpt|chatgpt subscr|zeeentprilt|zee entertainment|medium monthly|medium membership", "Subscriptions")
    );

    static Result apply(List<Ledger.Message> source) {
        var known = new HashMap<String, String>();
        var conflicts = new HashSet<String>();
        for (var message : source) {
            if (Ledger.expense(message) == null || !CategoryReview.isSuggestion(message.categoryOverride)) continue;
            String merchant = merchantKey(message);
            if (merchant.length() < 5) continue;
            String previous = known.putIfAbsent(merchant, message.categoryOverride);
            if (previous != null && !previous.equals(message.categoryOverride)) conflicts.add(merchant);
        }

        var updated = new ArrayList<Ledger.Message>(source.size());
        int changed = 0;
        int unresolved = 0;
        for (var item : source) {
            if (!CategoryReview.eligible(item)) {
                if (Ledger.expense(item) != null && ("Other".equals(Ledger.category(item)) || "Payments".equals(Ledger.category(item)))) {
                    unresolved++;
                }
                updated.add(item);
                continue;
            }
            String merchant = merchantKey(item);
            String category = conflicts.contains(merchant) ? null : known.get(merchant);
            if (category == null && !conflicts.contains(merchant)) category = builtInCategory(merchant);
            if (category == null) {
                updated.add(item);
                unresolved++;
            } else {
                updated.add(item.withCategory(category));
                changed++;
            }
        }
        return new Result(changed == 0 ? source : updated, changed, unresolved);
    }

    private static String merchantKey(Ledger.Message item) {
        return CategoryReview.merchant(item.body).toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", " ").trim();
    }

    private static String builtInCategory(String merchant) {
        for (var rule : RULES) {
            if (rule.merchant().matcher(merchant).find()) return rule.category();
        }
        var match = VendorRules.match(merchant, DailyLedger.EMPTY);
        if (match != null && match.outcome() == VendorRules.Outcome.CATEGORY
                && AutoCategorizer.CONF_HIGH.equals(match.confidence())) {
            return match.category();
        }
        return null;
    }

    private static Rule rule(String merchants, String category) {
        return new Rule(Pattern.compile("\\b(?:" + merchants + ")\\b"), category);
    }
}
