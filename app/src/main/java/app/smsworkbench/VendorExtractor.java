package app.smsworkbench;

import java.util.Locale;
import java.util.regex.Pattern;

/** Extracts the real payee/merchant from Indian bank and card SMS bodies. */
final class VendorExtractor {
    enum Kind { NAME, VPA, ATM, ACCOUNT_ONLY, CARD_PAYMENT, UNKNOWN }
    record Payee(Kind kind, String name) {}

    // 5. Card bill payment
    private static final Pattern CARD_PAY_PHRASE = Pattern.compile(
        "(?i)\\b(?:for\\s*:\\s*credit\\s+card\\s+payment|payment\\s+of\\s+(?:rs\\.?|inr|₹)?\\s*[0-9,.]+\\s+received\\s+towards\\s+(?:your\\s+)?credit\\s+card)\\b");

    // 1. HDFC multi-line UPI: Sent Rs.X \n From ... \n To <NAME> \n On dd/mm/yy
    private static final Pattern HDFC_MULTI_TO = Pattern.compile(
        "(?im)^\\s*to[ \\t]+([^\\r\\n]{2,80})\\s*(?:\\r?\\n|$)");

    // 2. VPA debit: to VPA <id>@<handle>
    private static final Pattern TO_VPA = Pattern.compile(
        "(?i)\\bto\\s+vpa\\s+([A-Za-z0-9._-]+)@[A-Za-z0-9._-]+");

    // 3. Account-to-account transfer: to A/c **5678
    private static final Pattern TO_ACCOUNT = Pattern.compile(
        "(?i)\\bto\\s+(?:a/c|acct|account)\\s*(?:no\\.?\\s*)?[x*]*\\d{3,19}");

    // 4. Kotak UPI: Sent Rs.X from Kotak Bank AC X1234 to <vpa> on dd-mm-yy
    private static final Pattern KOTAK_TO_VPA = Pattern.compile(
        "(?i)\\bfrom\\s+kotak\\s+bank\\s+ac\\s+[x*0-9]+\\s+to\\s+([A-Za-z0-9._-]+)@[A-Za-z0-9._-]+");

    // 6. ATM withdrawal
    private static final Pattern ATM_AT = Pattern.compile(
        "(?i)\\bwithdrawn\\b[^\\r\\n]{0,120}?\\bat\\s+([^,;\\r\\n]{2,70}?)(?=\\s+on\\b|\\s+ref\\b|[.\\r\\n,;]|$)");

    // 7. Mandate: towards <PAYEE> / <ref> with UMRN
    private static final Pattern MANDATE_TOWARDS = Pattern.compile(
        "(?i)\\btowards\\s+([^/;\\r\\n]{2,70}?)(?=\\s*/\\s*[^\\r\\n]*\\bumrn\\b|\\s+with\\s+umrn\\b)");

    // 8. Card mandate: from HDFC Bank Card 1234 for <PAYEE> | ID:...
    private static final Pattern CARD_FOR_PIPE = Pattern.compile(
        "(?i)\\bcard\\s+[x*]*\\d{4}\\s+for\\s+([^|\\r\\n]{2,70}?)(?=\\s*\\|\\s*id\\s*:|\\r?\\n|$)");

    // 9. Card / POS spend: ... at <MERCHANT> on ...
    private static final Pattern AT_MERCHANT = Pattern.compile(
        "(?i)\\bat\\s+([^,;\\r\\n]{2,80}?)(?=\\s+on\\b|\\s+ref\\b|\\s+via\\b|\\s+avl\\b|\\s+bal\\b|[.\\r\\n]|$)");

    // 10. Generic UPI/debit to named payee: ... to <NAME>
    private static final Pattern TO_NAMED_PAYEE = Pattern.compile(
        "(?i)\\b(?:via\\s+upi\\s+to|upi\\s+to)\\s+([^,;\\r\\n]{2,70}?)(?=\\s+on\\b|\\s+ref\\b|\\s*\\(|[.\\r\\n]|$)");

