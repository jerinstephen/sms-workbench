package app.smsworkbench;

import java.time.ZoneId;
import java.util.*;

final class ParsedSmsIndex {
    static final int PARSER_VERSION = 3;

    record Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
               int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
               String category, String merchant, Long balancePaise, boolean balanceDailyReport,
               String categorySource, String confidence, String merchantDisplay) {
        Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
                int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
                String category, String merchant, Long balancePaise, boolean balanceDailyReport) {
            this(fingerprint, date, type, financial, parserVersion, rulesVersion, kind, amountPaise,
                method, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDailyReport, null, null, null);
        }

        Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
                int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
                String category, String merchant, Long balancePaise, boolean balanceDailyReport,
                String categorySource, String confidence) {
            this(fingerprint, date, type, financial, parserVersion, rulesVersion, kind, amountPaise,
                method, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDailyReport,
                categorySource, confidence, null);
        }
    }

    static int rulesVersion(DailyLedger daily, FinanceAdjustments adjusted) {
        return rulesVersion(daily, adjusted, true);
    }

    static int rulesVersion(DailyLedger daily, FinanceAdjustments adjusted, boolean autoEnabled) {
        int hash = 17;
        hash = 31 * hash + AutoCategorizer.version();
        hash = 31 * hash + (autoEnabled ? 1 : 0);
        if (daily != null) {
            for (var key : daily.keys()) {
                if (key.startsWith("merchant:") || key.startsWith("category:") || key.startsWith("budget:")
                        || key.startsWith("split:") || key.startsWith("people:") || key.startsWith("exclude:")
                        || key.startsWith("cardpayacct:")) {
                    hash = 31 * hash + key.hashCode();
                    hash = 31 * hash + daily.get(key).hashCode();
                }
            }
        }
        if (adjusted != null) {
            hash = 31 * hash + adjusted.repayments().hashCode();
        }
        return hash;
    }

    static boolean isFinancial(Ledger.Message message) {
        if (message == null) return false;
        if (message.type == StatementCsv.TYPE) return true;
        if (message.transaction() != null) return true;
        if (CardAccounts.isCreditCard(message.body) || CardAccounts.isBillOffer(message.body)) return true;
        if (BankBalances.bankFor(message) != null && !BankBalances.history(Collections.singletonList(message), ZoneId.systemDefault()).isEmpty()) return true;
        return DueReminder.from(message, DailyLedger.EMPTY) != null;
    }

    static List<Ledger.Message> filterFinancial(List<Ledger.Message> messages) {
        var out = new ArrayList<Ledger.Message>(Math.min(messages.size(), 4096));
        for (var m : messages) {
            if (isFinancial(m)) out.add(m);
        }
        return out;
    }

    static Row parse(Ledger.Message m, DailyLedger daily, FinanceAdjustments adjusted,
                     ZoneId zone, int parserVersion, int rulesVersion) {
        return parse(m, daily, adjusted, zone, parserVersion, rulesVersion, null, true);
    }

    static Row parse(Ledger.Message m, DailyLedger daily, FinanceAdjustments adjusted,
                     ZoneId zone, int parserVersion, int rulesVersion,
                     Map<String, String> dictionary, boolean autoEnabled) {
        String fp = m.fingerprint();
        boolean financial = isFinancial(m);
        if (!financial) {
            return new Row(fp, m.date, m.type, false, parserVersion, rulesVersion,
                0, 0L, "", null, null, false, null, null, null, false, null, null, null);
        }
        var tx = m.transaction();
        int kind = tx == null ? 0 : (tx.kind == FinanceSms.Kind.EXPENSE ? 1
            : tx.kind == FinanceSms.Kind.CREDIT ? 2
            : tx.kind == FinanceSms.Kind.REFUND ? 3
            : tx.kind == FinanceSms.Kind.TRANSFER ? 4 : 5);
        long amountPaise = tx == null ? 0L : CategorySplit.paise(tx.amount);
        var method = adjusted == null ? Trip.Method.UNKNOWN : adjusted.method(m);
        String methodName = method == null ? "" : method.name();
        String bank = BankBalances.bankFor(m);
        String cardLast4 = null;
        boolean creditCard = false;
        if (TransactionParties.hasCardDetails(m.body)) {
            cardLast4 = TransactionParties.cardSuffix(m.body);
            creditCard = CardAccounts.isCreditCard(m.body) && !CardAccounts.isDebitCard(m.body);
        }
        var catResult = AutoCategorizer.classify(m, daily, dictionary, autoEnabled);
        String category = catResult.applied() ? catResult.category() : null;
        String merchantDisplay = CategoryReview.merchant(m);
        String merchant = DailyLedger.key(merchantDisplay);
        Long balancePaise = null;
        boolean balanceDaily = false;
        if (bank != null) {
            var hist = BankBalances.history(Collections.singletonList(m), zone);
            if (!hist.isEmpty() && hist.get(0).latest() != null) {
                balancePaise = CategorySplit.paise(hist.get(0).latest().amount());
                balanceDaily = hist.get(0).latest().dailyReport();
            }
        }
        return new Row(fp, m.date, m.type, true, parserVersion, rulesVersion,
            kind, amountPaise, methodName, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDaily,
            catResult.source(), catResult.confidence(), merchantDisplay);
    }
}
