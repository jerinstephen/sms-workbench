package app.smsworkbench;

import java.util.regex.Pattern;

record TransactionParties(String from, String to) {
    private static final Pattern NAMED_PAYER = Pattern.compile(
        "(?im)\\b(?:from|(?:credited|sent|paid) by)[ \\t]+([\\p{L}][\\p{L} .’'-]{1,60}?)"
        + "(?=[ \\t]+(?:via|on|ref(?:erence)?|upi|to|avl|available|a/c|acct|account|card|utr|rrn)\\b|[.\\r\\n,;]|$)");
    private static final Pattern CARD = Pattern.compile(
        "(?i)\\b((?:credit |debit )?card|cc)(?:\\s+(?:no\\.?|number|a/c|acct|account|ending(?:\\s+(?:in|with))?))?"
        + "[\\s:#.-]*(?:(?:[x*]+|\\d{2,6}[x*]+)[\\s*xX.-]*)*[x*]*[ -]*(\\d{4,19})(?![A-Za-z0-9._-]*@|\\d)");
    private static final Pattern GENERIC = Pattern.compile(
        "(?i)^(?:your(?:\\s+.*)?|bank|the bank|account|a|you|self|sender|payer|remitter|unknown|upi)$");

    static boolean hasCardDetails(String body) { return CARD.matcher(body).find(); }

    static String cardSuffix(String body) {
        var card = CARD.matcher(body);
        if (!card.find()) return "";
        String digits = card.group(2);
        return digits.substring(digits.length() - 4);
    }

    static TransactionParties from(Ledger.Message message, boolean incoming) {
        String account = BankBalances.accountLabel(message);
        if (account.isEmpty()) {
            String suffix = cardSuffix(message.body);
            if (!suffix.isEmpty()) account = "Card · •••• " + suffix;
        }
        return incoming ? new TransactionParties(namedPayer(message.body), account)
            : new TransactionParties(account, CategoryReview.merchant(message));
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
