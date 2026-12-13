package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Pure-JVM preparation for Accounts & Balance History screens.
 * Computes billing cycles, estimated credit, balance trend deltas, and matched transactions off the UI thread.
 */
final class AccountsModel {
    private static final DateTimeFormatter MESSAGE_DATE = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_TITLE = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter AS_OF_FMT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TRANSACTION_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);
    private static final Pattern TRANSFER_METHOD = Pattern.compile("(?i)\\b(?:NEFT|RTGS|IMPS|bank transfer)\\b");

    interface CardPrefReader {
        boolean hidden(CardAccounts.Id id);
        boolean configured(CardAccounts.Id id);
        int closeDay(CardAccounts.Id id);
        int dueDay(CardAccounts.Id id);
        String limit(CardAccounts.Id id);
        String budget(CardAccounts.Id id);
    }

    record MatchedTx(Ledger.Message message, String title, String subtitle, String amountText) {}

    record BankPointRow(String dayText, String amountText) {}

    record BankCard(
        String accountKey,
        String title,
        boolean estimatedMovements,
        String estimateAmountText,
        String timestampText,
        boolean hasDelta,
        String deltaText,
        boolean deltaNegative,
        LocalDate chartFrom,
        LocalDate chartUntil,
        List<BankBalances.Point> chartPoints,
        List<BankPointRow> pointRows,
        List<MatchedTx> recentTransactions
    ) {
        BankCard(
                String title,
                boolean estimatedMovements,
                String estimateAmountText,
                String timestampText,
                boolean hasDelta,
                String deltaText,
                boolean deltaNegative,
                LocalDate chartFrom,
                LocalDate chartUntil,
                List<BankBalances.Point> chartPoints,
                List<BankPointRow> pointRows,
                List<MatchedTx> recentTransactions
        ) {
            this(title, title, estimatedMovements, estimateAmountText, timestampText, hasDelta, deltaText,
                deltaNegative, chartFrom, chartUntil, chartPoints, pointRows, recentTransactions);
        }
    }

    record CardEntry(Ledger.Message message, String title, String whenText, String amountText) {}

    record CardItem(
        CardAccounts.Id id,
        String title,
        String typeSubtitle,
        String detectedPeriodText,
        String detectedSpendText,
        boolean hasAllowance,
        String allowanceValueText,
        String allowanceDetailText,
        boolean noReportedBalances,
        CardAccounts.Balance outstanding,
        CardAccounts.Balance statement,
        String statementLabel,
        String paidSinceText,
        String estRemainingText,
        boolean configuredDue,
        String billDueText,
        boolean hasEstCredit,
        String estCreditDetail,
        String estCreditAmountText,
        boolean estCreditFromSnapshot,
        CardAccounts.Balance available,
        String openingAmountText,
        boolean hasOpening,
        List<CardEntry> repaymentsPreview,
        List<CardEntry> cardActivity,
        String closingText,
        boolean closingPositive
    ) {
        long contentSignature() {
            return Objects.hash(
                id, title, typeSubtitle, detectedPeriodText, detectedSpendText,
                hasAllowance, allowanceValueText, noReportedBalances,
                outstanding, statement, statementLabel, paidSinceText, estRemainingText,
                configuredDue, billDueText, hasEstCredit, estCreditAmountText, estCreditFromSnapshot,
                available, openingAmountText, hasOpening,
                repaymentsPreview, cardActivity, closingText, closingPositive
            );
        }
    }

    record HiddenCard(CardAccounts.Id id, String label) {}

    record AccountsPrepared(
        List<BankCard> bankCards,
        List<CardItem> visibleCards,
        List<HiddenCard> hiddenCards,
        boolean empty,
        boolean detailsReady,
        long computedAt
    ) {
        AccountsPrepared(
                List<BankCard> bankCards,
                List<CardItem> visibleCards,
                List<HiddenCard> hiddenCards,
                boolean empty,
                long computedAt
        ) {
            this(bankCards, visibleCards, hiddenCards, empty, true, computedAt);
        }

        long contentSignature() {
            long cardsSig = 1L;
            if (visibleCards != null) {
                for (var c : visibleCards) cardsSig = 31L * cardsSig + c.contentSignature();
            }
            return Objects.hash(bankCards, cardsSig, hiddenCards, empty, detailsReady);
        }
    }

    record TrendPointRow(String dateText, String detailText, String amountText) {}

    record AccountTrend(
        String label,
        String axisStartText,
        String axisEndText,
        LocalDate monthStart,
        LocalDate monthEnd,
        List<BankBalances.Point> points,
        List<TrendPointRow> rows
    ) {}

    record BalanceHistoryPrepared(
        YearMonth month,
        List<AccountTrend> accounts,
        long computedAt
    ) {
        long contentSignature() {
            return Objects.hash(month, accounts);
        }
    }

    private AccountsModel() {}

    static String accountLabel(BankBalances.History history) {
        var balance = history.latest();
        return balance.bank() + (balance.account().isEmpty() ? "" : " · •••• " + balance.account());
    }

    static AccountsPrepared prepareAccounts(
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            List<Ledger.Message> financialMessages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            CardPrefReader prefs,
            Function<String, String> contactLookup,
            ZoneId zone,
            LocalDate today,
            long nowMs
    ) {
        return prepareAccounts(
            bankBalances, cardAccounts, financialMessages, daily, adjustments, prefs,
            contactLookup, true, zone, today, nowMs
        );
    }

    static String bankKey(BankBalances.History history) {
        var latest = history.latest();
        return latest.bank() + "|" + latest.account();
    }

    static String cardKey(CardAccounts.Id id) {
        return id.issuer() + "|" + id.lastFour();
    }

    static AccountsPrepared prepareAccounts(
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            List<Ledger.Message> financialMessages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            CardPrefReader prefs,
            Function<String, String> contactLookup,
            boolean detailsReady,
            ZoneId zone,
            LocalDate today,
            long nowMs
    ) {
        return prepareAccounts(
            bankBalances, cardAccounts, null, financialMessages,
            daily, adjustments, prefs, contactLookup, detailsReady, zone, today, nowMs
        );
    }

    static AccountsPrepared prepareAccounts(
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            Map<String, List<Ledger.Message>> indexedAccountMessages,
            List<Ledger.Message> financialMessages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            CardPrefReader prefs,
            Function<String, String> contactLookup,
            boolean detailsReady,
            ZoneId zone,
            LocalDate today,
            long nowMs
    ) {
        return rebuildSlices(
            null, bankBalances, cardAccounts, indexedAccountMessages, financialMessages,
            null, null, daily, adjustments, prefs, contactLookup, detailsReady, zone, today, nowMs
        );
    }

    static AccountsPrepared rebuildSlices(
            AccountsPrepared previous,
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            List<Ledger.Message> financialMessages,
            java.util.Set<String> dirtyAccountKeys,
            java.util.Set<String> dirtyCardKeys,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            CardPrefReader prefs,
            Function<String, String> contactLookup,
            boolean detailsReady,
            ZoneId zone,
            LocalDate today,
            long nowMs
    ) {
        return rebuildSlices(
            previous, bankBalances, cardAccounts, null, financialMessages,
            dirtyAccountKeys, dirtyCardKeys, daily, adjustments, prefs, contactLookup, detailsReady, zone, today, nowMs
        );
    }

    static AccountsPrepared rebuildSlices(
            AccountsPrepared previous,
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            Map<String, List<Ledger.Message>> indexedAccountMessages,
            List<Ledger.Message> financialMessages,
            java.util.Set<String> dirtyAccountKeys,
            java.util.Set<String> dirtyCardKeys,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            CardPrefReader prefs,
            Function<String, String> contactLookup,
            boolean detailsReady,
            ZoneId zone,
            LocalDate today,
            long nowMs
    ) {
        List<BankBalances.History> safeBalances = bankBalances == null ? Collections.emptyList() : bankBalances;
        List<CardAccounts.Account> safeCards = cardAccounts == null ? Collections.emptyList() : cardAccounts;
        List<Ledger.Message> safeMessages = financialMessages == null ? Collections.emptyList() : financialMessages;
        DailyLedger safeDaily = daily == null ? DailyLedger.EMPTY : daily;
        FinanceAdjustments safeAdj = adjustments == null ? FinanceAdjustments.EMPTY : adjustments;

        boolean selective = previous != null && previous.detailsReady() == detailsReady
            && (dirtyAccountKeys != null || dirtyCardKeys != null);
        Map<String, BankCard> prevBanksByKey = new HashMap<>();
        Map<String, CardItem> prevCardsByKey = new HashMap<>();
        if (selective) {
            for (var b : previous.bankCards()) prevBanksByKey.put(b.accountKey(), b);
            for (var c : previous.visibleCards()) prevCardsByKey.put(cardKey(c.id()), c);
        }

        var wantedLabels = new HashMap<String, String>(safeBalances.size());
        for (var h : safeBalances) {
            String key = bankKey(h);
            boolean needRebuild = !selective || (dirtyAccountKeys != null && dirtyAccountKeys.contains(key))
                || !prevBanksByKey.containsKey(key);
            if (needRebuild && detailsReady && (indexedAccountMessages != null || !safeMessages.isEmpty())) {
                var latest = h.latest();
                wantedLabels.put(latest.bank() + " · •••• " + latest.account(), accountLabel(h));
            }
        }
        Map<String, List<MatchedTx>> txByAccountLabel = new HashMap<>();
        if (!wantedLabels.isEmpty()) {
            if (indexedAccountMessages != null) {
                for (String lbl : wantedLabels.keySet()) {
                    var pre = indexedAccountMessages.get(lbl);
                    if (pre == null || pre.isEmpty()) continue;
                    var bucket = new ArrayList<MatchedTx>(Math.min(10, pre.size()));
                    for (var message : pre) {
                        var tx = message.transaction();
                        if (tx == null || tx.kind == FinanceSms.Kind.BILL) continue;
                        bucket.add(formatMatchedTx(message, safeAdj, contactLookup));
                        if (bucket.size() >= 10) break;
                    }
                    if (!bucket.isEmpty()) txByAccountLabel.put(lbl, bucket);
                }
            } else if (!safeMessages.isEmpty()) {
                for (var message : safeMessages) {
                    var tx = message.transaction();
                    if (tx == null || tx.kind == FinanceSms.Kind.BILL) continue;
                    String lbl = BankBalances.accountLabel(message, safeDaily);
                    if (lbl == null || !wantedLabels.containsKey(lbl)) continue;
                    var bucket = txByAccountLabel.computeIfAbsent(lbl, k -> new ArrayList<>(10));
                    if (bucket.size() >= 10) continue;
                    bucket.add(formatMatchedTx(message, safeAdj, contactLookup));
                }
            }
        }

        List<BankCard> bankCards = new ArrayList<>(safeBalances.size());
        for (var history : safeBalances) {
            String key = bankKey(history);
            BankCard cached = selective && (dirtyAccountKeys == null || !dirtyAccountKeys.contains(key))
                ? prevBanksByKey.get(key) : null;
            if (cached != null) {
                bankCards.add(cached);
                continue;
            }
            var latest = history.latest();
            String matchKey = latest.bank() + " · •••• " + latest.account();
            var matched = txByAccountLabel.getOrDefault(matchKey, Collections.emptyList());
            bankCards.add(prepareBankCard(history, matched, zone));
        }

        List<CardItem> visibleCards = new ArrayList<>();
        List<HiddenCard> hiddenCards = new ArrayList<>();
        for (var cardAccount : safeCards) {
            var id = cardAccount.id();
            if (prefs.hidden(id)) {
                hiddenCards.add(new HiddenCard(id, id.issuer() + " •••• " + id.lastFour()));
                continue;
            }
            String cKey = cardKey(id);
            CardItem cached = selective && (dirtyCardKeys == null || !dirtyCardKeys.contains(cKey))
                ? prevCardsByKey.get(cKey) : null;
            if (cached != null) {
                visibleCards.add(cached);
                continue;
            }
            visibleCards.add(prepareCardItem(cardAccount, prefs, zone, today, nowMs));
        }

        boolean empty = safeBalances.isEmpty() && safeCards.isEmpty();
        return new AccountsPrepared(
            Collections.unmodifiableList(bankCards),
            Collections.unmodifiableList(visibleCards),
            Collections.unmodifiableList(hiddenCards),
            empty,
            detailsReady,
            nowMs
        );
    }

    static MatchedTx formatMatchedTx(Ledger.Message message, FinanceAdjustments adj, Function<String, String> contactLookup) {
        var tx = message.transaction();
        String merchant = CategoryReview.merchant(message);
        String rowTitle = merchant.isEmpty() ? senderName(message.sender, contactLookup) : merchant;
        String sub = (tx == null ? "" : tx.kind.label) + " · " + paymentMethod(message, adj);
        return new MatchedTx(message, rowTitle, sub, tx == null ? "" : MoneyFormat.compact(tx.amount));
    }

    static BankCard prepareBankCard(BankBalances.History history, List<MatchedTx> matched, ZoneId zone) {
        var balance = history.latest();
        String key = bankKey(history);
        String title = accountLabel(history);
        boolean estMovements = history.estimate().movements() > 0;
        String estimateAmt = MoneyFormat.compact(history.estimate().amount());
        String tsText = currentBalanceTimestamp(history, zone);

        var points = history.points();
        boolean hasDelta = points.size() > 1;
        String deltaText = "";
        boolean deltaNeg = false;
        if (hasDelta) {
            var change = balance.amount().subtract(points.get(points.size() - 2).snapshot().amount());
            deltaNeg = change.signum() < 0;
            deltaText = "Since Previous Report · " + (deltaNeg ? "−" : "+") + MoneyFormat.compact(change.abs());
        }

        LocalDate chartUntil = points.get(points.size() - 1).day();
        LocalDate chartFrom = chartUntil.minusDays(29);
        var chartPoints = new ArrayList<BankBalances.Point>();
        var pointRows = new ArrayList<BankPointRow>();
        for (var point : points) {
            if (!point.day().isBefore(chartFrom)) {
                chartPoints.add(point);
                pointRows.add(new BankPointRow(point.day().format(MESSAGE_DATE), MoneyFormat.compact(point.snapshot().amount())));
            }
        }

        List<MatchedTx> safeMatched = matched == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(matched));
        return new BankCard(
            key, title, estMovements, estimateAmt, tsText, hasDelta, deltaText, deltaNeg,
            chartFrom, chartUntil,
            Collections.unmodifiableList(chartPoints),
            Collections.unmodifiableList(pointRows),
            safeMatched
        );
    }

    static CardItem prepareCardItem(
            CardAccounts.Account cardAccount,
            CardPrefReader prefs,
            ZoneId zone,
            LocalDate today,
            long nowMs
    ) {
        var id = cardAccount.id();
        String title = id.issuer() + " · •••• " + id.lastFour();
        String typeSub = cardAccount.credit() ? "Credit Card" : "Payment Card";
        boolean configured = prefs.configured(id);
        int closeDay = prefs.closeDay(id);
        int dueDay = prefs.dueDay(id);
        String limitStr = prefs.limit(id);
        var billing = CardBillingSummary.from(cardAccount, today, zone, configured, closeDay, dueDay, limitStr);
        var cycle = billing.cycle();
        String period = cycle == null ? YearMonth.from(today).format(MONTH_TITLE)
            : cycle.start().format(MESSAGE_DATE) + " – " + cycle.end().format(MESSAGE_DATE);
        String detectedPeriodText = "Detected Spending · " + period;
        BigDecimal spendAmt = billing.spending();
        String detectedSpendText = (spendAmt.signum() > 0 ? "−" : "") + MoneyFormat.compact(spendAmt);

        boolean hasAllowance = billing.ccSafeToSpend() != null;
        String allowanceVal = hasAllowance ? MoneyFormat.compact(billing.ccSafeToSpend()) + " / Day" : "";
        String allowanceDetail = hasAllowance
            ? billing.daysLeftInCycle() + " Days Left in Cycle · Max Limit " + MoneyFormat.compact(billing.limit()) : "";

        boolean noReported = cardAccount.available() == null && cardAccount.outstanding() == null && cardAccount.statement() == null;

        String statementLabel = "";
        String paidSinceText = "";
        String estRemainingText = "";
        String billDueText = "";
        BigDecimal paidForClosing = BigDecimal.ZERO;
        if (cardAccount.statement() != null) {
            var bill = cardAccount.statement();
            statementLabel = CardAccounts.isBillOffer(bill.source().body)
                ? "EMI Offer · Quoted Bill Amount" : "Card Statement · Billed Amount";
            BigDecimal paidSince = billing.paid() != null ? billing.paid()
                : CardAccounts.paymentsSince(cardAccount, Instant.ofEpochMilli(bill.source().date).atZone(zone).toLocalDate(), today, zone);
            paidForClosing = paidSince;
            BigDecimal estRemaining = billing.paid() != null ? billing.remaining()
                : bill.amount().subtract(paidSince).max(BigDecimal.ZERO);
            paidSinceText = MoneyFormat.compact(paidSince);
            estRemainingText = MoneyFormat.compact(estRemaining);
            if (configured) billDueText = "Bill Due · Scheduled " + billing.paymentDue();
        }

        boolean hasEstCredit = false;
        String estCreditDetail = "";
        String estCreditAmount = "";
        boolean estFromSnap = false;
        if (!limitStr.isEmpty() && cardAccount.statement() != null) {
            var estimate = CardAccounts.estimate(cardAccount, new BigDecimal(limitStr), closeDay, zone, today);
            hasEstCredit = true;
            estCreditDetail = "Calculated " + LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone).format(TRANSACTION_TIME)
                + " · Assumed Close " + estimate.closing();
            estCreditAmount = MoneyFormat.compact(estimate.available());
            estFromSnap = estimate.fromSnapshot();
        }

        var paymentsAll = cardAccount.payments();
        List<CardEntry> repPreview = new ArrayList<>();
        int previewCount = Math.min(10, paymentsAll.size());
        for (int i = 0; i < previewCount; i++) {
            var p = paymentsAll.get(i);
            repPreview.add(new CardEntry(p.message(), "Payment Received", transactionWhen(p.message(), zone), "+" + MoneyFormat.compact(p.amount())));
        }

        List<CardEntry> activityList = new ArrayList<>();
        int activityCount = 0;
        for (var ev : cardAccount.events()) {
            if (activityCount >= 15) break;
            var tx = ev.message().transaction();
            if (tx != null && tx.kind == FinanceSms.Kind.TRANSFER && FinanceSms.cardPayment(ev.message().body)) {
                continue;
            }
            boolean isPositive = ev.amount().signum() > 0;
            String prefix = isPositive ? "+" : "−";
            String txTitle = DailyLedger.vendor(ev.message());
            if (isPositive) {
                txTitle = (tx != null && tx.kind == FinanceSms.Kind.REFUND) ? "Refund Received" : DailyLedger.vendor(ev.message());
            }
            activityList.add(new CardEntry(ev.message(), txTitle, transactionWhen(ev.message(), zone), prefix + MoneyFormat.compact(ev.amount().abs())));
            activityCount++;
        }

        BigDecimal opening = cardAccount.statement() == null ? BigDecimal.ZERO : cardAccount.statement().amount();
        BigDecimal closing = opening.subtract(paidForClosing).add(spendAmt);
        String closingText = closing.signum() > 0 ? "−" + MoneyFormat.compact(closing)
            : closing.signum() < 0 ? "+" + MoneyFormat.compact(closing.abs()) : MoneyFormat.compact(BigDecimal.ZERO);

        return new CardItem(
            id, title, typeSub, detectedPeriodText, detectedSpendText,
            hasAllowance, allowanceVal, allowanceDetail, noReported,
            cardAccount.outstanding(), cardAccount.statement(), statementLabel,
            paidSinceText, estRemainingText, configured && cardAccount.statement() != null, billDueText,
            hasEstCredit, estCreditDetail, estCreditAmount, estFromSnap, cardAccount.available(),
            "−" + MoneyFormat.compact(opening), opening.signum() > 0,
            Collections.unmodifiableList(repPreview),
            Collections.unmodifiableList(activityList),
            closingText, closing.signum() > 0
        );
    }

    static BalanceHistoryPrepared prepareBalanceHistory(
            YearMonth month,
            List<BankBalances.History> bankBalances,
            long nowMs
    ) {
        List<BankBalances.History> safeBalances = bankBalances == null ? Collections.emptyList() : bankBalances;
        LocalDate start = month.atDay(1);
        LocalDate end = month.atEndOfMonth();
        String axisStart = start.format(MESSAGE_DATE);
        String axisEnd = end.format(MESSAGE_DATE);
        List<AccountTrend> accounts = new ArrayList<>(safeBalances.size());
        for (var history : safeBalances) {
            String label = accountLabel(history);
            var points = new ArrayList<BankBalances.Point>();
            BankBalances.Point beforeMonth = null;
            for (var point : history.points()) {
                if (point.day().isBefore(start)) beforeMonth = point;
                else if (YearMonth.from(point.day()).equals(month)) points.add(point);
            }
            var rows = new ArrayList<TrendPointRow>(points.size());
            BankBalances.Point prior = beforeMonth;
            for (var point : points) {
                String detail = "First Reported Balance";
                if (prior != null) {
                    var change = point.snapshot().amount().subtract(prior.snapshot().amount());
                    String period = prior.day().equals(point.day().minusDays(1)) ? "Since Yesterday"
                        : "Since " + prior.day().format(MESSAGE_DATE);
                    detail = (change.signum() < 0 ? "Down " + MoneyFormat.compact(change.abs())
                        : change.signum() > 0 ? "Up " + MoneyFormat.compact(change)
                        : "No Change") + " " + period;
                }
                rows.add(new TrendPointRow(
                    point.day().format(MESSAGE_DATE),
                    detail,
                    MoneyFormat.compact(point.snapshot().amount())
                ));
                prior = point;
            }
            accounts.add(new AccountTrend(
                label, axisStart, axisEnd, start, end,
                Collections.unmodifiableList(points),
                Collections.unmodifiableList(rows)
            ));
        }
        return new BalanceHistoryPrepared(month, Collections.unmodifiableList(accounts), nowMs);
    }

    static String formatCardBalanceWhen(CardAccounts.Balance balance, ZoneId zone) {
        return "SMS Received " + TRANSACTION_TIME.format(Instant.ofEpochMilli(balance.source().date).atZone(zone));
    }

    private static String balanceTimestamp(BankBalances.Snapshot balance, ZoneId zone) {
        return balance.asOf() != null
            ? "Balance As Of " + balance.asOf().format(AS_OF_FMT)
            : "SMS Received " + TRANSACTION_TIME.format(Instant.ofEpochMilli(balance.received()).atZone(zone));
    }

    private static String currentBalanceTimestamp(BankBalances.History history, ZoneId zone) {
        var estimate = history.estimate();
        if (estimate.movements() == 0) return balanceTimestamp(history.latest(), zone);
        return "From " + estimate.movements() + " Transaction SMS After Bank Balance · "
            + TRANSACTION_TIME.format(Instant.ofEpochMilli(estimate.updated()).atZone(zone));
    }

    private static String transactionWhen(Ledger.Message message, ZoneId zone) {
        var time = Trip.time(message, zone);
        return (time.received() ? "SMS Received " : "") + TRANSACTION_TIME.format(time.instant().atZone(zone));
    }

    private static String senderName(String address, Function<String, String> contactLookup) {
        String contact = contactLookup != null && address != null ? contactLookup.apply(address) : null;
        if (contact != null) return contact;
        return address == null || address.isEmpty() ? "Unknown Sender" : address;
    }

    private static String paymentMethod(Ledger.Message message, FinanceAdjustments adjustments) {
        var method = adjustments.method(message);
        if (method != Trip.Method.UNKNOWN) return method.label;
        if (TRANSFER_METHOD.matcher(message.body).find()) return "Bank Transfer";
        if (message.toll) return "FASTag";
        if (message.transaction() != null && TransactionParties.hasCardDetails(message.body)) return "Card";
        return "Unknown";
    }
}
