package app.smsworkbench;

import java.util.Locale;
import java.util.regex.Pattern;

/** Normalizes DLT-prefixed/suffixed SMS sender headers into a stable bank key. */
final class SenderHeader {
    private static final Pattern DLT_PREFIX = Pattern.compile("^[A-Z]{2}-");
    private static final Pattern DLT_SUFFIX = Pattern.compile("-(?:S|T|P|G)$");

    private SenderHeader() {}

    static String normalize(String sender) {
        if (sender == null) return "";
        String clean = sender.trim().toUpperCase(Locale.ROOT);
        if (clean.isEmpty()) return "";
        clean = DLT_PREFIX.matcher(clean).replaceFirst("");
        clean = DLT_SUFFIX.matcher(clean).replaceFirst("");
        return clean;
    }

    static String bankLabel(String sender) {
        String key = normalize(sender);
        if (key.startsWith("HDFCB")) return "HDFC Bank";
        if (key.startsWith("KOTAK")) return "Kotak Mahindra Bank";
        if (key.startsWith("ICICI")) return "ICICI Bank";
        if (key.startsWith("SBI")) return "State Bank of India";
        if (key.startsWith("AXIS")) return "Axis Bank";
        return key.isEmpty() ? "Bank" : key;
    }
}
