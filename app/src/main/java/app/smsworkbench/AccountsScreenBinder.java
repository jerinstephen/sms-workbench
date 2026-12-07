package app.smsworkbench;

import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Pure UI binder for Accounts and Balance History screens.
 * Consumes background-prepared AccountsModel view-models without inline loops or calculations.
 */
final class AccountsScreenBinder {
    interface Callbacks {
        void onToggleShowBalance();
        void onOpenBalanceHistory();
        void onConnectSms();
        void onToggleExpanded(String key);
        void onOpenMessage(Ledger.Message message);
        void onOpenMessageWithAmount(Ledger.Message message, BigDecimal amount);
        void onOpenBillingCycle(CardAccounts.Id id);
        void onOpenCardDetail(CardAccounts.Id id);
        void onHideCard(CardAccounts.Id id);
        void onRestoreHiddenCard(CardAccounts.Id id);
        void onSelectBalanceAccount(String label);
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
        content.addView(quickRow);
        var toggleBtn = activity.control(quickRow, showBalance ? "Hide Balances" : "Show Balances", false, "chip", cb::onToggleShowBalance);
        toggleBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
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
            activity.text(account, bank.timestampText(), 13, mutedColor, false);
            if (showBalance && bank.hasDelta()) {
                var chgView = activity.text(account, bank.deltaText(),
                    13, bank.deltaNegative() ? theme.expense() : theme.income(), true);
                chgView.setFontFeatureSettings("tnum");
            }
            if (showBalance && prepared.detailsReady()) {
                activity.button(account, expandedAccounts.contains(bank.title()) ? "Hide History" : "Balance & Transaction History",
                    () -> cb.onToggleExpanded(bank.title()));
            }
            if (showBalance && prepared.detailsReady() && expandedAccounts.contains(bank.title())) {
                activity.drawBalanceChart(account, bank.chartPoints(), bank.chartFrom(), bank.chartUntil());
                for (var pt : bank.pointRows()) {
                    activity.financeRow(account, pt.dayText(), "Reported Balance", pt.amountText());
                }
                activity.text(account, "Recent Matched Transactions", 15, inkColor, true);
                if (bank.recentTransactions().isEmpty()) {
                    activity.text(account, "No Transactions Matched to This Account", 13, mutedColor, false);
                } else {
                    for (var tx : bank.recentTransactions()) {
                        var row = activity.financeRow(account, tx.title(), tx.subtitle(), tx.amountText());
                        row.setOnClickListener(view -> cb.onOpenMessage(tx.message()));
                    }
                }
            } else if (showBalance && !prepared.detailsReady()) {
                activity.text(account, "History & Transactions Available After Archive Sync", 12, mutedColor, false);
            }
        }

