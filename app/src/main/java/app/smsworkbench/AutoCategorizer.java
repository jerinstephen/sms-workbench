package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** On-device first-match-wins transaction categorizer. */
final class AutoCategorizer {
    static final String SOURCE_USER = "user";
    static final String SOURCE_RULE = "rule";
    static final String SOURCE_MERCHANT_LIST = "merchant_list";
    static final String SOURCE_KEYWORD = "keyword";
    static final String SOURCE_AUTO = "auto";

    static final String CONF_HIGH = "high";
    static final String CONF_MEDIUM = "medium";
    static final String CONF_LOW = "low";

    private static final int RULES_SEED = 1;
    private static volatile Map<String, String> cachedDictionary;

    record Result(String category, String source, String confidence) {
        boolean applied() {
            return category != null && !category.isEmpty() && !CONF_LOW.equals(confidence);
        }
    }

    private static final Pattern BUSINESS_CUE = Pattern.compile(
        "(?i)\\b(?:pvt|ltd|llp|inc|store|mart|shop|foods?|restaurant|cafe|bakery|pharmacy|medical|hospital|clinic|hotel|travels?|tours|services?|enterprises?|traders|solutions|tech|technologies|india|retail|supermarket|motors|fuels?|petrol|agency|associates|online|digital|pay|payments)\\b");

    private static final Pattern PERSON_NAME = Pattern.compile("^[A-Za-z]{2,18}(?:\\s+[A-Za-z]{2,18}){1,2}$");

    private static final Map<String, String> BUILTIN_FALLBACK = builtinDefaults();

