package app.smsworkbench;

import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class DailyLedger {
    static final DailyLedger EMPTY = new DailyLedger(new Properties());
    private final Properties values;

    record Query(String vendor, LocalDate from, LocalDate through, BigDecimal low, BigDecimal high,
                 Trip.Method method, String category, String tag) {
        boolean matches(DailyLedger data, FinanceAdjustments adjustments, Ledger.Message item, ZoneId zone) {
            var parts = data.allocations(adjustments, item);
            if (parts.isEmpty()) return false;
            var amount = Ledger.total(parts);
            var day = Instant.ofEpochMilli(item.date).atZone(zone).toLocalDate();
            if (from != null && day.isBefore(from) || through != null && day.isAfter(through)
                    || low != null && amount.compareTo(low) < 0 || high != null && amount.compareTo(high) > 0
                    || method != null && method != adjustments.method(item)
                    || !vendor.isEmpty() && !key(DailyLedger.vendor(item)).contains(key(vendor))) return false;
            if (!category.isEmpty() && !parts.containsKey(category)) return false;
            return tag.isEmpty() || Arrays.stream(data.tags(item).split(",")).anyMatch(value -> key(value).equals(key(tag)));
        }
    }

    DailyLedger(Properties values) { this.values = values; }

    String get(String id) { return values.getProperty(id, ""); }

    Set<String> keys() { return values.stringPropertyNames(); }

    DailyLedger with(String id, String value) {
        var updated = new Properties();
        updated.putAll(values);
        if (value.isEmpty()) updated.remove(id);
        else updated.setProperty(id, value);
        return new DailyLedger(updated);
    }

    DailyLedger withMessageDetailsFor(List<Ledger.Message> messages) {
        var ids = new HashSet<String>();
        for (var message : messages) ids.add(message.fingerprint());
        var clean = new Properties();
        values.stringPropertyNames().forEach(key -> {
            int separator = key.indexOf(':');
            String field = separator < 0 ? key : key.substring(0, separator);
            if ("review".equals(field)) {
                String[] parts = key.split(":");
                if (parts.length == 4 && ids.contains(parts[2]) && ids.contains(parts[3])) clean.setProperty(key,get(key));
                return;
            }
            if (Arrays.asList("payday","expectedemi","emipaid","merchant","merchantdate","hidecat").contains(field) || "plan".equals(field) || "budget".equals(field) || "label".equals(field) || "name".equals(field)
                    || separator >= 0 && ids.contains(key.substring(separator + 1))
                        && (!"billmatch".equals(field) || ids.contains(get(key)))) clean.setProperty(key, get(key));
        });
        return new DailyLedger(clean);
    }

    Set<String> confirmedReviews() {
        var confirmed = new HashSet<String>();
        for (String key : values.stringPropertyNames())
            if (key.startsWith("review:") && "confirmed".equals(get(key))) confirmed.add(key);
        return confirmed;
    }

    DailyLedger merge(DailyLedger incoming) {
        var updated = new Properties();
        updated.putAll(incoming.values);
        updated.putAll(values);
        return new DailyLedger(updated);
    }

    byte[] encode() throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            var keys = new TreeSet<>(values.stringPropertyNames());
            out.writeInt(keys.size());
            for (String key : keys) { out.writeUTF(key); out.writeUTF(get(key)); }
        }
        return buffer.toByteArray();
    }

    static DailyLedger decode(byte[] raw) throws IOException {
        var values = new Properties();
        try (var in = new DataInputStream(new ByteArrayInputStream(raw))) {
            int size = in.readInt();
            if (size < 0 || size > 3 * Archive.MAX_MESSAGES) throw new IOException("Invalid finance settings.");
            while (size-- > 0) {
                if (values.setProperty(in.readUTF(), in.readUTF()) != null) throw new IOException("Duplicate finance setting.");
            }
            if (in.read() != -1) throw new IOException("Unexpected finance settings.");
        }
        return new DailyLedger(values);
    }

    static String key(String value) { return value.trim().toLowerCase(Locale.ROOT); }

    static String vendor(Ledger.Message item) {
        if (item.type == StatementCsv.TYPE && item.transaction() != null) return item.body.split("\n",-1)[1];
        String merchant = CategoryReview.merchant(item.body);
        return merchant.isEmpty() ? item.sender : merchant;
    }

    private static String entry(String type, Ledger.Message item) { return type + ":" + CategoryReview.fingerprint(item); }

    String tags(Ledger.Message item) { return get(entry("tags", item)); }
    String note(Ledger.Message item) { return get(entry("note", item)); }
    String category(Ledger.Message item) { return get(entry("category", item)); }

    DailyLedger annotate(Ledger.Message item, String note, String tags, String category) {
        return with(entry("note", item), note.trim()).with(entry("tags", item), tags.trim())
            .with(entry("category", item), category.trim());
    }

    Map<String, BigDecimal> allocations(FinanceAdjustments adjustments, Ledger.Message message) {
        var normal = adjustments.allocations(message);
        String custom = category(message);
        if (custom.isEmpty() && !message.hasSplit() && message.categoryOverride == null) {
            String vendor = key(CategoryReview.merchant(message.body));
            String since = get("merchantdate:" + vendor);
            if (!vendor.isEmpty() && !since.isEmpty() && message.date >= Long.parseLong(since)) custom = get("merchant:" + vendor);
        }
        return normal.isEmpty() || custom.isEmpty() ? normal : Collections.singletonMap(custom, Ledger.total(normal));
    }

    List<String> categories() {
        var categories = new LinkedHashSet<>(Arrays.asList(Ledger.CATEGORIES));
        categories.addAll(TripCategory.OPTIONS);
        var custom = new TreeSet<String>();
        for (String key : values.stringPropertyNames()) if (key.startsWith("name:")) custom.add(get(key));
        categories.addAll(custom);
        categories.removeIf(id -> !"Other".equals(id) && "1".equals(get("hidecat:" + id)));
        return new ArrayList<>(categories);
    }

    List<String> hiddenCategories() {
        var hidden = new ArrayList<String>();
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("hidecat:") && "1".equals(get(key))) {
                hidden.add(key.substring("hidecat:".length()));
            }
        }
        Collections.sort(hidden);
        return hidden;
    }

    DailyLedger restoreHiddenCategories() {
        var updated = new Properties();
        updated.putAll(values);
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("hidecat:")) updated.remove(key);
        }
        return new DailyLedger(updated);
    }

    DailyLedger reassignCategory(String fromId, String toId, List<Ledger.Message> messages,
                                 FinanceAdjustments adjusted, boolean removeSource) {
        if (fromId == null || toId == null || fromId.equals(toId) || !categories().contains(toId)) {
            throw new IllegalArgumentException("Choose a different target category.");
        }
        var updated = new Properties();
        updated.putAll(values);
        for (String key : values.stringPropertyNames()) {
            String val = get(key);
            if (key.startsWith("category:") && fromId.equals(val)) {
                updated.setProperty(key, toId);
            } else if (key.startsWith("merchant:") && fromId.equals(val)) {
                updated.setProperty(key, toId);
            } else if (key.startsWith("budget:") && key.endsWith(":" + fromId)) {
                String prefix = key.substring(0, key.length() - fromId.length());
                long fromAmt = number(val);
                long toAmt = number(updated.getProperty(prefix + toId, "0"));
                if (fromAmt + toAmt > 0) updated.setProperty(prefix + toId, Long.toString(fromAmt + toAmt));
                updated.remove(key);
            }
        }
        if (messages != null && adjusted != null) {
            for (var m : messages) {
                if (m.hasSplit()) continue;
                var parts = allocations(adjusted, m);
                if (parts.containsKey(fromId) && parts.size() == 1) {
                    updated.setProperty(entry("category", m), toId);
                }
            }
        }
        if (removeSource && !"Other".equals(fromId)) {
            updated.remove("label:" + fromId);
            boolean wasCustom = false;
            for (String key : values.stringPropertyNames()) {
                if (key.startsWith("name:") && fromId.equals(get(key))) {
                    updated.remove(key);
                    wasCustom = true;
                }
            }
            if (!wasCustom) updated.setProperty("hidecat:" + fromId, "1");
        }
        return new DailyLedger(updated);
    }

    String displayName(String id) {
        String alias = get("label:" + id);
        return alias.isEmpty() ? id : alias;
    }

    DailyLedger renameCategory(String id, String name) {
        if (!categories().contains(id)) throw new IllegalArgumentException("Category no longer exists.");
        String cleaned = Trip.cleanName(name);
        validateName(cleaned, id);
        return with("label:" + id, cleaned.equals(id) ? "" : cleaned);
    }

    private void validateName(String name, String except) {
        if (name.isEmpty() || name.length() > 40 || name.equalsIgnoreCase(Ledger.EXCLUDED))
            throw new IllegalArgumentException("Enter a category name between 1 and 40 characters.");
        for (String id : categories()) {
            if (!id.equals(except) && (id.equalsIgnoreCase(name) || displayName(id).equalsIgnoreCase(name)))
                throw new IllegalArgumentException("That category already exists.");
        }
    }

    DailyLedger addCategory(String name) {
        name = Trip.cleanName(name);
        validateName(name, null);
        return with("name:" + key(name), name);
    }

    long budget(YearMonth month, String category) { return number(get("budget:" + month + ":" + category)); }

    boolean hasAnyBudget(String category) {
        String suffix = ":" + category;
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("budget:") && key.endsWith(suffix) && number(get(key)) > 0) return true;
        }
        return false;
    }

    static boolean isDefaultUsualCategory(String name) {
        if (name == null) return false;
        return switch (key(name)) {
            case "household", "households", "utilities", "utils", "loans & emis", "emi", "emis",
                 "petrol", "food", "entertainment", "education", "subscriptions", "subscription", "other" -> true;
            default -> false;
        };
    }
    DailyLedger budget(YearMonth month, String category, long paise) {
        if (paise < 0) throw new IllegalArgumentException("Budget must be zero or above.");
        return with("budget:" + month + ":" + category, paise == 0 ? "" : Long.toString(paise));
    }

    long number(String value) {
        try { return Long.parseLong(value); } catch (NumberFormatException invalid) { return 0; }
    }

    boolean on(String type, String id) { return "1".equals(get(type + ":" + id)); }

    DailyLedger toggle(String type, String id) {
        return with(type + ":" + id, on(type, id) ? "0" : "1");
    }

    boolean unread(Ledger.Message item) { return item.type == 1 && !on("read", CategoryReview.fingerprint(item)); }
}
