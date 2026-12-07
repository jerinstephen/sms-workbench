package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;

import java.util.ArrayList;
import java.util.regex.Pattern;

final class BankSmsScope {
    private static final Pattern BALANCE_NOTICE = Pattern.compile(
        "(?i)\\b(?:avl|avail(?:able)?)\\.?\\s+(?:(?:a/c|account)\\s+)?bal(?:ance)?\\b[^\\r\\n]{0,100}(?:INR|Rs\\.?|₹)\\s*-?\\d");

    private static final Pattern MARKETING = Pattern.compile(
        "(?i)\\b(?:promo code|coupon|exclusive offer|limited.time offer|pre.approved|apply now|unsubscribe|shop now)\\b");

    private BankSmsScope() {}

    static boolean mightInclude(int type, String sender, String body) {
        if (type == StatementCsv.TYPE || type == ManualCash.TYPE) return true;
        if (type != 1 || body == null || body.isEmpty() || BankBalances.bankForSender(sender) == null) return false;
        return !OtpCode.isOtp(body) && !MARKETING.matcher(body).find();
    }

    static boolean includes(Ledger.Message message) {
        if (message.type == StatementCsv.TYPE || message.type == ManualCash.TYPE) return message.transaction() != null;
        if (message.type != 1 || BankBalances.bankFor(message) == null || OtpCode.isOtp(message.body)
                || MARKETING.matcher(message.body).find() || "Promotions".equals(Ledger.label(message))) return false;
        return message.transaction() != null || BALANCE_NOTICE.matcher(message.body).find() || CardAccounts.hasBalanceNotice(message.body);
    }

    static Archive.State filter(Archive.State state) {
        var selected = new ArrayList<Ledger.Message>();
        for (var item : state.messages()) if (includes(item)) selected.add(item);
        return new Archive.State(selected, state.deleted());
    }
}
