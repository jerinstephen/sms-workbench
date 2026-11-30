package app.smsworkbench;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class DirectVendorCategorizer {
    static final int MAX_BATCH_SIZE = 40;
    static final String UNKNOWN = "Unknown";

    private static final Pattern AT_TOKEN = Pattern.compile("\\S*@\\S*");
    private static final Pattern DIGIT_RUN_4_PLUS = Pattern.compile("\\d{4,}");
    private static final Pattern PHONE_PREFIX = Pattern.compile("(?i)\\b(?:\\+?91[-\\s]?)?[6-9]\\d{9}\\b");
    private static final Pattern BANK_HEADER = Pattern.compile(
        "^(?:[A-Z]{2}-[A-Z0-9]{4,9}(?:-[A-Z])?|HDFCBK|HDFCBANK|HDFCBN|ICICIB|ICICIBANK|SBIINB|SBIPSG|AXISBK|AXISBANK|KOTAKB|KOTAK)$");

    record Suggestion(String category, double confidence) {}

    static String sanitizeVendor(String raw) {
        if (raw == null) return "";
        String clean = AT_TOKEN.matcher(raw).replaceAll(" ");
        clean = PHONE_PREFIX.matcher(clean).replaceAll(" ");
        clean = DIGIT_RUN_4_PLUS.matcher(clean).replaceAll(" ");
        clean = clean.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s+", " ").trim();
        if (clean.length() > 40) clean = clean.substring(0, 40).trim();
        return clean;
    }

    static boolean isBankHeaderOnly(String sanitized) {
        if (sanitized == null || sanitized.isEmpty()) return true;
        String upper = sanitized.trim().toUpperCase(Locale.ROOT);
        if (BANK_HEADER.matcher(upper).matches()) return true;
        int letters = 0;
        for (int i = 0; i < upper.length(); i++) {
            if (Character.isLetter(upper.charAt(i))) letters++;
        }
        return letters < 2;
    }

    static List<String> collectVendors(ReviewBatch batch, DailyLedger data, FinanceAdjustments adjusted) {
        var unique = new LinkedHashSet<String>();
        for (var group : batch.groups(data, adjusted)) {
            if (group.merchantUnknown()) continue;
            String rawMerchant = ReviewBatch.merchant(group.latest());
            String vendorKey = DailyLedger.key(rawMerchant);
            if (!vendorKey.isEmpty() && !data.get("merchant:" + vendorKey).isEmpty()) continue;
            boolean hasManual = true;
            for (var item : group.items()) {
                if (data.category(item).isEmpty() && item.categoryOverride == null) {
                    hasManual = false;
                    break;
                }
            }
            if (hasManual) continue;
            String sanitized = sanitizeVendor(group.title());
            if (sanitized.isEmpty() || isBankHeaderOnly(sanitized)) continue;
            unique.add(sanitized);
        }
        return new ArrayList<>(unique);
    }

    static List<List<String>> batches(List<String> vendors) {
        var out = new ArrayList<List<String>>();
        for (int i = 0; i < vendors.size(); i += MAX_BATCH_SIZE) {
            out.add(vendors.subList(i, Math.min(i + MAX_BATCH_SIZE, vendors.size())));
        }
        return out;
    }

    static String buildTestRequestJson(String model) {
        return "{\"model\":" + jsonString(model)
            + ",\"store\":false,\"max_output_tokens\":16,\"input\":\"Reply with OK.\"}";
    }

    static String buildRequestJson(String model, List<String> vendors, List<String> categories) {
        var allowed = new ArrayList<String>();
        for (String cat : categories) {
            if (cat != null && !cat.isEmpty() && !Ledger.EXCLUDED.equals(cat) && !"Other".equals(cat)) {
                allowed.add(cat);
            }
        }
        String instructions = "Categorize each vendor name into one category from the provided categories list, or \"Unknown\" if unsure. "
            + "Respond with valid JSON only, matching: {\"results\":[{\"vendor\":\"string\",\"category\":\"string\",\"confidence\":0.0}]}.";
        var inputObj = new StringBuilder();
        inputObj.append("{\"categories\":[");
        for (int i = 0; i < allowed.size(); i++) {
            if (i > 0) inputObj.append(',');
            inputObj.append(jsonString(allowed.get(i)));
        }
        inputObj.append("],\"vendors\":[");
        for (int i = 0; i < vendors.size(); i++) {
            if (i > 0) inputObj.append(',');
            inputObj.append(jsonString(sanitizeVendor(vendors.get(i))));
        }
        inputObj.append("]}");

        return "{\"model\":" + jsonString(model)
            + ",\"store\":false"
            + ",\"max_output_tokens\":1200"
            + ",\"instructions\":" + jsonString(instructions)
            + ",\"input\":" + jsonString(inputObj.toString())
            + ",\"text\":{\"format\":{\"type\":\"json_object\"}}}";
    }

    static Map<String, Suggestion> parseAndValidateResponse(String responseBody, Set<String> requestedVendors,
                                                            Set<String> allowedCategories) {
        if (responseBody == null || responseBody.trim().isEmpty()) return Collections.emptyMap();
        Object root = new JsonReader(responseBody).parseValue();
        if (!(root instanceof Map<?, ?> map)) return Collections.emptyMap();
        String outputText = extractOutputText(map);
        if (outputText == null || outputText.trim().isEmpty()) return Collections.emptyMap();
        Object parsed = new JsonReader(outputText).parseValue();
        if (!(parsed instanceof Map<?, ?> resultMap)) return Collections.emptyMap();
        Object resultsObj = resultMap.get("results");
        if (!(resultsObj instanceof List<?> list)) return Collections.emptyMap();

        var out = new LinkedHashMap<String, Suggestion>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> entry)) continue;
            Object vObj = entry.get("vendor");
            Object cObj = entry.get("category");
            if (!(vObj instanceof String vendor) || !(cObj instanceof String rawCategory)) continue;
            if (!requestedVendors.contains(vendor)) continue;
            double confidence = entry.get("confidence") instanceof Number n ? n.doubleValue() : 0.0;
            String category = allowedCategories.contains(rawCategory) && !Ledger.EXCLUDED.equals(rawCategory)
                ? rawCategory : UNKNOWN;
            if (!UNKNOWN.equals(category)) {
                out.put(vendor, new Suggestion(category, Math.max(0.0, Math.min(1.0, confidence))));
            }
        }
        return out;
    }

    private static String extractOutputText(Map<?, ?> root) {
        if (root.get("output_text") instanceof String s && !s.isEmpty()) return s;
        if (!(root.get("output") instanceof List<?> output)) return null;
        var sb = new StringBuilder();
        for (Object item : output) {
            if (!(item instanceof Map<?, ?> msg)) continue;
            if (!"message".equals(msg.get("type"))) continue;
            if (!(msg.get("content") instanceof List<?> contents)) continue;
            for (Object c : contents) {
                if (!(c instanceof Map<?, ?> part)) continue;
                if ("output_text".equals(part.get("type")) && part.get("text") instanceof String text) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(text);
                }
            }
        }
        return sb.toString();
    }

    static String jsonString(String value) {
        if (value == null) return "null";
        var sb = new StringBuilder(value.length() + 8);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static final class JsonReader {
        private final String src;
        private int pos;

        JsonReader(String src) { this.src = src; }

        Object parseValue() {
            skipWs();
            if (pos >= src.length()) return null;
            char ch = src.charAt(pos);
            return switch (ch) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't', 'f' -> parseBoolean();
                case 'n' -> parseNull();
                default -> parseNumber();
            };
        }

        private Map<String, Object> parseObject() {
            pos++;
            var map = new LinkedHashMap<String, Object>();
            skipWs();
            if (pos < src.length() && src.charAt(pos) == '}') { pos++; return map; }
            while (pos < src.length()) {
                skipWs();
                if (pos >= src.length() || src.charAt(pos) != '"') break;
                String key = parseString();
                skipWs();
                if (pos < src.length() && src.charAt(pos) == ':') pos++;
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (pos < src.length() && src.charAt(pos) == ',') { pos++; continue; }
                if (pos < src.length() && src.charAt(pos) == '}') { pos++; break; }
                break;
            }
            return map;
        }

        private List<Object> parseArray() {
            pos++;
            var list = new ArrayList<Object>();
            skipWs();
            if (pos < src.length() && src.charAt(pos) == ']') { pos++; return list; }
            while (pos < src.length()) {
                list.add(parseValue());
                skipWs();
                if (pos < src.length() && src.charAt(pos) == ',') { pos++; continue; }
                if (pos < src.length() && src.charAt(pos) == ']') { pos++; break; }
                break;
            }
            return list;
        }

        private String parseString() {
            pos++;
            var sb = new StringBuilder();
            while (pos < src.length()) {
                char ch = src.charAt(pos++);
                if (ch == '"') return sb.toString();
                if (ch == '\\' && pos < src.length()) {
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 <= src.length()) {
                                sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                                pos += 4;
                            }
                        }
                    }
                } else {
                    sb.append(ch);
                }
            }
            return sb.toString();
        }

        private Boolean parseBoolean() {
            if (src.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (src.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            return null;
        }

        private Object parseNull() {
            if (src.startsWith("null", pos)) pos += 4;
            return null;
        }

        private Number parseNumber() {
            int start = pos;
            while (pos < src.length()) {
                char ch = src.charAt(pos);
                if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '+' || ch == '.' || ch == 'e' || ch == 'E') pos++;
                else break;
            }
            String num = src.substring(start, pos);
            if (num.isEmpty()) return null;
            try { return Double.parseDouble(num); } catch (NumberFormatException ignored) { return null; }
        }

        private void skipWs() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }
    }
}
