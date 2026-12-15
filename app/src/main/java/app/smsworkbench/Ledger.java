package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

final class Ledger {
    static final String[] LABELS = {"Personal", "Transactions", "Promotions", "OTP", "Reminders", "Toll"};
    static final String[] CATEGORIES = {"Food", "Groceries", "Transport", "Utilities", "Shopping", "Health",
        "Housing", "Education", "Insurance", "Subscriptions", "Loans & EMIs", "Household", "Payments", "Other"};
    static final String EXCLUDED = "Exclude from spending";
    private static final Pattern REMINDER = Pattern.compile("\\b(due on|appointment|reservation|booking|departs on|check-in)\\b");
    private static final Pattern PROMOTION = Pattern.compile("\\b(promo(?:tion(?:al)?)?|discounts?|offers?|sales?|coupons?|unsubscribe|cashback)\\b");
    private static final Pattern[] CATEGORY_RULES = {
        Pattern.compile("\\b(swiggy(?! instamart)|zomato|restaurant|cafe|dominos)\\b"),
        Pattern.compile("\\b(zepto|blinkit|bigbasket|instamart|dmart|supermarket|grocer(?:y|ies))\\b"),
        Pattern.compile("\\b(uber|ola|fuel|fastag|irctc|petrol|toll|rapido|indigo|air india)\\b"),
        Pattern.compile("\\b(electricity|broadband|recharge|tangedco|airtel|jio|water bill)\\b"),
        Pattern.compile("\\b(amazon(?! prime)|flipkart|myntra|ajio|meesho)\\b"),
        Pattern.compile("\\b(pharmacy|hospital|clinic|medplus|apollo pharmacy|diagnostics)\\b"),
        Pattern.compile("\\b(house rent|monthly rent|housing society|apartment maintenance|rent payment)\\b"),
        Pattern.compile("\\b(school fees|college fees|tuition|course fee|udemy|coursera)\\b"),
        Pattern.compile("\\b(insurance premium|life insurance|motor insurance|lic premium)\\b"),
        Pattern.compile("\\b(netflix|spotify|youtube premium|amazon prime|hotstar|subscription renewal)\\b"),
        Pattern.compile("\\b(loan repayment|loan emi|emi payment|emi auto debit|emi debited)\\b"),
        Pattern.compile("\\b(upi|neft|imps)\\b")
    };

    static final class Message {
        static final class EffectiveTime {
            final String zoneId;
            final long millis;
            EffectiveTime(String zoneId, long millis) { this.zoneId = zoneId; this.millis = millis; }
        }

        final String sender;
        final String body;
        final long date;
        final int type;
        boolean starred;
        private volatile String fingerprint;
        private volatile String label;
        private volatile String category;
        private volatile String cachedMerchant;
        private volatile VendorExtractor.Payee cachedPayee;
        private volatile EffectiveTime cachedEffectiveTime;

        EffectiveTime effectiveTimeCache() { return cachedEffectiveTime; }
        void cacheEffectiveTime(String zoneId, long millis) { cachedEffectiveTime = new EffectiveTime(zoneId, millis); }

        String fingerprint() {
            if (fingerprint == null) fingerprint = CategoryReview.computeFingerprint(this);
            return fingerprint;
        }

        VendorExtractor.Payee payee() {
            if (cachedPayee == null) cachedPayee = VendorExtractor.extract(body);
            return cachedPayee;
        }

        String merchant() {
            if (cachedMerchant == null) cachedMerchant = CategoryReview.merchant(body, payee());
            return cachedMerchant;
        }

        void cacheMerchant(String value) {
            if (cachedMerchant == null && value != null) cachedMerchant = value;
        }
        private final FinanceSms.Transaction financial;
        private volatile FinanceSms.Transaction taught;
        final String categoryOverride;
        final boolean toll;
        final java.util.List<CategorySplit.Part> split;
        final PeopleSplit.Plan people;

        Message(String sender, String body, long date, int type, boolean starred) {
            this(sender, body, date, type, starred, null);
        }

        Message(String sender, String body, long date, int type, boolean starred, String categoryOverride) {
            this(sender, body, date, type, starred, categoryOverride, null);
        }

        Message(String sender, String body, long date, int type, boolean starred, String categoryOverride,
                java.util.List<CategorySplit.Part> split) {
            this(sender, body, date, type, starred, categoryOverride, split, null);
        }

        Message(String sender, String body, long date, int type, boolean starred, String categoryOverride,
                java.util.List<CategorySplit.Part> split, PeopleSplit.Plan people) {
            this.sender = sender;
            this.body = body;
            this.date = date;
            this.type = type;
            this.starred = starred;
            this.categoryOverride = categoryOverride;
            this.financial = type == StatementCsv.TYPE
                ? StatementCsv.transaction(sender, body)
                : (type == ManualCash.TYPE ? ManualCash.transaction(sender, body) : FinanceSms.parse(type, body));
            this.toll = type == 1 && FinanceSms.isTollAlert(body);
            this.split = split == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(split));
            if (split != null) CategorySplit.validate(split, expense(this));
            this.people = people;
            if (people != null) PeopleSplit.validate(people, expense(this), date);
        }