        if (!prepared.visibleCards().isEmpty() || !prepared.hiddenCards().isEmpty()) {
            activity.text(content, "Credit Card Center", 19, inkColor, true);
            for (var cardItem : prepared.visibleCards()) {
                bindCreditCard(activity, content, theme, inkColor, mutedColor, surfaceColor, pineColor,
                    showBalance, prepared.detailsReady(), expandedAccounts, cardItem, zone, cb);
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
    }

    private static void bindCreditCard(
            MainActivity activity,
            LinearLayout content,
            ThemeTokens theme,
            int inkColor,
            int mutedColor,
            int surfaceColor,
            int pineColor,
            boolean showBalance,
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
        var cardSpendView = activity.text(account, showBalance ? item.detectedSpendText() : "₹ ••••••", 24, theme.expense(), true);
        cardSpendView.setFontFeatureSettings("tnum");
        if (item.hasAllowance()) {
            activity.financeRow(account, "Daily Cycle Allowance", item.allowanceValueText(), item.allowanceDetailText());
        }
        var id = item.id();
        activity.button(account, "Card Detail", () -> cb.onOpenCardDetail(id));
        activity.button(account, "Billing Cycle", () -> cb.onOpenBillingCycle(id));
        activity.button(account, "Hide Card", () -> PrivacyDialog.builder(activity)
            .setTitle(R.string.ui_title_hide_card_from_accounts_c15cc9)
            .setMessage(R.string.ui_text_payment_history_stays_available_you_can__b164fb)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_hide_ac20a5, (dialog, which) -> cb.onHideCard(id))
            .show());
        if (!showBalance) return;

        if (item.noReportedBalances()) {
            activity.text(account, "No card balance reported in SMS", 13, mutedColor, false);
        }
        bindCardBalance(activity, account, "Outstanding · reported", item.outstanding(), zone, cb);
        if (item.statement() != null) {
            bindCardBalance(activity, account, item.statementLabel(), item.statement(), zone, cb);
            activity.financeRow(account, "Paid Since Statement", "Detected card repayments", item.paidSinceText());
            activity.financeRow(account, "Estimated Bill Remaining", "After detected repayments", item.estRemainingText());
            if (item.configuredDue()) {
                activity.text(account, item.billDueText(), 13, mutedColor, false);
            }
        }
        if (item.hasEstCredit()) {
            activity.financeRow(account, "Estimated available credit", item.estCreditDetail(), item.estCreditAmountText());
            activity.text(account, item.estCreditFromSnapshot()
                ? "Based on the latest bank credit snapshot and subsequent SMS activity."
                : "Based on the statement and subsequent SMS purchases, repayments and posted refunds.", 13, mutedColor, false);
            activity.text(account, "SMS coverage may be incomplete.", 13, mutedColor, false);
        }
        bindCardBalance(activity, account, "Last Bank-Reported Credit", item.available(), zone, cb);
        if (!detailsReady) return;
        if (!item.repaymentsPreview().isEmpty()) {
            String historyKey = "repayments:" + id;
            activity.button(account, expandedAccounts.contains(historyKey) ? "Hide Repayment History" : "Repayment History",
                () -> cb.onToggleExpanded(historyKey));
            if (expandedAccounts.contains(historyKey)) {
                for (var payment : item.repaymentsPreview()) {
                    var row = activity.financeRow(account, payment.title(), payment.whenText(), payment.amountText());
                    row.setOnClickListener(v -> cb.onOpenMessage(payment.message()));
                }
            }
        }
        if (item.recentCharges().isEmpty() && item.statement() == null && item.allPayments().isEmpty()) return;
        String key = "card:" + item.title();
        activity.button(account, expandedAccounts.contains(key) ? "Hide Card Activity" : "Card Activity",
            () -> cb.onToggleExpanded(key));
        if (expandedAccounts.contains(key)) {
            if (item.hasOpening()) {
                activity.financeRow(account, "Opening Balance", "Previous usage after statement", item.openingAmountText());
            }
            for (var payment : item.allPayments()) {
                var row = activity.financeRow(account, payment.title(), payment.whenText(), payment.amountText());
                ((TextView) row.getChildAt(1)).setTextColor(theme.income());
                row.setOnClickListener(view -> cb.onOpenMessageWithAmount(payment.message(), payment.message().transaction().amount));
            }
            for (var charge : item.recentCharges()) {
                var message = charge.message();
                var row = activity.financeRow(account, charge.title(), charge.whenText(), charge.amountText());
                ((TextView) row.getChildAt(1)).setTextColor(theme.expense());
                row.setOnClickListener(view -> cb.onOpenMessageWithAmount(message, message.transaction().amount));
            }
            var closingRow = activity.financeRow(account, "Closing Balance", "Opening − repayments + new spending", item.closingText());
            ((TextView) closingRow.getChildAt(1)).setTextColor(item.closingPositive() ? theme.expense() : theme.income());
        }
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
        activity.text(panel, "Daily Balance Trend", 20, inkColor, true);
        if (prepared == null) {
            activity.placeholderBlock(panel, 160, 14, 10);
            activity.placeholderBlock(panel, 260, 120, 10);
            activity.placeholderBlock(panel, 200, 14, 6);
            return;
        }
        var accounts = prepared.accounts();
        if (accounts.isEmpty()) {
            activity.text(panel, "No bank balance reports found in SMS yet.", 14, mutedColor, false);
            return;
        }
        if (!showBalance) {
            activity.text(panel, "Balances are hidden right now.", 14, mutedColor, false);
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
            activity.text(panel, "No reported balances this month.", 14, mutedColor, false);
            return;
        }
        activity.drawBalanceChart(panel, trend.points(), trend.monthStart(), trend.monthEnd());
        var axis = new LinearLayout(activity);
        panel.addView(axis);
        activity.text(axis, trend.axisStartText(), 12, mutedColor, false)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        activity.text(axis, trend.axisEndText(), 12, mutedColor, false);
        activity.text(panel, "Dots mark SMS-reported balances. Changes are since the previous report.", 12, mutedColor, false);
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
