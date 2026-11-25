package app.smsworkbench;

import java.util.regex.Pattern;
import java.util.ArrayList;

final class AlertDetails {
    private static final Pattern ACCOUNT = Pattern.compile("(?i)\\b(a/c|acct|account|(?:credit |debit )?card)(?:\\s+(?:no\\.?|number|ending(?: in)?|xx))?[\\s:#.-]*(?:[x*]+[- ]*)?([0-9]{4,19})(?![0-9])");
    private static final Pattern BANK = Pattern.compile("(?i)\\b(HDFC|ICICI|Axis|SBI|Kotak|IDFC First|Canara|Indian Bank|Bank of Baroda)(?: Bank)?\\b");
    private static final Pattern BALANCE = Pattern.compile("(?i)\\b(?:avl|avail(?:able)?|closing|current|remaining)\\.?\\s*(?:a/c\\s*)?bal(?:ance)?\\.?[ :.-]*(?:INR|Rs\\.?|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)");
    private static final Pattern REFERENCE = Pattern.compile("(?i)\\b(?:ref(?:erence)?(?:\\s*(?:no|id))?|utr|rrn)\\.?[ :#-]*([0-9]{6,22})\\b");
    private static final Pattern PAYER = Pattern.compile("(?im)\\bfrom[ \\t]+([\\p{L}][\\p{L} .'-]{1,60}?)(?=\\s+(?:via|on|ref|upi|to|avl|a/c|account)\\b|[.\\r\\n]|$)");
    final String heading, compact, expanded;
    AlertDetails(FinanceSms.Transaction tx, String message, String sender) {
        var bankMatch = BANK.matcher(message);
        String bank = bankMatch.find() ? bankMatch.group(1) : sender.toUpperCase(java.util.Locale.ROOT).contains("HDFC") ? "HDFC" : "";
        if (bank.equalsIgnoreCase("HDFC") || bank.equalsIgnoreCase("ICICI")) bank = bank.toUpperCase(java.util.Locale.ROOT) + " Bank";
        var account = ACCOUNT.matcher(message);
        String accountName = bank;
        if (account.find()) {
            String digits = account.group(2);
            accountName = (bank + (account.group(1).toLowerCase(java.util.Locale.ROOT).contains("card") ? " Card" : " A/c")
                + " XX" + digits.substring(digits.length() - 4)).trim();
        }
        heading = accountName.isEmpty() ? tx.kind.label : accountName;
        boolean incoming = tx.kind == FinanceSms.Kind.CREDIT || tx.kind == FinanceSms.Kind.REFUND;
        var payer = PAYER.matcher(message);
        String party = incoming ? (payer.find() ? payer.group(1).trim() : "") : CategoryReview.merchant(message);
        if (!bank.isEmpty() && (bank.equalsIgnoreCase(party) || bank.equalsIgnoreCase(party + " Bank"))) party = "";
        String method = FinanceSms.isTollAlert(message) ? "FASTag" : Trip.classify(message).label;
        var lines = new ArrayList<String>();
        if (!party.isEmpty()) lines.add((incoming ? "From " : "To ") + party);
        if (!method.equals("Unknown")) lines.add(method);
        compact = lines.isEmpty() ? tx.kind.label : String.join(" · ", lines);
        lines.clear();
        lines.add(tx.kind.label.equals(compact) ? compact : tx.kind.label + " · " + compact);
        var balance = BALANCE.matcher(message);
        if (balance.find()) lines.add("Available balance  ₹" + balance.group(1));
        var ref = REFERENCE.matcher(message);
        if (ref.find()) lines.add("Reference  " + ref.group(1));
        expanded = String.join("\n", lines);
    }
}