        FinanceSms.Transaction transaction() { if(financial!=null)return financial;if(taught==null)taught=FinanceSms.parseUnrecognized(type,sender,body,date);return taught; }

        boolean hasSplit() { return split != null && !split.isEmpty(); }

        boolean hasPeople() { return people != null && people.active(); }

        Message withCategory(String category) {
            return new Message(sender, body, date, type, starred, category, split, people);
        }
    }

    static String label(Message message) {
        if (message.label == null) message.label = classifyLabel(message);
        return message.label;
    }

    private static String classifyLabel(Message message) {
        String body = message.body.toLowerCase(Locale.ROOT);
        if (OtpCode.isOtp(body)) return "OTP";
        if (message.toll) return "Toll";
        var transaction = message.transaction();
        if (transaction != null && transaction.kind == FinanceSms.Kind.BILL) return "Reminders";
        if (transaction != null) return "Transactions";
        if (REMINDER.matcher(body).find()) return "Reminders";
        if (PROMOTION.matcher(body).find()) return "Promotions";
        return "Personal";
    }

    static BigDecimal expense(Message message) {
        var transaction = message.transaction();
        return transaction != null && transaction.kind == FinanceSms.Kind.EXPENSE
            && !EXCLUDED.equals(message.categoryOverride) ? transaction.amount : null;
    }

    static String category(Message message) {
        if (message.category == null) message.category = classifyCategory(message);
        return message.category;
    }

    private static String classifyCategory(Message message) {
        if (message.categoryOverride != null) return message.categoryOverride;
        if (message.toll) return "Transport";
        var tx = message.transaction();
        if (tx != null && tx.kind == FinanceSms.Kind.TRANSFER && FinanceSms.cardPayment(message.body)) return "Payments";
        String body = message.body.toLowerCase(Locale.ROOT);
        for (int index = 0; index < CATEGORY_RULES.length; index++) {
            if (CATEGORY_RULES[index].matcher(body).find()) return index == CATEGORY_RULES.length - 1 ? "Payments" : CATEGORIES[index];
        }
        return "Other";
    }

    static Map<String, BigDecimal> allocations(Message message) {
        var expense = expense(message);
        if (expense == null) return java.util.Collections.emptyMap();
        long personal = message.hasPeople() ? message.people.personal() : -1;
        if (personal == 0) return java.util.Collections.emptyMap();
        if (!message.hasSplit()) return java.util.Collections.singletonMap(category(message),
            personal < 0 ? expense : CategorySplit.rupees(personal));
        Map<String, BigDecimal> result = new java.util.LinkedHashMap<>();
        long[] portions = message.split.stream().mapToLong(CategorySplit.Part::paise).toArray();
        if (personal >= 0) portions = PeopleSplit.apportioned(personal, portions);
        for (int i = 0; i < portions.length; i++) {
            if (portions[i] > 0) result.put(message.split.get(i).category(), CategorySplit.rupees(portions[i]));
        }
        return result;
    }

    static BigDecimal expense(Message message, DailyLedger daily) {
        if (daily == null) return expense(message);
        if (!daily.countsAsSpend(message)) return null;
        return expense(message);
    }

    static Map<YearMonth, Map<String, BigDecimal>> monthlyTotals(Iterable<Message> messages, ZoneId zone) {
        return monthlyTotals(messages, zone, FinanceAdjustments.EMPTY);
    }

    static Map<YearMonth, Map<String, BigDecimal>> monthlyTotals(Iterable<Message> messages, ZoneId zone, FinanceAdjustments adjustments) {
        Map<YearMonth, Map<String, BigDecimal>> result = new TreeMap<>();
        for (Message message : messages) {
            var allocations = adjustments.allocations(message);
            if (allocations.isEmpty()) continue;
            YearMonth month = YearMonth.from(Instant.ofEpochMilli(message.date).atZone(zone));
            var categories = result.computeIfAbsent(month, key -> new TreeMap<>());
            allocations.forEach((category, part) -> categories.merge(category, part, BigDecimal::add));
        }
        return result;
    }

    static Map<String, BigDecimal> totals(Iterable<Message> messages, YearMonth month, ZoneId zone) {
        return monthlyTotals(messages, zone).getOrDefault(month, java.util.Collections.emptyMap());
    }

    static BigDecimal total(Map<String, BigDecimal> totals) {
        return totals.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static boolean validOverride(String value) {
        return value == null || EXCLUDED.equals(value) || (!value.isEmpty() && value.length() <= 40 && value.equals(Trip.cleanName(value)));
    }
}
