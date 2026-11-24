package app.smsworkbench;

import java.math.BigDecimal;
import java.util.regex.Pattern;

final class FinanceSms {
    private static final String NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{2})*,[0-9]{3}|[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,15})(?:\\.[0-9]{1,2})?";
    private static final String CURRENCY = "(?:\\bINR\\b|\\bRs\\.?|₹)\\s*";
    private static final Pattern AMOUNT = pattern(CURRENCY + "(" + NUMBER + ")(?![0-9]|[.,][0-9])");
    private static final Pattern BILL_TOTAL = pattern(
        "\\b(?:total (?:amount )?due|total outstanding|statement balance|bill amount|amount due|total payable)\\s*[:=-]?\\s*" + CURRENCY + "(" + NUMBER + ")(?![0-9]|[.,][0-9])");
    private static final Pattern CONTEXT = pattern(
        "\\b(a/c|acct|account|card|upi|txn|transaction|debited|credited|neft|imps|rtgs|atm|autopay|e-mandate|fastag|electricity bill|emi|due date|amount due)\\b");
    private static final Pattern UNSUCCESSFUL = pattern(
        "\\b(otp|one[ -]time|verification code|declined|failed|unsuccessful|cancelled|canceled|pending|initiated|how to)\\b");
    private static final Pattern BILL = pattern("\\b(due|overdue|statement generated|payment reminder|pay by)\\b");
    private static final Pattern DEBIT = pattern("\\b(debited|spent|paid|purchase[d]?|charged|deducted)\\b");
    private static final Pattern CREDIT = pattern("\\b(credited|received from|deposit(?:ed)?)\\b");
    private static final Pattern REFUND = pattern("\\b(refund(?:ed)?|reversed|reversal|cashback)\\b");
    private static final Pattern TRANSFER = pattern(
        "\\b(transferred to self|self transfer|card payment|payment towards|credit card bill|cash withdrawal|withdrawn|withdrawal|(?:neft|imps|rtgs) transfer|(?:neft|imps|rtgs) to)\\b");
    private static final Pattern FASTAG = pattern("\\bfas[t]?[ -]?tag\\b");
    private static final Pattern TOLL_PLAZA = pattern("\\btoll(?: plaza| fee| charge)\\b|\\bnetc\\b");
    private static final Pattern TOLL_ALERT = pattern("\\b(debited|deducted|paid|charged|balance|crossed|transaction|amount|vehicle|fee|fare|plaza|recharg(?:e|ed)|top[ -]?up)\\b");
    private static final Pattern TOLL_CHARGE = pattern("\\b(toll|plaza|fare|fee|charged|deducted|debited|paid)\\b");
    private static final Pattern TOLL_TOPUP = pattern("\\b(recharg(?:e|ed)|top[ -]?up|wallet loaded|added to wallet)\\b");
    private static final Pattern TOLL_AMOUNT = pattern("\\b(?:toll(?: charge| fee| amount)?|fare|fee|debited amount)\\s*(?:[:=-]\\s*(?:" + CURRENCY + ")?|" + CURRENCY + ")(" + NUMBER + ")(?![0-9]|[.,][0-9])");
    private static final Pattern TRAILING_BALANCE = pattern("\\b(balance|bal|available limit|avl limit|avail(?:able)? credit)\\b");

    enum Kind {
        EXPENSE("Expense"), CREDIT("Credit"), REFUND("Refund"), TRANSFER("Transfer or withdrawal"), BILL("Bill notice");
        final String label;

        Kind(String label) { this.label = label; }
    }

    static final class Transaction {
        final Kind kind;
        final BigDecimal amount;

        Transaction(Kind kind, BigDecimal amount) {
            this.kind = kind;
            this.amount = amount;
        }
    }

    static boolean isTollAlert(String body) {
        return TOLL_ALERT.matcher(body).find()
            && (FASTAG.matcher(body).find() || (TOLL_PLAZA.matcher(body).find() && AMOUNT.matcher(body).find()));
    }

    static Transaction parse(int messageType, String body) {
        if (messageType != 1 || OtpCode.isOtp(body) || UNSUCCESSFUL.matcher(body).find()) return null;
        boolean toll = isTollAlert(body);
        if (!toll && !CONTEXT.matcher(body).find()) return null;
        boolean debit = DEBIT.matcher(body).find();
        boolean credit = CREDIT.matcher(body).find();
        Kind kind;
        if (REFUND.matcher(body).find() && (credit || !debit)) kind = Kind.REFUND;
        else if (toll && TOLL_TOPUP.matcher(body).find()) kind = Kind.TRANSFER;
        else if (toll && !credit && (debit || TOLL_AMOUNT.matcher(body).find() || TOLL_PLAZA.matcher(body).find() && TOLL_CHARGE.matcher(body).find())) kind = Kind.EXPENSE;
        else if (BILL.matcher(body).find() && !debit && !credit) kind = Kind.BILL;
        else if (TRANSFER.matcher(body).find() && !credit) kind = Kind.TRANSFER;
        else if (credit && !debit) kind = Kind.CREDIT;
        else if (debit && !credit && !BILL.matcher(body).find() && !REFUND.matcher(body).find()) kind = Kind.EXPENSE;
        else return null;

        if (kind == Kind.BILL) {
            var total = BILL_TOTAL.matcher(body);
            if (total.find()) return transaction(kind, total.group(1));
        }
        if (toll && kind == Kind.EXPENSE) {
            var fare = TOLL_AMOUNT.matcher(body);
            if (fare.find()) return transaction(kind, fare.group(1));
        }
        var amounts = AMOUNT.matcher(body);
        if (!amounts.find()) return null;
        if (toll && TRAILING_BALANCE.matcher(body.substring(0, amounts.start())).find()) return null;
        String amount = amounts.group(1);
        int end = amounts.end();
        if (amounts.find() && !TRAILING_BALANCE.matcher(body.substring(end, amounts.start())).find()) return null;
        return transaction(kind, amount);
    }

    private static Transaction transaction(Kind kind, String text) {
        BigDecimal amount = new BigDecimal(text.replace(",", ""));
        return amount.signum() > 0 ? new Transaction(kind, amount) : null;
    }

    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE);
    }
}
