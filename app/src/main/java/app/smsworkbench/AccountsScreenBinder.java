package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Pure UI binder for Accounts and Balance History screens.
 * Consumes background-prepared AccountsModel view-models without inline loops or calculations.
 */
final class AccountsScreenBinder {
    interface Callbacks {
        boolean onToggleShowBalance();
        void onOpenBalanceHistory();
        void onConnectSms();
        boolean onToggleExpanded(String key);
        void onOpenMessage(Ledger.Message message);
        void onOpenMessageWithAmount(Ledger.Message message, BigDecimal amount);
        void onOpenBillingCycle(CardAccounts.Id id);
        void onOpenCardDetail(CardAccounts.Id id);
        void onHideCard(CardAccounts.Id id);
        void onRestoreHiddenCard(CardAccounts.Id id);
        void onSelectBalanceAccount(String label);
        void bindBalanceVisibilityUpdater(Consumer<Boolean> updater);
        void bindBalanceHistoryUpdater(BiConsumer<Boolean, String> updater);
    }

    private AccountsScreenBinder() {}

    static AccountsModel.AccountsPrepared prepareAccounts(
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            List<Ledger.Message> financialMessages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            AccountsModel.CardPrefReader prefs,
            ContactNames contacts,
            boolean demo,
            boolean detailsReady,
            ZoneId zone,
            java.time.LocalDate today,
            long nowMs
    ) {
        return prepareAccounts(
            bankBalances, cardAccounts, null, financialMessages, daily, adjustments, prefs,
            contacts, demo, detailsReady, zone, today, nowMs
        );
    }

    static AccountsModel.AccountsPrepared prepareAccounts(
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            java.util.Map<String, List<Ledger.Message>> indexedAccountMessages,
            List<Ledger.Message> financialMessages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            AccountsModel.CardPrefReader prefs,
            ContactNames contacts,
            boolean demo,
            boolean detailsReady,
            ZoneId zone,
            java.time.LocalDate today,
            long nowMs
    ) {
        return AccountsModel.prepareAccounts(
            bankBalances, cardAccounts, indexedAccountMessages, financialMessages, daily, adjustments, prefs,
            address -> (!demo && contacts != null) ? contacts.find(address) : null,
            detailsReady, zone, today, nowMs
        );
    }

    static AccountsModel.AccountsPrepared prepareAccounts(
            AccountsModel.AccountsPrepared previous,
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            java.util.Map<String, List<Ledger.Message>> indexedAccountMessages,
            List<Ledger.Message> financialMessages,
            java.util.Set<String> dirtyAccountKeys,
            java.util.Set<String> dirtyCardKeys,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            AccountsModel.CardPrefReader prefs,
            ContactNames contacts,
            boolean demo,
            boolean detailsReady,
            ZoneId zone,
            java.time.LocalDate today,
            long nowMs
    ) {
        return AccountsModel.rebuildSlices(
            previous, bankBalances, cardAccounts, indexedAccountMessages, financialMessages,
            dirtyAccountKeys, dirtyCardKeys, daily, adjustments, prefs,
            address -> (!demo && contacts != null) ? contacts.find(address) : null,
            detailsReady, zone, today, nowMs
        );
    }

    static AccountsModel.AccountsPrepared prepareAccounts(
            List<BankBalances.History> bankBalances,
            List<CardAccounts.Account> cardAccounts,
            List<Ledger.Message> financialMessages,
            DailyLedger daily,
            FinanceAdjustments adjustments,
            AccountsModel.CardPrefReader prefs,
            ContactNames contacts,
            boolean demo,
            ZoneId zone,
            java.time.LocalDate today,
            long nowMs
    ) {
        return prepareAccounts(
            bankBalances, cardAccounts, financialMessages, daily, adjustments, prefs,
            contacts, demo, true, zone, today, nowMs
        );
    }

    static AccountsModel.BalanceHistoryPrepared prepareBalanceHistory(
            YearMonth month,
            List<BankBalances.History> bankBalances,
            long nowMs
    ) {
        return AccountsModel.prepareBalanceHistory(month, bankBalances, nowMs);
    }

