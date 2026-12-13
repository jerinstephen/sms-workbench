package app.smsworkbench;

import java.time.ZoneId;
import java.util.*;

final class ParsedSmsIndex {
    static final int PARSER_VERSION = 9;

    record Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
               int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
               String category, String merchant, Long balancePaise, boolean balanceDailyReport,
               String categorySource, String confidence, String merchantDisplay,
               String flowType, String flowTypeSource, String pairedTransactionId,
               long effectiveSpendPaise, Long heldUntil, String note, String tripTag,
               String accountLabel) {
        Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
                int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
                String category, String merchant, Long balancePaise, boolean balanceDailyReport) {
            this(fingerprint, date, type, financial, parserVersion, rulesVersion, kind, amountPaise,
                method, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDailyReport,
                null, null, null,
                defaultFlowType(kind, category), FlowTypeSource.AUTO.name(), null,
                defaultSpendPaise(kind, amountPaise, category), null, null, null, null);
        }

        Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
                int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
                String category, String merchant, Long balancePaise, boolean balanceDailyReport,
                String categorySource, String confidence) {
            this(fingerprint, date, type, financial, parserVersion, rulesVersion, kind, amountPaise,
                method, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDailyReport,
                categorySource, confidence, null,
                defaultFlowType(kind, category), FlowTypeSource.AUTO.name(), null,
                defaultSpendPaise(kind, amountPaise, category), null, null, null, null);
        }

        Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
                int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
                String category, String merchant, Long balancePaise, boolean balanceDailyReport,
                String categorySource, String confidence, String merchantDisplay) {
            this(fingerprint, date, type, financial, parserVersion, rulesVersion, kind, amountPaise,
                method, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDailyReport,
                categorySource, confidence, merchantDisplay,
                defaultFlowType(kind, category), FlowTypeSource.AUTO.name(), null,
                defaultSpendPaise(kind, amountPaise, category), null, null, null, null);
        }

        Row(String fingerprint, long date, int type, boolean financial, int parserVersion, int rulesVersion,
                int kind, long amountPaise, String method, String bank, String cardLast4, boolean creditCard,
                String category, String merchant, Long balancePaise, boolean balanceDailyReport,
                String categorySource, String confidence, String merchantDisplay,
                String flowType, String flowTypeSource, String pairedTransactionId,
                long effectiveSpendPaise, Long heldUntil, String note, String tripTag) {
            this(fingerprint, date, type, financial, parserVersion, rulesVersion, kind, amountPaise,
                method, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDailyReport,
                categorySource, confidence, merchantDisplay, flowType, flowTypeSource, pairedTransactionId,
                effectiveSpendPaise, heldUntil, note, tripTag, null);
        }

        boolean countsAsSpend(long nowMs) {
            return financial
                && FlowType.SPEND.name().equals(flowType)
                && effectiveSpendPaise > 0L
                && (heldUntil == null || nowMs >= heldUntil);
        }

        private static String defaultFlowType(int kind, String category) {
            if (Ledger.EXCLUDED.equals(category)) return FlowType.EXCLUDED.name();
            return switch (kind) {
                case 1 -> FlowType.SPEND.name();
                case 2, 3 -> FlowType.INCOME.name();
                case 4 -> FlowType.TRANSFER.name();
                default -> FlowType.EXCLUDED.name();
            };
        }

        private static long defaultSpendPaise(int kind, long amountPaise, String category) {
            return kind == 1 && !Ledger.EXCLUDED.equals(category) ? Math.max(0L, amountPaise) : 0L;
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
            for (var key : new TreeSet<>(daily.keys())) {
                if (key.startsWith("teach-rule:") || key.startsWith("merchant:") || key.startsWith("category:") || key.startsWith("merchantdate:")
                        || key.startsWith("split:") || key.startsWith("people:") || key.startsWith("exclude:")
                        || key.startsWith("cardpayacct:") || key.startsWith("flow:") || key.startsWith("flowsrc:")
                        || key.startsWith("flowpair:") || key.startsWith("flowdismiss:") || key.startsWith("payeerule:")
                        || key.startsWith("triptag:") || key.startsWith("note:") || key.startsWith("tags:")
                        || key.startsWith("review:") || key.equals("self_ids")) {
                    hash = 31 * hash + key.hashCode();
                    hash = 31 * hash + daily.get(key).hashCode();
                }
            }
        }
        var safeAdj = adjusted != null ? adjusted : FinanceAdjustments.EMPTY;
        hash = 31 * hash + safeAdj.repayments().hashCode();
        hash = 31 * hash + safeAdj.duplicates().hashCode();
        hash = 31 * hash + safeAdj.refunds().hashCode();
        hash = 31 * hash + safeAdj.paymentMethods().hashCode();
        return hash;
    }

    static boolean isFinancial(Ledger.Message message) {
        if (message == null) return false;
        if (message.type == StatementCsv.TYPE || message.type == ManualCash.TYPE) return true;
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
        return parse(m, daily, adjusted, zone, parserVersion, rulesVersion, dictionary, autoEnabled, null);
    }

    static Row parse(Ledger.Message m, DailyLedger daily, FinanceAdjustments adjusted,
                     ZoneId zone, int parserVersion, int rulesVersion,
                     Map<String, String> dictionary, boolean autoEnabled,
                     SpendingLedger.ResolvedRow resolved) {
        String fp = m.fingerprint();
        boolean financial = isFinancial(m);
        if (!financial) {
            return new Row(fp, m.date, m.type, false, parserVersion, rulesVersion,
                0, 0L, "", null, null, false, null, null, null, false, null, null, null,
                FlowType.EXCLUDED.name(), FlowTypeSource.AUTO.name(), null, 0L, null, null, null, null);
        }
        var tx = m.transaction();
        int kind = tx == null ? 0 : (tx.kind == FinanceSms.Kind.EXPENSE ? 1
            : tx.kind == FinanceSms.Kind.CREDIT ? 2
            : tx.kind == FinanceSms.Kind.REFUND ? 3
            : tx.kind == FinanceSms.Kind.TRANSFER ? 4 : 5);
        long amountPaise = tx == null ? 0L : CategorySplit.paise(tx.amount);
        var method = adjusted == null ? Trip.Method.UNKNOWN : adjusted.method(m);
        String methodName = resolved != null ? resolved.methodName() : (method == null ? "" : method.name());
        String bank = resolved != null ? resolved.bank() : BankBalances.bankFor(m);
        String cardLast4 = resolved != null ? resolved.accountSuffix() : null;
        boolean creditCard = resolved != null && resolved.creditCard();
        if (resolved == null && TransactionParties.hasCardDetails(m.body)) {
            cardLast4 = TransactionParties.cardSuffix(m.body);
            creditCard = CardAccounts.isCreditCard(m.body) && !CardAccounts.isDebitCard(m.body);
        }
        String category;
        String catSource;
        String confidence;
        if (resolved != null) {
            category = resolved.category();
            catSource = resolved.categorySource();
            confidence = resolved.confidence();
        } else {
            var catResult = AutoCategorizer.classify(m, daily, dictionary, autoEnabled);
            category = catResult.applied() ? catResult.category() : null;
            catSource = catResult.source();
            confidence = catResult.confidence();
        }
        String merchantDisplay = resolved != null ? resolved.merchantDisplay() : CategoryReview.merchant(m);
        String merchant = resolved != null ? resolved.merchantKey() : DailyLedger.key(merchantDisplay);
        Long balancePaise = null;
        boolean balanceDaily = false;
        if (bank != null) {
            var hist = BankBalances.history(Collections.singletonList(m), zone);
            if (!hist.isEmpty() && hist.get(0).latest() != null) {
                balancePaise = CategorySplit.paise(hist.get(0).latest().amount());
                balanceDaily = hist.get(0).latest().dailyReport();
            }
        }
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        String flowType;
        String flowSource;
        String pairedId;
        long effectiveSpendPaise;
        Long heldUntil;
        String note;
        String tripTag;
        if (resolved != null) {
            flowType = resolved.flowType().name();
            flowSource = resolved.flowTypeSource().name();
            pairedId = resolved.pairedTransactionId();
            effectiveSpendPaise = resolved.effectiveSpendPaise();
            heldUntil = resolved.heldUntilMs();
            note = resolved.note();
            tripTag = resolved.tripTag();
        } else {
            FlowType ft = safeDaily.flowType(m);
            flowType = ft.name();
            flowSource = safeDaily.flowTypeSource(m).name();
            String pair = safeDaily.get("flowpair:" + fp);
            pairedId = pair.isEmpty() ? null : pair;
            effectiveSpendPaise = ft == FlowType.SPEND ? CategorySplit.paise(
                Ledger.total(safeDaily.allocations(adjusted == null ? FinanceAdjustments.EMPTY : adjusted, m))) : 0L;
            heldUntil = null;
            String n = safeDaily.note(m);
            note = n.isEmpty() ? null : n;
            String tag = safeDaily.get("triptag:" + fp);
            if (tag.isEmpty()) tag = safeDaily.tags(m);
            tripTag = tag.isEmpty() ? null : tag;
        }
        String rawAccountLabel = BankBalances.accountLabel(m, daily);
        String accountLabel = rawAccountLabel == null || rawAccountLabel.isEmpty() ? null : rawAccountLabel;
        long effectiveMs = financial ? Trip.effectiveMs(m, zone) : m.date;
        return new Row(fp, effectiveMs, m.type, true, parserVersion, rulesVersion,
            kind, amountPaise, methodName, bank, cardLast4, creditCard, category, merchant, balancePaise, balanceDaily,
            catSource, confidence, merchantDisplay,
            flowType, flowSource, pairedId, effectiveSpendPaise, heldUntil, note, tripTag, accountLabel);
    }
}
