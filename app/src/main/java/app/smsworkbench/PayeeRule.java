package app.smsworkbench;

import java.util.*;

record PayeeRule(String payeeKey, FlowType flowType, String category, long createdAt) {
    private static final String PREFIX = "payeerule:";

    static String normalizeKey(String raw) {
        if (raw == null) return "";
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    static String normalizeKey(Ledger.Message message) {
        if (message == null) return "";
        var payee = message.payee();
        if (payee != null && payee.kind() != VendorExtractor.Kind.ACCOUNT_ONLY
                && payee.kind() != VendorExtractor.Kind.UNKNOWN && !payee.name().isEmpty()) {
            return normalizeKey(payee.name());
        }
        String merchant = CategoryReview.merchant(message);
        return normalizeKey(merchant);
    }

    static Map<String, PayeeRule> fromDaily(DailyLedger daily) {
        if (daily == null) return Collections.emptyMap();
        var out = new LinkedHashMap<String, PayeeRule>();
        for (String key : daily.keys()) {
            if (!key.startsWith(PREFIX)) continue;
            String payeeKey = key.substring(PREFIX.length());
            if (payeeKey.isEmpty()) continue;
            PayeeRule parsed = decodeValue(payeeKey, daily.get(key));
            if (parsed != null) out.put(payeeKey, parsed);
        }
        return out;
    }

    static DailyLedger writeToDaily(DailyLedger daily, PayeeRule rule) {
        if (daily == null || rule == null || rule.payeeKey().isEmpty()) return daily;
        String cat = rule.category() == null ? "" : rule.category().replace("|", " ");
        String encoded = rule.flowType().name() + "|" + cat + "|" + rule.createdAt();
        DailyLedger next = daily.with(PREFIX + rule.payeeKey(), encoded);
        if (rule.flowType() == FlowType.SPEND && rule.category() != null && !rule.category().isEmpty()) {
            next = next.with("merchant:" + rule.payeeKey(), rule.category())
                .with("merchantdate:" + rule.payeeKey(), "0");
        }
        return next;
    }

    static DailyLedger removeFromDaily(DailyLedger daily, String payeeKey) {
        if (daily == null || payeeKey == null || payeeKey.isEmpty()) return daily;
        return daily.with(PREFIX + normalizeKey(payeeKey), "");
    }

    private static PayeeRule decodeValue(String payeeKey, String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] parts = raw.split("\\|", -1);
        FlowType flow = FlowType.fromStored(parts[0], null);
        if (flow == null || flow == FlowType.NOT_ME) return null;
        String category = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null;
        long created = 0L;
        if (parts.length > 2 && !parts[2].isEmpty()) {
            try { created = Long.parseLong(parts[2]); } catch (NumberFormatException ignored) { /* Expected malformed optional input; preserve the existing fallback. */}
        }
        return new PayeeRule(payeeKey, flow, category, created);
    }
}
