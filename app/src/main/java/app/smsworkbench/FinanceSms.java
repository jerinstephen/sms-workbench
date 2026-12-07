package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;

import java.math.BigDecimal;
import java.util.regex.Pattern;

final class FinanceSms {
    private static final String NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{2})*,[0-9]{3}|[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,15})(?:\\.[0-9]{1,2})?";
    private static final String CURRENCY = "(?:\\b(?:INR|Rs)\\.?|₹)\\s*[:=]?\\s*";
    private static final Pattern AMOUNT = pattern(CURRENCY + "(" + NUMBER + ")(?![0-9]|[.,][0-9])");
    private static final Pattern BILL_TOTAL = pattern(
        "\\b(?:total (?:amount )?due|total outstanding|statement balance|bill amount|amount due|total payable)\\s*[:=-]?\\s*" + CURRENCY + "(" + NUMBER + ")(?![0-9]|[.,][0-9])");
    private static final Pattern CONTEXT = pattern(
        "\\b(a/c|acct|account|card|upi|txn|transaction|debited|credited|neft|imps|rtgs|atm|autopay|e-mandate|fastag|electricity bill|emi|due date|amount due)\\b");
    private static final Pattern UNSUCCESSFUL = pattern(
        "\\b(otp|one[ -]time|verification code|declined|failed|unsuccessful|cancelled|canceled|pending|initiated|how to)\\b");
    private static final Pattern UPI = pattern("\\b(?:upi|vpa)\\b|(?<![\\w@])[A-Za-z0-9][A-Za-z0-9._-]*@(?:ok(?:axis|sbi|hdfcbank|icici)|ybl|ibl|axl|paytm|apl|upi|pt(?:yes|axis|hdfc|sbi)|icici|hdfcbank|sbi|axisbank|kotak|fbl|idfcbank)\\b");
    // HDFC's compact sent-payment alert puts the payment rail in its fraud-help footer.
    private static final Pattern HDFC_SENT = pattern(
        "^\\s*sent[ \\t]+" + CURRENCY + NUMBER + "[ \\t]*\\r?\\n"
        + "from[ \\t]+hdfc[ \\t]+bank[ \\t]+a/c[ \\t]+[*x-]*[0-9]{2,}[ \\t]*\\r?\\n"
        + "to[ \\t]+[^\\r\\n]{1,96}\\r?\\n"
        + "on[ \\t]+[0-9]{1,2}[/.-][0-9]{1,2}[/.-](?:[0-9]{4}|[0-9]{2})[ \\t]*\\r?\\n"
        + "ref(?:erence)?(?:[ \\t]+no\\.?)?[ \\t]*[:#]?[ \\t]*[0-9]{8,22}(?=\\s|$)");
    private static final Pattern BLOCK_UPI = pattern("\\bblock[ \\t]+upi\\b");
    private static final Pattern OTHER_RAIL = pattern("\\b(?:neft|imps|rtgs)\\b");
    private static final Pattern UPI_OUT = pattern(
        "\\bupi\\s*[/:-]\\s*dr\\b|\\b(?:a/c|acct|account)[^.!?\\r\\n]{0,32}\\bdr\\b"
        + "|\\b(?:sent|transferred)\\s+" + CURRENCY + NUMBER + "[^!?\\r\\n]{0,100}\\bto\\s+\\S"
        + "|" + CURRENCY + NUMBER + "\\s+(?:(?:has\\s+been|was|successfully)\\s+)?(?:sent|transferred)\\b[^!?\\r\\n]{0,100}\\bto\\s+\\S"
        + "|\\bpayment\\s+(?:via\\s+upi\\s+)?(?:of\\s+" + CURRENCY + NUMBER
        + "\\s+)?to\\b[^!?\\r\\n]{0,100}\\b(?:successful|completed)\\b"
        + "|\\bsuccessful\\b[^!?\\r\\n]{0,100}\\bpayment\\s+to\\b");
    private static final Pattern UPI_IN = pattern("\\bupi\\s*[/:-]\\s*cr\\b|\\b(?:a/c|acct|account)[^.!?\\r\\n]{0,32}\\bcr\\b");
    private static final Pattern UPI_PAYEE_CREDIT = pattern("\\bcredited\\s+to\\s+(?:the\\s+)?(?:vpa|upi\\s+id|(?:beneficiary|payee|merchant)(?:'s)?\\s+account)\\b");
    private static final Pattern SUPPORT = pattern("\\b(?:if\\s+(?:(?:this\\s+)?(?:payment|transaction)\\s+(?:was\\s+)?)?not\\s+(?:done|initiated|authori[sz]ed|made)\\b|not\\s+you\\s*\\?|if\\s+you\\s+did\\s+not\\b)");
    private static final Pattern UPI_NON_PAYMENT = pattern("\\b(?:not\\s+successful|unsuccessful|rejected|processing|collect\\s+request|payment\\s+request|request\\s+to\\s+pay|autopay\\s+mandate\\s+(?:created|registered))\\b");
    private static final Pattern TOWARDS = pattern("\\bpayment\\s+towards\\b");
    private static final Pattern BILL = pattern("\\b(due|overdue|statement generated|payment reminder|pay by)\\b");
    private static final Pattern DEBIT = pattern("\\b(debited|spent|paid|purchase[d]?|charged|deducted)\\b");
    private static final Pattern CREDIT = pattern("\\b(credited|received from|deposit(?:ed)?)\\b");
    private static final Pattern REFUND = pattern("\\b(refund(?:ed)?|reversed|reversal|cashback)\\b");
    private static final Pattern TRANSFER = pattern(
        "\\b(transferred to self|self transfer|card payment|payment towards\\s+(?:(?:your|the)\\s+)?(?:credit card|card bill|loan|emi)|credit card bill|cash withdrawal|withdrawn|withdrawal|(?:neft|imps|rtgs) transfer|(?:neft|imps|rtgs) to)\\b");
    private static final Pattern FASTAG = pattern("\\bfas[t]?[ -]?tag\\b");
    private static final Pattern TOLL_PLAZA = pattern("\\btoll(?: plaza| fee| charge)\\b|\\bnetc\\b");
    private static final Pattern TOLL_ALERT = pattern("\\b(debited|deducted|paid|charged|balance|crossed|transaction|amount|vehicle|fee|fare|plaza|recharg(?:e|ed)|top[ -]?up)\\b");
    private static final Pattern TOLL_CHARGE = pattern("\\b(toll|plaza|fare|fee|charged|deducted|debited|paid)\\b");
    private static final Pattern TOLL_TOPUP = pattern("\\b(recharg(?:e|ed)|top[ -]?up|wallet loaded|added to wallet)\\b");
    private static final Pattern TOLL_AMOUNT = pattern("\\b(?:toll(?: charge| fee| amount)?|fare|fee|debited amount)\\s*(?:[:=-]\\s*(?:" + CURRENCY + ")?|" + CURRENCY + ")(" + NUMBER + ")(?![0-9]|[.,][0-9])");
    private static final Pattern TRAILING_BALANCE = pattern("\\b(balance|bal|available limit|avl limit|avail(?:able)? credit|(?:available|avl|avail)\\.?\\s+(?:amount|amt))\\b");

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

    static boolean isUpi(String body) {
        String details = paymentDetails(body);
        return UPI.matcher(details).find()
            || (HDFC_SENT.matcher(details).find() && !OTHER_RAIL.matcher(details).find()
                && BLOCK_UPI.matcher(body).find());
    }

    private static String paymentDetails(String body) {
        var help = SUPPORT.matcher(body);
        return help.find() ? body.substring(0, help.start()) : body;
    }

    private static final Pattern CARD_PAYMENT = pattern("\\b(?:payment (?:of [^;\\n]{1,35} )?(?:received|credited|successful)|received (?:your |a )?payment|paid towards|credited towards|debited [^;\\n]{0,65}towards (?:your )?credit card)\\b");
    static boolean cardPayment(String body) {
        return CardAccounts.isCreditCard(body) && CARD_PAYMENT.matcher(body).find();
    }

    // Future tense is a notice even when an embedded mandate ID looks like a UPI payment.
    private static final Pattern FUTURE_DEBIT = pattern(
        "\\b(?:will\\s+be|(?:is|has\\s+been)\\s+scheduled\\s+to\\s+be|(?:is|has\\s+been)\\s+scheduled\\s+for)\\s+(?:deduct(?:ed|ion)|debit(?:ed)?|charg(?:ed|e))\\b");

    static Transaction parse(int messageType, String body) {
        if (messageType != 1 || OtpCode.isOtp(body) || CardAccounts.isBillOffer(body)) return null;
        if (FUTURE_DEBIT.matcher(body).find()) {
            if (UNSUCCESSFUL.matcher(body).find()) return null;
            var amount = AMOUNT.matcher(body);
            return amount.find() ? transaction(Kind.BILL, amount.group(1)) : null;
        }
        boolean upi = isUpi(body);
        // Bank help footers can contain words such as "initiated" even after a completed debit.
        if (upi) body = paymentDetails(body);
        if (UNSUCCESSFUL.matcher(body).find() || (upi && UPI_NON_PAYMENT.matcher(body).find())) return null;
        boolean toll = isTollAlert(body);
        if (!toll && !upi && !CONTEXT.matcher(body).find()) return null;
        boolean debit = DEBIT.matcher(body).find() || (upi && (UPI_OUT.matcher(body).find() || HDFC_SENT.matcher(body).find()));
        boolean credit = CREDIT.matcher(body).find() || (upi && UPI_IN.matcher(body).find());
        if (upi && debit && !UPI_IN.matcher(body).find() && UPI_PAYEE_CREDIT.matcher(body).find()) {
            credit = CREDIT.matcher(UPI_PAYEE_CREDIT.matcher(body).replaceAll("")).find();
        }
        Kind kind;
        if (cardPayment(body) && !REFUND.matcher(body).find()) kind = Kind.TRANSFER;
        else if (REFUND.matcher(body).find() && (credit || !debit)) kind = Kind.REFUND;
        else if (toll && TOLL_TOPUP.matcher(body).find()) kind = Kind.TRANSFER;
        else if (toll && !credit && (debit || TOLL_AMOUNT.matcher(body).find() || TOLL_PLAZA.matcher(body).find() && TOLL_CHARGE.matcher(body).find())) kind = Kind.EXPENSE;
        else if (BILL.matcher(body).find() && !debit && !credit) kind = Kind.BILL;
        else if (!credit && (TRANSFER.matcher(body).find() || (!upi && TOWARDS.matcher(body).find()))) kind = Kind.TRANSFER;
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

    static Transaction parseUnrecognized(int type,String sender,String body,long date){return TeachingRules.parse(type,sender,body,date);}
    static Transaction parse(int type,String sender,String body,long date){var builtIn=parse(type,body);return builtIn!=null?builtIn:TeachingRules.parse(type,sender,body,date);}

    private static Transaction transaction(Kind kind, String text) {
        BigDecimal amount = new BigDecimal(text.replace(",", ""));
        return amount.signum() > 0 ? new Transaction(kind, amount) : null;
    }

    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE);
    }
}