    static void bindAccounts(
            MainActivity activity,
            LinearLayout content,
            ThemeTokens theme,
            int inkColor,
            int mutedColor,
            int surfaceColor,
            int pineColor,
            boolean showBalance,
            boolean updating,
            Set<String> expandedAccounts,
            String smsActionLabel,
            AccountsModel.AccountsPrepared prepared,
            ZoneId zone,
            Callbacks cb
    ) {
        if (updating) {
            var statusRow = new LinearLayout(activity);
            statusRow.setOrientation(LinearLayout.HORIZONTAL);
            statusRow.setPadding(0, 0, 0, activity.dp(8));
            var pill = new TextView(activity);
            pill.setText("Updating");
            pill.setTextSize(12);
            pill.setTypeface(pill.getTypeface(), android.graphics.Typeface.BOLD);
            pill.setTextColor(theme.accent());
            pill.setBackground(ThemeAttrs.rounded(activity, theme.chip(), 99, theme.divider()));
            pill.setPadding(activity.dp(12), activity.dp(4), activity.dp(12), activity.dp(4));
            statusRow.addView(pill);
            content.addView(statusRow);
        }
        if (prepared == null) {
            bindAccountsSkeleton(activity, content, theme, surfaceColor);
            return;
        }
        if (prepared.empty()) {
            var empty = activity.card(content, surfaceColor);
            activity.text(empty, "No Account or Card SMS Found", 18, inkColor, true);
            activity.text(empty, "Once Bank or Card Balance SMS Arrive, Your Accounts Appear Here.", 14, mutedColor, false);
            activity.button(empty, smsActionLabel, cb::onConnectSms);
            return;
        }

        var quickRow = new LinearLayout(activity);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        var quickLp = new LinearLayout.LayoutParams(-1, -2);
        quickLp.bottomMargin = activity.dp(4);
        content.addView(quickRow, quickLp);
        final boolean[] showState = {showBalance};
        var balanceUpdaters = new ArrayList<Consumer<Boolean>>();
        var toggleBtn = activity.control(quickRow, showBalance ? "Hide Balances" : "Show Balances", false, "chip", cb::onToggleShowBalance);
        toggleBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        balanceUpdaters.add(show -> toggleBtn.setText(show ? "Hide Balances" : "Show Balances"));
        if (!prepared.bankCards().isEmpty() && prepared.detailsReady()) {
            var trendLp = new LinearLayout.LayoutParams(0, -2, 1);
            trendLp.setMarginStart(activity.dp(8));
            var trendBtn = activity.control(quickRow, "Balance History", false, "chip", cb::onOpenBalanceHistory);
            trendBtn.setLayoutParams(trendLp);
        }

        for (var bank : prepared.bankCards()) {
            var account = activity.card(content, surfaceColor);
            var head = new LinearLayout(activity);
            head.setGravity(Gravity.CENTER_VERTICAL);
            account.addView(head);
            var icon = new ImageView(activity);
            icon.setImageResource(R.drawable.nav_accounts);
            icon.setColorFilter(pineColor);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            head.addView(icon, new LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)));
            var name = activity.text(head, bank.title(), 16, inkColor, true);
            name.setPadding(activity.dp(10), 0, 0, 0);
            if (bank.estimatedMovements()) activity.text(account, "Estimated Balance", 13, mutedColor, true);
            var balText = activity.text(account, showBalance ? bank.estimateAmountText() : "₹ ••••••", 28, inkColor, true);
            balText.setFontFeatureSettings("tnum");
            balanceUpdaters.add(show -> balText.setText(show ? bank.estimateAmountText() : "₹ ••••••"));
            activity.text(account, bank.timestampText(), 13, mutedColor, false);
            if (bank.hasDelta()) {
                var chgView = activity.text(account, bank.deltaText(),
                    13, bank.deltaNegative() ? theme.expense() : theme.income(), true);
                chgView.setFontFeatureSettings("tnum");
                chgView.setVisibility(showBalance ? View.VISIBLE : View.GONE);
                balanceUpdaters.add(show -> chgView.setVisibility(show ? View.VISIBLE : View.GONE));
            }
            if (prepared.detailsReady()) {
                var histBtn = activity.button(account,
                    expandedAccounts.contains(bank.title()) ? "Hide History" : "Balance & Transaction History", () -> {});
                var historyBox = new LinearLayout(activity);
                historyBox.setOrientation(LinearLayout.VERTICAL);
                account.addView(historyBox);
                Runnable syncHistory = () -> {
                    if (!showState[0]) {
                        histBtn.setVisibility(View.GONE);
                        historyBox.setVisibility(View.GONE);
                        return;
                    }
                    histBtn.setVisibility(View.VISIBLE);
                    boolean open = expandedAccounts.contains(bank.title());
                    histBtn.setText(open ? "Hide History" : "Balance & Transaction History");
                    if (open && historyBox.getChildCount() == 0) {
                        populateBankHistory(activity, historyBox, theme, inkColor, mutedColor, bank, cb);
                    }
                    historyBox.setVisibility(open ? View.VISIBLE : View.GONE);
                };
                histBtn.setOnClickListener(view -> {
                    cb.onToggleExpanded(bank.title());
                    syncHistory.run();
                });
                balanceUpdaters.add(show -> syncHistory.run());
                syncHistory.run();
            } else {
                var pendingNote = activity.text(account, "History & Transactions Available After Archive Sync", 12, mutedColor, false);
                pendingNote.setVisibility(showBalance ? View.VISIBLE : View.GONE);
                balanceUpdaters.add(show -> pendingNote.setVisibility(show ? View.VISIBLE : View.GONE));
            }
        }

        if (!prepared.visibleCards().isEmpty() || !prepared.hiddenCards().isEmpty()) {
            activity.text(content, "Credit Card Center", 19, inkColor, true);
            for (var cardItem : prepared.visibleCards()) {
                bindCreditCard(activity, content, theme, inkColor, mutedColor, surfaceColor, pineColor,
                    showState, balanceUpdaters, prepared.detailsReady(), expandedAccounts, cardItem, zone, cb);
            }
            var hidden = prepared.hiddenCards();
            if (!hidden.isEmpty()) {
                activity.button(content, "Restore Hidden Cards (" + hidden.size() + ")", () -> {
                    String[] names = hidden.stream().map(AccountsModel.HiddenCard::label).toArray(String[]::new);
                    PrivacyDialog.builder(activity)
                        .setTitle(R.string.ui_title_choose_a_card_to_restore_dcee1a)
                        .setItems(names, (d, i) -> cb.onRestoreHiddenCard(hidden.get(i).id()))
                        .show();
                });
            }
        }
        cb.bindBalanceVisibilityUpdater(nextShow -> {
            showState[0] = nextShow;
            for (var u : balanceUpdaters) u.accept(nextShow);
        });
    }

    private static void populateBankHistory(
            MainActivity activity,
            LinearLayout historyBox,
            ThemeTokens theme,
            int inkColor,
            int mutedColor,
            AccountsModel.BankCard bank,
            Callbacks cb
    ) {
        activity.drawBalanceChart(historyBox, bank.chartPoints(), bank.chartFrom(), bank.chartUntil());
        var chart = historyBox.getChildAt(historyBox.getChildCount() - 1);
        if (chart != null && chart.getLayoutParams() instanceof LinearLayout.LayoutParams lp) {
            lp.topMargin = activity.dp(8);
        }
        for (var pt : bank.pointRows()) {
            detailRow(activity, historyBox, pt.dayText(), "Reported Balance", pt.amountText(), inkColor, mutedColor, 0);
        }
        addDivider(activity, historyBox, theme);
        activity.text(historyBox, "Recent Matched Transactions", 15, inkColor, true);
        if (bank.recentTransactions().isEmpty()) {
            activity.text(historyBox, "No Transactions Matched to This Account", 13, mutedColor, false);
        } else {
            var tv = new android.util.TypedValue();
            int selectableBg = activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                ? tv.resourceId : 0;
            for (var tx : bank.recentTransactions()) {
                var row = detailRow(activity, historyBox, tx.title(), tx.subtitle(), tx.amountText(), inkColor, mutedColor, selectableBg);
                row.setOnClickListener(view -> cb.onOpenMessage(tx.message()));
            }
        }
    }

    private static LinearLayout detailRow(
            MainActivity activity,
            LinearLayout host,
            String title,
            String detail,
            String amount,
            int inkColor,
            int mutedColor,
            int backgroundResId
    ) {
        var row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int hPad = activity.dp(8);
        int vPad = activity.dp(8);
        row.setPadding(hPad, vPad, hPad, vPad);
        row.setMinimumHeight(activity.dp(52));
        if (backgroundResId != 0) row.setBackgroundResource(backgroundResId);
        host.addView(row);
        var labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        addPlainText(activity, labels, title, 15, inkColor, true, 0, false);
        addPlainText(activity, labels, detail, 12, mutedColor, false, 0, false);
        addPlainText(activity, row, amount, 15, inkColor, true, hPad, true);
        return row;
    }

    private static void addPlainText(
            MainActivity activity,
            LinearLayout host,
            String value,
            int sizeSp,
            int color,
            boolean bold,
            int paddingStartPx,
            boolean tnum
    ) {
        var view = new TextView(activity);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        if (tnum) view.setFontFeatureSettings("tnum");
        int vPad = activity.dp(1);
        view.setPadding(paddingStartPx, vPad, 0, vPad);
        host.addView(view);
    }

    private static void bindCreditCard(
            MainActivity activity,
            LinearLayout content,
            ThemeTokens theme,
            int inkColor,
            int mutedColor,
            int surfaceColor,
            int pineColor,
            boolean[] showState,
            List<Consumer<Boolean>> balanceUpdaters,
            boolean detailsReady,
            Set<String> expandedAccounts,
            AccountsModel.CardItem item,
            ZoneId zone,
            Callbacks cb
    ) {
        var account = activity.card(content, surfaceColor);
        var head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        account.addView(head);
        var icon = new ImageView(activity);
        icon.setImageResource(R.drawable.trip_card);
        icon.setColorFilter(pineColor);
        head.addView(icon, new LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)));
        activity.text(head, item.title(), 16, inkColor, true).setPadding(activity.dp(10), 0, 0, 0);
        activity.text(account, item.typeSubtitle(), 13, mutedColor, false);
        activity.text(account, item.detectedPeriodText(), 13, mutedColor, true);
        var cardSpendView = activity.text(account, showState[0] ? item.detectedSpendText() : "₹ ••••••", 24, theme.expense(), true);
        cardSpendView.setFontFeatureSettings("tnum");
        balanceUpdaters.add(show -> cardSpendView.setText(show ? item.detectedSpendText() : "₹ ••••••"));
        if (item.hasAllowance()) {
            var allowance = new LinearLayout(activity);
            allowance.setOrientation(LinearLayout.VERTICAL);
            allowance.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8));
            allowance.setBackground(activity.touchShape(surfaceColor, 10));
            account.addView(allowance);
            var topRow = new LinearLayout(activity);
            topRow.setGravity(Gravity.CENTER_VERTICAL);
            allowance.addView(topRow);
            var labelView = activity.text(topRow, "Daily Cycle Allowance", 15, inkColor, true);
            labelView.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            var valView = activity.text(topRow, item.allowanceValueText(), 15, inkColor, true);
            valView.setPadding(activity.dp(8), 0, 0, 0);
            var detailView = activity.text(allowance, item.allowanceDetailText(), 12, mutedColor, false);
            detailView.setPadding(0, activity.dp(3), 0, 0);
            allowance.setVisibility(showState[0] ? View.VISIBLE : View.GONE);
            balanceUpdaters.add(show -> allowance.setVisibility(show ? View.VISIBLE : View.GONE));
        }

        var detailsBox = new LinearLayout(activity);
        detailsBox.setOrientation(LinearLayout.VERTICAL);
        account.addView(detailsBox);
        Runnable syncDetails = () -> {
            if (!showState[0]) {
                detailsBox.setVisibility(View.GONE);
                return;
            }
            if (detailsBox.getChildCount() == 0) {
                populateCreditCardDetails(activity, detailsBox, theme, mutedColor, detailsReady, expandedAccounts, item, zone, cb);
            }
            detailsBox.setVisibility(View.VISIBLE);
        };
        balanceUpdaters.add(show -> syncDetails.run());
        syncDetails.run();

        addDivider(activity, account, theme);
        var id = item.id();
        var actionRow = new LinearLayout(activity);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        account.addView(actionRow);
        var detailBtn = activity.control(actionRow, "Card Detail", false, "chip", () -> cb.onOpenCardDetail(id));
        var detailLp = new LinearLayout.LayoutParams(0, -2, 1);
        detailLp.setMargins(0, activity.dp(4), activity.dp(4), 0);
        detailBtn.setLayoutParams(detailLp);
        var cycleBtn = activity.control(actionRow, "Billing Cycle", false, "chip", () -> cb.onOpenBillingCycle(id));
        var cycleLp = new LinearLayout.LayoutParams(0, -2, 1);
        cycleLp.setMargins(activity.dp(4), activity.dp(4), 0, 0);
        cycleBtn.setLayoutParams(cycleLp);
        activity.button(account, "Hide Card", () -> PrivacyDialog.builder(activity)
            .setTitle(R.string.ui_title_hide_card_from_accounts_c15cc9)
            .setMessage(R.string.ui_text_payment_history_stays_available_you_can__b164fb)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_hide_ac20a5, (dialog, which) -> cb.onHideCard(id))
            .show());
    }

    private static void addDivider(MainActivity activity, LinearLayout host, ThemeTokens theme) {
        var sep = new View(activity);
        sep.setBackgroundColor(theme.divider());
        var lp = new LinearLayout.LayoutParams(-1, Math.max(1, activity.dp(1)));
        lp.setMargins(0, activity.dp(8), 0, activity.dp(6));
        host.addView(sep, lp);
    }

    private static void populateCreditCardDetails(
            MainActivity activity,
            LinearLayout detailsBox,
            ThemeTokens theme,
            int mutedColor,
            boolean detailsReady,
            Set<String> expandedAccounts,
            AccountsModel.CardItem item,
            ZoneId zone,
            Callbacks cb
    ) {
        var id = item.id();
        addDivider(activity, detailsBox, theme);
        if (item.noReportedBalances()) {
            activity.text(detailsBox, "No Card Balance Reported in SMS", 13, mutedColor, false);
        }
        bindCardBalance(activity, detailsBox, "Outstanding · Reported", item.outstanding(), zone, cb);
        if (item.statement() != null) {
            bindCardBalance(activity, detailsBox, item.statementLabel(), item.statement(), zone, cb);
            activity.financeRow(detailsBox, "Paid Since Statement", "Detected Card Repayments", item.paidSinceText());
            activity.financeRow(detailsBox, "Estimated Bill Remaining", "After Detected Repayments", item.estRemainingText());
            if (item.configuredDue()) {
                activity.text(detailsBox, item.billDueText(), 13, mutedColor, false);
            }
        }
        if (item.hasEstCredit()) {
            activity.financeRow(detailsBox, "Estimated Available Credit", item.estCreditDetail(), item.estCreditAmountText());
            activity.text(detailsBox, item.estCreditFromSnapshot()
                ? "Based on Latest Bank Credit Snapshot and Subsequent SMS Activity"
                : "Based on Statement and Subsequent Purchases, Repayments, and Posted Refunds", 13, mutedColor, false);
            activity.text(detailsBox, "SMS Coverage May Be Incomplete", 13, mutedColor, false);
        }
        bindCardBalance(activity, detailsBox, "Last Bank-Reported Credit", item.available(), zone, cb);
        if (!detailsReady) return;
        if (!item.repaymentsPreview().isEmpty()) {
            String historyKey = "repayments:" + id;
            var repayBtn = activity.button(detailsBox,
                expandedAccounts.contains(historyKey) ? "Hide Repayment History" : "Repayment History", () -> {});
            var repayBox = new LinearLayout(activity);
            repayBox.setOrientation(LinearLayout.VERTICAL);
            detailsBox.addView(repayBox);
            Runnable syncRepay = () -> {
                boolean open = expandedAccounts.contains(historyKey);
                repayBtn.setText(open ? "Hide Repayment History" : "Repayment History");
                if (open && repayBox.getChildCount() == 0) {
                    for (var payment : item.repaymentsPreview()) {
                        var row = activity.financeRow(repayBox, payment.title(), payment.whenText(), payment.amountText());
                        ((TextView) row.getChildAt(1)).setTextColor(theme.income());
                        var msg = payment.message();
                        var tx = msg.transaction();
                        row.setOnClickListener(v -> {
                            if (tx != null) cb.onOpenMessageWithAmount(msg, tx.amount);
                            else cb.onOpenMessage(msg);
                        });
                    }
                }
                repayBox.setVisibility(open ? View.VISIBLE : View.GONE);
            };
            repayBtn.setOnClickListener(view -> {
                cb.onToggleExpanded(historyKey);
                syncRepay.run();
            });
            syncRepay.run();
        }
        if (item.cardActivity().isEmpty() && item.statement() == null) return;
        String key = "card:" + id;
        var actBtn = activity.button(detailsBox,
            expandedAccounts.contains(key) ? "Hide Card Activity" : "Card Activity", () -> {});
        var actBox = new LinearLayout(activity);
        actBox.setOrientation(LinearLayout.VERTICAL);
        detailsBox.addView(actBox);
        Runnable syncAct = () -> {
            boolean open = expandedAccounts.contains(key);
            actBtn.setText(open ? "Hide Card Activity" : "Card Activity");
            if (open && actBox.getChildCount() == 0) {
                if (item.hasOpening()) {
                    activity.financeRow(actBox, "Opening Balance", "Previous Usage After Statement", item.openingAmountText());
                }
                for (var entry : item.cardActivity()) {
                    var row = activity.financeRow(actBox, entry.title(), entry.whenText(), entry.amountText());
                    boolean isIncome = entry.amountText().startsWith("+");
                    ((TextView) row.getChildAt(1)).setTextColor(isIncome ? theme.income() : theme.expense());
                    var msg = entry.message();
                    var tx = msg.transaction();
                    row.setOnClickListener(view -> {
                        if (tx != null) cb.onOpenMessageWithAmount(msg, tx.amount);
                        else cb.onOpenMessage(msg);
                    });
                }
                var closingRow = activity.financeRow(actBox, "Closing Balance", "Opening − Repayments + New Spending", item.closingText());
                ((TextView) closingRow.getChildAt(1)).setTextColor(item.closingPositive() ? theme.expense() : theme.income());
            }
            actBox.setVisibility(open ? View.VISIBLE : View.GONE);
        };
        actBtn.setOnClickListener(view -> {
            cb.onToggleExpanded(key);
            syncAct.run();
        });
        syncAct.run();
    }

    private static void bindCardBalance(
            MainActivity activity,
            LinearLayout account,
            String label,
            CardAccounts.Balance balance,
            ZoneId zone,
            Callbacks cb
    ) {
        if (balance == null) return;
        var row = activity.financeRow(account, label, AccountsModel.formatCardBalanceWhen(balance, zone), MoneyFormat.compact(balance.amount()));
        row.setOnClickListener(view -> cb.onOpenMessage(balance.source()));
    }

    static void bindBalanceHistory(
            MainActivity activity,
            LinearLayout content,
            ThemeTokens theme,
            int inkColor,
            int mutedColor,
            int surfaceColor,
            boolean showBalance,
            String selectedBalanceAccount,
            AccountsModel.BalanceHistoryPrepared prepared,
            Callbacks cb
    ) {
        var panel = activity.card(content, surfaceColor);
        bindBalanceHistoryPanel(activity, panel, theme, inkColor, mutedColor, showBalance, selectedBalanceAccount, prepared, cb);
        cb.bindBalanceHistoryUpdater((nextShow, nextSelected) -> {
            panel.removeAllViews();
            bindBalanceHistoryPanel(activity, panel, theme, inkColor, mutedColor, nextShow, nextSelected, prepared, cb);
        });
    }

    private static void bindBalanceHistoryPanel(
            MainActivity activity,
            LinearLayout panel,
            ThemeTokens theme,
            int inkColor,
            int mutedColor,
            boolean showBalance,
            String selectedBalanceAccount,
            AccountsModel.BalanceHistoryPrepared prepared,
            Callbacks cb
    ) {
        activity.text(panel, "Daily Balance Trend", 20, inkColor, true);
        if (prepared == null) {
            activity.placeholderBlock(panel, 160, 14, 10);
            activity.placeholderBlock(panel, 260, 120, 10);
            activity.placeholderBlock(panel, 200, 14, 6);
            return;
        }
        var accounts = prepared.accounts();
        if (accounts.isEmpty()) {
            activity.text(panel, "No Bank Balance Reports Found in SMS Yet", 14, mutedColor, false);
            return;
        }
        if (!showBalance) {
            activity.text(panel, "Balances Are Hidden Right Now", 14, mutedColor, false);
            activity.button(panel, "Show Balances", cb::onToggleShowBalance);
            return;
        }
        String[] labels = new String[accounts.size()];
        int selectedIdx = 0;
        for (int i = 0; i < accounts.size(); i++) {
            labels[i] = accounts.get(i).label();
            if (labels[i].equals(selectedBalanceAccount)) selectedIdx = i;
        }
        final int idx = selectedIdx;
        if (labels.length > 1) {
            activity.button(panel, labels[idx] + "  ▾", () ->
                PrivacyDialog.builder(activity)
                    .setTitle(R.string.ui_title_choose_bank_account_8073f0)
                    .setSingleChoiceItems(labels, idx, (dialog, which) -> {
                        dialog.dismiss();
                        cb.onSelectBalanceAccount(labels[which]);
                    })
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                    .show());
        } else {
            activity.text(panel, labels[idx], 14, mutedColor, false);
        }

        var trend = accounts.get(idx);
        if (trend.points().isEmpty()) {
            activity.text(panel, "No Reported Balances This Month", 14, mutedColor, false);
            return;
        }
        activity.drawBalanceChart(panel, trend.points(), trend.monthStart(), trend.monthEnd());
        var axis = new LinearLayout(activity);
        panel.addView(axis);
        activity.text(axis, trend.axisStartText(), 12, mutedColor, false)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        activity.text(axis, trend.axisEndText(), 12, mutedColor, false);
        activity.text(panel, "Dots Mark SMS-Reported Balances. Changes Are Since Previous Report.", 12, mutedColor, false);
        for (var row : trend.rows()) {
            activity.financeRow(panel, row.dateText(), row.detailText(), row.amountText());
        }
    }

    private static void bindAccountsSkeleton(MainActivity activity, LinearLayout content, ThemeTokens theme, int surfaceColor) {
        var acctSkel = activity.card(content, surfaceColor);
        acctSkel.setContentDescription("Loading accounts");
        activity.placeholderBlock(acctSkel, 150, 14, 10);
        activity.placeholderBlock(acctSkel, 190, 28, 10);
        activity.placeholderBlock(acctSkel, 220, 12, 4);

        var cardSkel = activity.card(content, surfaceColor);
        activity.placeholderBlock(cardSkel, 160, 16, 10);
        activity.placeholderBlock(cardSkel, 140, 22, 10);
        activity.placeholderBlock(cardSkel, 200, 12, 4);
    }
}