    private static final Pattern JSON_PAIR = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]+)\"");

    static Map<String, String> loadDictionary(InputStream in) {
        if (cachedDictionary != null) return cachedDictionary;
        if (in == null) return BUILTIN_FALLBACK;
        try (in) {
            var bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) bytes.write(buffer, 0, n);
            String json = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            var map = new LinkedHashMap<String, String>();
            Matcher m = JSON_PAIR.matcher(json);
            while (m.find()) {
                String k = m.group(1);
                String v = m.group(2);
                if (!"version".equals(k) && !"merchants".equals(k)) {
                    map.put(k.toLowerCase(Locale.ROOT), v);
                }
            }
            if (map.isEmpty()) return BUILTIN_FALLBACK;
            cachedDictionary = Collections.unmodifiableMap(map);
            return cachedDictionary;
        } catch (Exception failure) { SafeLog.failure("AutoCategorizer-site-56", failure);
            return BUILTIN_FALLBACK;
        }
    }

    static Result classify(Ledger.Message message, DailyLedger daily, Map<String, String> dictionary, boolean autoEnabled) {
        return classify(message, daily, null, dictionary, autoEnabled);
    }

    static Result classify(
            Ledger.Message message,
            DailyLedger daily,
            Map<String, PayeeRule> payeeRules,
            Map<String, String> dictionary,
            boolean autoEnabled
    ) {
        if (message == null) return new Result(null, null, CONF_LOW);
        var tx = message.transaction();
        if (tx == null || tx.kind != FinanceSms.Kind.EXPENSE || FinanceSms.cardPayment(message.body)) {
            return new Result(null, null, CONF_LOW);
        }

        // (a) Explicit user category override or user merchant rule
        if (daily != null) {
            String explicit = daily.category(message);
            if (!explicit.isEmpty()) {
                return new Result(explicit, SOURCE_USER, CONF_HIGH);
            }
            String vendorKey = DailyLedger.key(CategoryReview.merchant(message));
            if (!vendorKey.isEmpty()) {
                String ruleCat = daily.get("merchant:" + vendorKey);
                String since = daily.get("merchantdate:" + vendorKey);
                if (!ruleCat.isEmpty() && (since.isEmpty() || message.date >= daily.number(since))) {
                    return new Result(ruleCat, SOURCE_RULE, CONF_HIGH);
                }
            }
            String pKey = PayeeRule.normalizeKey(message);
            if (!pKey.isEmpty()) {
                var resolvedRules = payeeRules != null ? payeeRules : PayeeRule.fromDaily(daily);
                var rule = resolvedRules.get(pKey);
                if (rule != null && rule.flowType() == FlowType.SPEND && rule.category() != null && !rule.category().isEmpty()) {
                    return new Result(rule.category(), SOURCE_RULE, CONF_HIGH);
                }
            }
        }
        if (message.categoryOverride != null && !message.categoryOverride.isEmpty()) {
            return new Result(message.categoryOverride, SOURCE_USER, CONF_HIGH);
        }

        if (!autoEnabled) {
            return new Result(null, null, CONF_LOW);
        }

        String merchantRaw = CategoryReview.merchant(message);
        String merchantLower = merchantRaw.toLowerCase(Locale.ROOT);
        String bodyLower = message.body == null ? "" : message.body.toLowerCase(Locale.ROOT);
        Map<String, String> dict = dictionary != null && !dictionary.isEmpty() ? dictionary : BUILTIN_FALLBACK;

        // (b) Built-in merchant dictionary (merchant name or UPI handle/body match)
        for (var entry : dict.entrySet()) {
            String key = entry.getKey();
            if (matchesToken(merchantLower, key) || matchesToken(bodyLower, key)) {
                return new Result(entry.getValue(), SOURCE_MERCHANT_LIST, CONF_HIGH);
            }
        }

        // (b2) Non-spending vendor exclusions (user-configured self IDs, investments)
        var vendorMatch = VendorRules.match(merchantRaw, daily);
        if (vendorMatch != null && vendorMatch.outcome() == VendorRules.Outcome.EXCLUDE_NON_SPENDING) {
            return new Result(Ledger.EXCLUDED, SOURCE_RULE, CONF_HIGH);
        }

        // (c) Keyword & pattern rules for bank SMS wording
        String kwHigh = matchKeywordHigh(bodyLower);
        if (kwHigh != null) {
            return new Result(kwHigh, SOURCE_KEYWORD, CONF_HIGH);
        }
        if (vendorMatch != null && vendorMatch.outcome() == VendorRules.Outcome.CATEGORY
                && CONF_HIGH.equals(vendorMatch.confidence())) {
            return new Result(vendorMatch.category(), SOURCE_KEYWORD, CONF_HIGH);
        }
        String kwMed = matchKeywordMedium(bodyLower);
        if (kwMed != null) {
            return new Result(kwMed, SOURCE_KEYWORD, CONF_MEDIUM);
        }

        // (d) UPI payee heuristic: person-like name -> People
        if (FinanceSms.isUpi(message.body) && isLikelyPersonName(merchantRaw)) {
            return new Result("People", SOURCE_AUTO, CONF_MEDIUM);
        }

        // (f) Low confidence -> leave uncategorized for BulkReview
        return new Result(null, null, CONF_LOW);
    }

    static boolean isLikelyPersonName(String merchant) {
        if (merchant == null) return false;
        String trimmed = merchant.trim();
        if (trimmed.isEmpty() || BUSINESS_CUE.matcher(trimmed).find()) return false;
        return PERSON_NAME.matcher(trimmed).matches();
    }

    static String amountRange(long paise) {
        long rupees = Math.abs(paise) / 100L;
        if (rupees < 200) return "Under ₹200";
        if (rupees < 1000) return "₹200–₹999";
        if (rupees < 5000) return "₹1,000–₹4,999";
        return "₹5,000+";
    }

    private static boolean matchesToken(String text, String token) {
        if (text == null || text.isEmpty() || token == null || token.isEmpty()) return false;
        int idx = text.indexOf(token);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || !Character.isLetterOrDigit(text.charAt(idx - 1));
            int end = idx + token.length();
            boolean rightOk = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
            if (leftOk && rightOk) return true;
            idx = text.indexOf(token, idx + 1);
        }
        return false;
    }

    private static String matchKeywordHigh(String body) {
        if (containsAny(body, "petrol", "diesel", "fuel", "fastag", "toll plaza", "metro rail", "cab ride")) return "Transport";
        if (containsAny(body, "electricity", "power bill", "water bill", "broadband", "postpaid", "prepaid recharge", "dth", "gas bill")) return "Utilities";
        if (containsAny(body, "pharmacy", "medical", "hospital", "clinic", "diagnostics", "lab test")) return "Health";
        if (containsAny(body, "restaurant", "dining", "cafe", "bakery", "food order", "groceries", "supermarket")) return "Food";
        if (containsAny(body, "flight", "airline", "hotel booking", "railways", "bus ticket")) return "Travel";
        if (containsAny(body, "insurance", "policy premium")) return "Insurance";
        if (containsAny(body, "tuition", "school fee", "college fee", "university")) return "Education";
        if (containsAny(body, "house rent", "maintenance fee", "society")) return "Housing";
        return null;
    }

    private static String matchKeywordMedium(String body) {
        if (containsAny(body, "supermart", "kirana", "provisions", "sweets", "biryani", "pizza")) return "Food";
        if (containsAny(body, "apparel", "fashion", "electronics", "mall", "store")) return "Shopping";
        if (containsAny(body, "cinema", "movie", "ticket", "gaming")) return "Entertainment";
        if (containsAny(body, "recharge", "mobile bill", "wifi")) return "Utilities";
        return null;
    }

    private static boolean containsAny(String body, String... terms) {
        for (String term : terms) if (body.contains(term)) return true;
        return false;
    }

    static int version() { return RULES_SEED; }

    private static Map<String, String> builtinDefaults() {
        var map = new LinkedHashMap<String, String>();
        map.put("swiggy", "Food");
        map.put("zomato", "Food");
        map.put("zepto", "Food");
        map.put("blinkit", "Food");
        map.put("bigbasket", "Food");
        map.put("dominos", "Food");
        map.put("starbucks", "Food");
        map.put("dmart", "Food");
        map.put("uber", "Transport");
        map.put("ola", "Transport");
        map.put("rapido", "Transport");
        map.put("fastag", "Transport");
        map.put("nhai", "Transport");
        map.put("hpcl", "Transport");
        map.put("bpcl", "Transport");
        map.put("iocl", "Transport");
        map.put("indianoil", "Transport");
        map.put("indian oil", "Transport");
        map.put("irctc", "Travel");
        map.put("makemytrip", "Travel");
        map.put("indigo", "Travel");
        map.put("redbus", "Travel");
        map.put("amazon", "Shopping");
        map.put("flipkart", "Shopping");
        map.put("myntra", "Shopping");
        map.put("ajio", "Shopping");
        map.put("nykaa", "Shopping");
        map.put("meesho", "Shopping");
        map.put("airtel", "Utilities");
        map.put("jio", "Utilities");
        map.put("tangedco", "Utilities");
        map.put("bescom", "Utilities");
        map.put("tata power", "Utilities");
        map.put("netflix", "Entertainment");
        map.put("spotify", "Entertainment");
        map.put("hotstar", "Entertainment");
        map.put("bookmyshow", "Entertainment");
        map.put("apollo", "Health");
        map.put("pharmeasy", "Health");
        map.put("1mg", "Health");
        map.put("practo", "Health");
        map.put("lic", "Insurance");
        return Collections.unmodifiableMap(map);
    }

    private AutoCategorizer() {}
}
