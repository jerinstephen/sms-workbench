package app.smsworkbench;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Built-in vendor keyword dictionary ported from keyword_rules.csv (excluding personal names). */
final class VendorRules {
    enum Outcome { CATEGORY, CARD_PAYMENT, EXCLUDE_NON_SPENDING, UNCLEAR }
    record Rule(String category, String confidence, Outcome outcome, boolean requiresUserCategory, Pattern pattern) {}
    record Match(String category, String confidence, Outcome outcome, String reason) {}

    private static final List<Rule> RULES = Arrays.asList(
        rule("Card bill payment", "high", Outcome.CARD_PAYMENT, false, "CREDIT ?CARDS?|CARD PAYMENT|CREDIT CARD|CRED\\b"),
        rule("Investments (not spending)", "high", Outcome.EXCLUDE_NON_SPENDING, false, "GROWW|ZERODHA|ICCL|INDIAN CLEARING|MUTUAL FUND|\\bSIP\\b|KUVERA|UPSTOX"),
        rule("Loans & EMIs", "high", Outcome.CATEGORY, false, "BAJAJ (?:HOUSING|FINANCE)|HOUSING FINANCE|\\bEMI\\b|\\bLOAN\\b|UMRN|HOME LOAN"),
        rule("Petrol", "high", Outcome.CATEGORY, true, "PETROL|BPCL|BHARAT PETROLEUM|HPCL|IOCL|INDIAN ?OIL|FUELS?\\b|PARSONS|NAYARA|SHELL"),
        rule("Subscriptions", "high", Outcome.CATEGORY, false, "SPOTIFY|NETFLIX|GOOGLE ?PLAY|GOOGLE INDIA|YOUTUBE|OPENAI|CHATGPT|HOTSTAR|PRIME VIDEO|ZEE|MEDIUM|APPLE\\.?COM|ICLOUD"),
        rule("Entertainment", "high", Outcome.CATEGORY, true, "BIGTREE|BOOKMYSHOW|PVR|INOX|CINEMA|THEATRE|GAMING|STEAM"),
        rule("Health", "high", Outcome.CATEGORY, false, "HEALTHCARE|PHARMA|APOLLO|HOSPITAL|MEMO(?:RIAL)?|CLINIC|MEDICAL|DIAGNOSTIC|DR\\.? |LAB\\b|DENTAL|\\bMED\\b"),
        rule("Groceries", "high", Outcome.CATEGORY, false, "SUPER ?MARKET|BON FRESH|BIGBASKET|BLINKIT|ZEPTO|DMART|RELIANCE FRESH|INSTAMART|VEGETABLE|FRUITS|PROVISION|MILK|DAIRY|MORE RETAIL"),
        rule("Food", "high", Outcome.CATEGORY, false, "TEA\\b|MC ?DONALD|RAMEN|BBQ|CATERING|EAT ?CLUB|SUVAI|THIRSTY|NOODLE|GRILL|DINE|DHABA|PUB\\b|HUNGERBOX|KFC|SWIGGY|ZOMATO|FOODS?\\b|FOOD COURT|JUICE|BHAVAN|BHA\\b|BAKERY|RESTAURANT|CAFE|PIZZA|MCDONALD|BIRYANI|COFFEE|SWEETS?|DOMINO|STARBUCKS|BURGER|MESS|CANTEEN|KITCHEN|TIFFIN|DOSA|ICE ?CREAM|HOTEL"),
        rule("Shopping", "medium", Outcome.CATEGORY, false, "AMAZON|FLIPKART|MYNTRA|MEESHO|AJIO|NYKAA|DECATHLON|LIFESTYLE|TRENDS|CLOTH|TEXTILE|FASHION|MOBILES?"),
        rule("Transport", "high", Outcome.CATEGORY, false, "\\bUBER\\b|\\bOLA\\b|RAPIDO|IRCTC|REDBUS|FASTAG|METRO|\\bBUS\\b|CAB\\b|TOLL|RAILWAY|PARKING"),
        rule("Utilities", "medium", Outcome.CATEGORY, false, "AIRTEL|\\bJIO\\b|VODAFONE|\\bVI\\b|TNEB|TANGEDCO|ELECTRIC|BROADBAND|FIBERNET|INTERNET|BILLDESK|BBPS|CORPORATI|WATER|GAS\\b|RECHARGE|DTH|TATA ?PLAY|METRO ?WATER"),
        rule("Housing", "medium", Outcome.CATEGORY, false, "ESTATES?|RENT|MAINTENANCE|APARTMENT|SOCIETY|PROPERTY|REALTY"),
        rule("Education", "medium", Outcome.CATEGORY, false, "SCHOOL|COLLEGE|TUITION|ACADEMY|UNIVERSITY|COURSE|EDU|UDEMY|COACHING"),
        rule("Insurance", "high", Outcome.CATEGORY, false, "INSURANCE|LIC\\b|POLICYBAZAAR|ACKO|DIGIT"),
        rule("Household", "medium", Outcome.CATEGORY, false, "SARAVANA|HARDWARE|ELECTRICALS|FURNITURE|PLUMB|URBAN ?COMPANY|HOME ?NEEDS|STORES?\\b|ENTERPRISES?\\b|TRADERS?\\b"),
        rule("Cash withdrawal", "high", Outcome.CATEGORY, true, "^ATM:"),
        rule("Other (alcohol)", "high", Outcome.CATEGORY, true, "TASMAC|WINE|LIQUOR|\\bBAR\\b"),
        rule("Wallet or payment app (unclear)", "low", Outcome.UNCLEAR, false, "^PHONEPE$|^PAYTM$|PHONEPE")
    );

