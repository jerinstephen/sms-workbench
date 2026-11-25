package app.smsworkbench;

import java.util.regex.Pattern;

record TransactionParties(String from, String to) {
    private static final Pattern NAMED_PAYER = Pattern.compile(
        "(?im)\\b(?:from|(?:credited|sent|paid) by)[ \\t]+([\\p{L}][\\p{L} .’'-]{1,60}?)"
        + "(?=[ \\t]+(?:via|on|ref(?:erence)?|upi|to|avl|available|a/c|acct|account|card|utr|rrn)\\b|[.\\r\\n,;]|$)");
    private static final Pattern CARD = Pattern.compile(
        "(?i)\\b((?:credit |debit )?card|cc)(?:\\s+(?:no\\.?|number|ending(?: in)?))?"
        + "[\\s:#.-]*[x*]*[ -]*(\\d{4,19})(?!\\d)");
    private static final Pattern GENERIC = Pattern.compile(
        "(?i)^(?:your(?:\\s+.*)?|bank|the bank|account|a|you|self|sender|payer|remitter|unknown|upi)$");

    static boolean hasCardDetails(String body) { return CARD.matcher(body).find(); }

    static TransactionParties from(Ledger.Message message, boolean incoming) {
        String account = BankBalances.accountLabel(message);
        if (account.isEmpty()) {
            var card = CARD.matcher(message.body);
            if (card.find()) {
                String digits = card.group(2);
                account = "Card · •••• " + digits.substring(digits.length() - 4);
            }
        }
        return incoming ? new TransactionParties(namedPayer(message.body), account)
            : new TransactionParties(account, CategoryReview.merchant(message.body));
    }

    private static String namedPayer(String sms) {
        var payer = NAMED_PAYER.matcher(sms);
        if (!payer.find()) return "";
        String candidate = payer.group(1).trim();
        return GENERIC.matcher(candidate).matches() ? "" : candidate;
    }

    String fromLabel() { return from.isEmpty() ? "Unknown" : from; }

    String toLabel() { return to.isEmpty() ? "Unknown" : to; }
}