    private static final Pattern SENSITIVE = Pattern.compile(
        "(?i)(?:\\b(?:https?://|www\\.)\\S+|\\b(?:rs\\.?|inr)\\s*[0-9,.]+|₹\\s*[0-9,.]+|\\b(?:a/c|acct|account|ref|utr|rrn|umrn)\\s*[:#-]?\\s*[x*0-9]+|\\b\\d{4,}\\b|\\S*@\\S*)");
    private static final Pattern TRAILING_STOP = Pattern.compile(
        "(?i)\\s+(?:on|via|using|ref|utr|rrn|avl|bal|not|if|call|sms|with|for)\\s*$");
    private static final Pattern GENERIC_PAYEE = Pattern.compile(
        "(?i)^(?:your|self|the|a|by|in|from|xx|you|none|na|payment|purchase|transfer)$");

    private VendorExtractor() {}

    static Payee extract(String body) {
        if (body == null || body.trim().isEmpty()) return new Payee(Kind.UNKNOWN, "");
        if (FinanceSms.cardPayment(body) || CARD_PAY_PHRASE.matcher(body).find()) {
            return new Payee(Kind.CARD_PAYMENT, "Card Bill Payment");
        }
        var mVpa = TO_VPA.matcher(body);
        if (mVpa.find()) {
            return new Payee(Kind.VPA, mVpa.group(1).toLowerCase(Locale.ROOT).trim());
        }
        var mKotak = KOTAK_TO_VPA.matcher(body);
        if (mKotak.find()) {
            return new Payee(Kind.VPA, mKotak.group(1).toLowerCase(Locale.ROOT).trim());
        }
        if (TO_ACCOUNT.matcher(body).find()) {
            return new Payee(Kind.ACCOUNT_ONLY, "");
        }
        var mAtm = ATM_AT.matcher(body);
        if (mAtm.find()) {
            String loc = cleanName(mAtm.group(1));
            if (!loc.isEmpty()) return new Payee(Kind.ATM, "ATM: " + loc);
        }
        var mMandate = MANDATE_TOWARDS.matcher(body);
        if (mMandate.find()) {
            String name = cleanName(mMandate.group(1));
            if (!name.isEmpty()) return new Payee(Kind.NAME, name);
        }
        var mCardFor = CARD_FOR_PIPE.matcher(body);
        if (mCardFor.find()) {
            String name = cleanName(mCardFor.group(1));
            if (!name.isEmpty()) return new Payee(Kind.NAME, name);
        }
        var mHdfcTo = HDFC_MULTI_TO.matcher(body);
        if (mHdfcTo.find()) {
            String name = cleanName(mHdfcTo.group(1));
            if (!name.isEmpty()) return new Payee(Kind.NAME, name);
        }
        var mAt = AT_MERCHANT.matcher(body);
        if (mAt.find()) {
            String name = cleanName(mAt.group(1));
            if (!name.isEmpty()) return new Payee(Kind.NAME, name);
        }
        var mToName = TO_NAMED_PAYEE.matcher(body);
        if (mToName.find()) {
            String name = cleanName(mToName.group(1));
            if (!name.isEmpty()) return new Payee(Kind.NAME, name);
        }
        return new Payee(Kind.UNKNOWN, "");
    }

    static String cleanName(String raw) {
        if (raw == null) return "";
        String s = SENSITIVE.matcher(raw).replaceAll(" ");
        s = s.replaceAll("^[._*\\s-]+", "");
        s = s.replaceAll("[^\\p{L}0-9 &'.-]", " ");
        s = s.replaceAll("\\s+", " ").trim();
        s = TRAILING_STOP.matcher(s).replaceAll("").trim();
        // Strip trailing single-letter truncated artifacts after a space (e.g. "PVT L")? Keep safe 2+ char words or known tokens
        if (s.length() > 60) s = s.substring(0, 60).trim();
        if (s.length() < 2 || GENERIC_PAYEE.matcher(s).matches()) return "";
        return s;
    }
}