    private VendorRules() {}

    private static Rule rule(String category, String confidence, Outcome outcome, boolean userOnly, String regex) {
        return new Rule(category, confidence, outcome, userOnly, Pattern.compile(regex));
    }

    static boolean matchesSelfId(String payee, DailyLedger daily) {
        if (payee == null || payee.trim().isEmpty() || daily == null) return false;
        String raw = daily.get("self_ids");
        if (raw.trim().isEmpty()) return false;
        String lower = payee.trim().toLowerCase(Locale.ROOT);
        for (String token : raw.split("[,\\r\\n;]+")) {
            String t = token.trim().toLowerCase(Locale.ROOT);
            if (t.isEmpty()) continue;
            int at = t.indexOf('@');
            String prefix = at > 0 ? t.substring(0, at) : t;
            if (lower.equals(t) || lower.equals(prefix) || (t.length() >= 3 && lower.contains(t))) {
                return true;
            }
        }
        return false;
    }

    static Match match(String vendorName, DailyLedger daily) {
        if (vendorName == null || vendorName.trim().isEmpty()) return null;
        if (matchesSelfId(vendorName, daily)) {
            return new Match(Ledger.EXCLUDED, AutoCategorizer.CONF_HIGH, Outcome.EXCLUDE_NON_SPENDING, "Matches your own name or UPI ID");
        }
        String upper = vendorName.trim().toUpperCase(Locale.ROOT);
        for (var rule : RULES) {
            if (!rule.pattern().matcher(upper).find()) continue;
            if (rule.outcome() == Outcome.CARD_PAYMENT) {
                return new Match("Card Bill Payment", rule.confidence(), Outcome.CARD_PAYMENT, "Card bill payment");
            }
            if (rule.outcome() == Outcome.EXCLUDE_NON_SPENDING) {
                return new Match(Ledger.EXCLUDED, rule.confidence(), Outcome.EXCLUDE_NON_SPENDING, "Investments (not spending)");
            }
            if (rule.outcome() == Outcome.UNCLEAR) {
                return new Match("Other", rule.confidence(), Outcome.UNCLEAR, "Payment app (unclear)");
            }
            if (rule.requiresUserCategory()) {
                String resolved = resolveUserCategory(rule.category(), daily);
                if (resolved == null) continue;
                return new Match(resolved, rule.confidence(), Outcome.CATEGORY, "Matches " + resolved + " rules");
            }
            return new Match(rule.category(), rule.confidence(), Outcome.CATEGORY, "Matches " + rule.category() + " rules");
        }
        return null;
    }

    private static String resolveUserCategory(String targetName, DailyLedger daily) {
        if (daily == null) return null;
        for (String id : daily.categories()) {
            if (targetName.equalsIgnoreCase(id) || targetName.equalsIgnoreCase(daily.displayName(id))) {
                return id;
            }
        }
        return null;
    }
}
