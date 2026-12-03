package app.smsworkbench;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Focused editable Deductions screen opened from "View Deductions ›" on the widget or Plan tab.
 * Shows included bank accounts, card liabilities, reserved commitments, estimation status,
 * inclusion/exclusion reasons, uncertain payment links, and full add/edit/paid/skip controls.
 */
final class DeductionsScreenBinder {
    interface Callbacks {
        void onRefreshRequested();
        void onAddCommitment(
            CommitmentModels.CommitmentCategory category,
            String title,
            long amountPaise,
            LocalDate dueDate,
            CommitmentModels.CommitmentRecurrence recurrence,
            String accountHint
        );
        void onEditCommitment(
            CommitmentModels.CommitmentRecord original,
            CommitmentModels.CommitmentCategory category,
            String title,
            long amountPaise,
            LocalDate dueDate,
            CommitmentModels.CommitmentRecurrence recurrence,
            String accountHint
        );
        void onMarkPaid(CommitmentModels.CommitmentRecord record, long paidPaise, String linkedFingerprint);
        void onSetSkipped(CommitmentModels.CommitmentRecord record, boolean skipped);
        void onRejectCandidate(CommitmentModels.CommitmentRecord record, String candidateFp);
        void onSetManualBalance(long paise);
        void onClearManualBalance();
        void onInspectSms(String fingerprint);
        void onOpenAccounts();
    }

    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH);

    private DeductionsScreenBinder() {}

    static View buildView(
            MainActivity activity,
            ThemeTokens theme,
            CommitmentModels.CommitmentsSnapshot snapshot,
            boolean loading,
            boolean refreshFailed,
            List<Ledger.Message> messages,
            ZoneId zone,
            Callbacks cb
    ) {
        var root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);

        if (loading && snapshot == null) {
            var loadCard = new WorkbenchCardView(activity);
            loadCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            addBodyText(activity, loadCard, "Loading Balance After Commitments…", 15, theme.muted(), false);
            root.addView(loadCard);
            return root;
        }

        if (snapshot == null) {
            var emptyCard = new WorkbenchCardView(activity);
            emptyCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            addBodyText(activity, emptyCard, "No Data Available Yet", 18, theme.ink(), true);
            addBodyText(activity, emptyCard, "Connect Bank SMS or Add Your Bank Balance and Commitments Manually.", 14, theme.muted(), false);
            var addBtn = primaryButton(activity, "Add Commitment", theme, () ->
                showCommitmentDialog(activity, theme, null, LocalDate.now(zone), cb));
            emptyCard.addView(addBtn);
            root.addView(emptyCard);
            return root;
        }

        // 1. Summary Card
        var summaryCard = new WorkbenchCardView(activity);
        summaryCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        addSpacedCard(activity, root, summaryCard, 12);

        addBodyText(activity, summaryCard, "Reservation Period · " + snapshot.reservationPeriodLabel(), 13, theme.muted(), true);
        addBodyText(activity, summaryCard, "Includes Unpaid Current-Month Items and Unresolved Overdue Obligations.", 12, theme.muted(), false);

        if (!snapshot.hasBankBalance()) {
            var missTitle = addBodyText(activity, summaryCard, "Balance Not Reported", 26, theme.attention(), true);
            missTitle.setPadding(0, dp(activity, 8), 0, dp(activity, 2));
            addBodyText(activity, summaryCard, snapshot.warningMessage(), 14, theme.ink(), false);
            var manBtn = primaryButton(activity, "Enter Bank Balance", theme, () ->
                showManualBalanceDialog(activity, 0L, cb));
            summaryCard.addView(manBtn);
        } else {
            var hero = new MoneyTextView(activity);
            hero.setText(MoneyFormat.wholePaise(snapshot.availablePaise()));
            hero.setTextSize(32);
            hero.setTypeface(Typeface.DEFAULT_BOLD);
            hero.setTextColor(snapshot.shortfall() ? theme.attention() : theme.ink());
            hero.setPadding(0, dp(activity, 8), 0, dp(activity, 2));
            summaryCard.addView(hero);

            String subCopy = snapshot.shortfall()
                ? "Shortfall After Unpaid Bills (" + snapshot.overallBalanceKind().label + " Balance)"
                : "Available After Unpaid Bills (" + snapshot.overallBalanceKind().label + " Balance)";
            addBodyText(activity, summaryCard, subCopy, 14, snapshot.shortfall() ? theme.attention() : theme.muted(), snapshot.shortfall());
        }

        if (snapshot.hasBankBalance() && (snapshot.staleData() || refreshFailed)) {
            String note = refreshFailed
                ? "Latest Refresh Did Not Complete · Showing Saved Data From " + formatTime(snapshot.updatedAtMs(), zone)
                : snapshot.warningMessage();
            var warnBox = new TextView(activity);
            warnBox.setText(note);
            warnBox.setTextSize(13);
            warnBox.setTextColor(theme.attention());
            warnBox.setBackground(ThemeAttrs.rounded(activity, theme.attentionSurface(), 12, theme.attentionBorder()));
            warnBox.setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 8));
            var wLp = new LinearLayout.LayoutParams(-1, -2);
            wLp.topMargin = dp(activity, 8);
            summaryCard.addView(warnBox, wLp);
        }

        var divider = new View(activity);
        divider.setBackgroundColor(theme.divider());
        var dLp = new LinearLayout.LayoutParams(-1, dp(activity, 1));
        dLp.topMargin = dp(activity, 12);
        dLp.bottomMargin = dp(activity, 10);
        summaryCard.addView(divider, dLp);

        addSummaryLine(activity, summaryCard, theme, "Bank Balance",
            snapshot.hasBankBalance() ? MoneyFormat.wholePaise(snapshot.bankBalancePaise()) : "—", theme.ink());
        addSummaryLine(activity, summaryCard, theme, "EMIs & Loan Payments",
            "−" + MoneyFormat.wholePaise(snapshot.emiLoanPaise()), theme.ink());
        addSummaryLine(activity, summaryCard, theme, "Credit-Card Outstanding",
            "−" + MoneyFormat.wholePaise(snapshot.cardOutstandingPaise()), theme.ink());
        addSummaryLine(activity, summaryCard, theme, "Monthly Utilities",
            "−" + MoneyFormat.wholePaise(snapshot.utilitiesPaise()), theme.ink());
        addSummaryLine(activity, summaryCard, theme, "Subscriptions",
            "−" + MoneyFormat.wholePaise(snapshot.subscriptionsPaise()), theme.ink());

        var ctaRow = new LinearLayout(activity);
        ctaRow.setOrientation(LinearLayout.HORIZONTAL);
        var cLp = new LinearLayout.LayoutParams(-1, -2);
        cLp.topMargin = dp(activity, 12);
        summaryCard.addView(ctaRow, cLp);

        var addBtn = primaryButton(activity, "Add Commitment", theme, () ->
            showCommitmentDialog(activity, theme, null, LocalDate.now(zone), cb));
        var aLp = new LinearLayout.LayoutParams(0, -2, 1f);
        aLp.setMarginEnd(dp(activity, 8));
        addBtn.setLayoutParams(aLp);
        ctaRow.addView(addBtn);

        var refChip = chipButton(activity, "Refresh", WorkbenchChipView.State.NORMAL, theme, cb::onRefreshRequested);
        ctaRow.addView(refChip);

        // 2. Included Bank Accounts
        var bankCard = new WorkbenchCardView(activity);
        bankCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        addSpacedCard(activity, root, bankCard, 12);
        addSectionHeader(activity, bankCard, theme, "Bank Accounts Included");

        if (snapshot.bankAccounts().isEmpty()) {
            addBodyText(activity, bankCard, "No Reported Bank Account Balances Found.", 14, theme.muted(), false);
        } else {
            for (var acct : snapshot.bankAccounts()) {
                var row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, dp(activity, 6), 0, dp(activity, 6));

                var top = new LinearLayout(activity);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                var name = new TextView(activity);
                name.setText(acct.label());
                name.setTextSize(15);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setTextColor(theme.ink());
                top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

                var val = new MoneyTextView(activity);
                val.setText(MoneyFormat.wholePaise(acct.amountPaise()));
                val.setTextSize(15);
                val.setTypeface(Typeface.DEFAULT_BOLD);
                val.setTextColor(acct.sourceKind() == CommitmentModels.BalanceSourceKind.ESTIMATED ? theme.attention() : theme.ink());
                top.addView(val);
                row.addView(top);

                String meta = acct.sourceKind().label + " · " + acct.sourceDetail()
                    + (acct.asOfMs() > 0L ? " · " + formatTime(acct.asOfMs(), zone) : "");
                addBodyText(activity, row, meta, 12, theme.muted(), false);
                bankCard.addView(row);
            }
        }

        var bankActions = new LinearLayout(activity);
        bankActions.setOrientation(LinearLayout.HORIZONTAL);
        var baLp = new LinearLayout.LayoutParams(-1, -2);
        baLp.topMargin = dp(activity, 8);
        bankCard.addView(bankActions, baLp);
        boolean hasManualAcct = snapshot.bankAccounts().stream()
            .anyMatch(a -> a.sourceKind() == CommitmentModels.BalanceSourceKind.MANUAL);
        bankActions.addView(chipButton(activity, "Set Manual Balance", WorkbenchChipView.State.NORMAL, theme, () ->
            showManualBalanceDialog(activity, snapshot.bankBalancePaise(), cb)));
        if (hasManualAcct) {
            var clr = chipButton(activity, "Use SMS Balance", WorkbenchChipView.State.NORMAL, theme, cb::onClearManualBalance);
            ((LinearLayout.LayoutParams) clr.getLayoutParams()).setMarginStart(dp(activity, 8));
            bankActions.addView(clr);
        }

        // 3. Credit Card Liabilities
        var cardBox = new WorkbenchCardView(activity);
        cardBox.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        addSpacedCard(activity, root, cardBox, 12);
        addSectionHeader(activity, cardBox, theme, "Credit-Card Outstanding");
        addBodyText(activity, cardBox, "Card-Financed Commitments Are Already Reflected Here to Avoid Double Deduction.", 12, theme.muted(), false);

        if (snapshot.cards().isEmpty()) {
            addBodyText(activity, cardBox, "No Active Credit-Card Balances Detected.", 14, theme.muted(), false);
        } else {
            for (var card : snapshot.cards()) {
                var row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, dp(activity, 6), 0, dp(activity, 6));

                var top = new LinearLayout(activity);
                top.setGravity(Gravity.CENTER_VERTICAL);
                var label = new TextView(activity);
                label.setText(card.label() + " · " + card.sourceKind().label);
                label.setTextSize(15);
                label.setTypeface(Typeface.DEFAULT_BOLD);
                label.setTextColor(theme.ink());
                top.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

                var amt = new MoneyTextView(activity);
                amt.setText("−" + MoneyFormat.wholePaise(card.totalLiabilityPaise()));
                amt.setTextSize(15);
                amt.setTypeface(Typeface.DEFAULT_BOLD);
                amt.setTextColor(theme.ink());
                top.addView(amt);
                row.addView(top);

                var parts = new ArrayList<String>();
                if (card.reportedOutstandingPaise() > 0L) parts.add("Reported " + MoneyFormat.wholePaise(card.reportedOutstandingPaise()));
                if (card.statementPaise() > 0L) parts.add("Statement " + MoneyFormat.wholePaise(card.statementPaise()));
                if (card.postSnapshotChargesPaise() > 0L) parts.add("+Charges " + MoneyFormat.wholePaise(card.postSnapshotChargesPaise()));
                if (card.postSnapshotRepaymentsPaise() > 0L) parts.add("−Repaid " + MoneyFormat.wholePaise(card.postSnapshotRepaymentsPaise()));
                if (card.postSnapshotRefundsPaise() > 0L) parts.add("−Refunds " + MoneyFormat.wholePaise(card.postSnapshotRefundsPaise()));
                String detail = card.reason() + (parts.isEmpty() ? "" : " (" + String.join(" · ", parts) + ")");
                addBodyText(activity, row, detail, 12, theme.muted(), false);
                cardBox.addView(row);
            }
        }
        var acctsChip = chipButton(activity, "Open Accounts & Card Settings", WorkbenchChipView.State.NORMAL, theme, cb::onOpenAccounts);
        ((LinearLayout.LayoutParams) acctsChip.getLayoutParams()).topMargin = dp(activity, 8);
        cardBox.addView(acctsChip);

        // 4. Reserved Commitments (Unpaid / Partial / Overdue)
        var activeHeaderCard = new LinearLayout(activity);
        activeHeaderCard.setOrientation(LinearLayout.VERTICAL);
        addSectionHeader(activity, activeHeaderCard, theme, "Reserved Commitments");
        root.addView(activeHeaderCard);

        var activeList = new ArrayList<CommitmentModels.CommitmentRecord>();
        var settledList = new ArrayList<CommitmentModels.CommitmentRecord>();
        for (var rec : snapshot.commitments()) {
            if (rec.includedInTotal() && rec.remainingUnpaidPaise() > 0L) activeList.add(rec);
            else settledList.add(rec);
        }

        if (activeList.isEmpty()) {
            var noneCard = new WorkbenchCardView(activity);
            noneCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            addSpacedCard(activity, root, noneCard, 12);
            addBodyText(activity, noneCard, "No Unpaid EMIs, Utilities, or Subscriptions Reserved This Month.", 14, theme.muted(), false);
        } else {
            for (var rec : activeList) {
                root.addView(buildCommitmentCard(
                    activity, theme, rec, snapshot.uncertainMatches().getOrDefault(rec.id(), Collections.emptyList()),
                    messages, zone, true, cb
                ));
            }
        }

        // 5. Settled, Card-Financed, Skipped & Excluded Items
        if (!settledList.isEmpty() || !snapshot.excludedItems().isEmpty()) {
            var settledHdr = new LinearLayout(activity);
            settledHdr.setOrientation(LinearLayout.VERTICAL);
            addSectionHeader(activity, settledHdr, theme, "Paid, Card-Paid & Excluded");
            root.addView(settledHdr);

            for (var rec : settledList) {
                root.addView(buildCommitmentCard(
                    activity, theme, rec, Collections.emptyList(), messages, zone, false, cb
                ));
            }
            for (var ex : snapshot.excludedItems()) {
                // Only show excluded items that are not already represented by a settled CommitmentRecord row.
                boolean duplicateRec = settledList.stream().anyMatch(r -> r.id().equals(ex.id()));
                if (duplicateRec) continue;
                var exCard = new WorkbenchCardView(activity);
                exCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
                var exLp = new LinearLayout.LayoutParams(-1, -2);
                exLp.bottomMargin = dp(activity, 8);
                exCard.setLayoutParams(exLp);

                var top = new LinearLayout(activity);
                top.setGravity(Gravity.CENTER_VERTICAL);
                var t = new TextView(activity);
                t.setText(ex.title() + " · " + ex.categoryLabel());
                t.setTextSize(14);
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setTextColor(theme.muted());
                top.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                var v = new MoneyTextView(activity);
                v.setText(MoneyFormat.wholePaise(ex.amountPaise()));
                v.setTextSize(14);
                v.setTextColor(theme.muted());
                top.addView(v);
                exCard.addView(top);
                addBodyText(activity, exCard, ex.reason(), 12, theme.muted(), false);
                root.addView(exCard);
            }
        }

        return root;
    }

    private static View buildCommitmentCard(
            MainActivity activity,
            ThemeTokens theme,
            CommitmentModels.CommitmentRecord rec,
            List<CommitmentModels.CandidatePayment> uncertainCandidates,
            List<Ledger.Message> messages,
            ZoneId zone,
            boolean active,
            Callbacks cb
    ) {
        var card = new WorkbenchCardView(activity);
        card.setVariant(rec.estimated() && active ? WorkbenchCardView.VARIANT_ATTENTION : WorkbenchCardView.VARIANT_SURFACE, theme);
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(activity, 10);
        card.setLayoutParams(lp);

        var topRow = new LinearLayout(activity);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        var leftCol = new LinearLayout(activity);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        var titleTv = new TextView(activity);
        titleTv.setText(rec.title());
        titleTv.setTextSize(16);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setTextColor(active ? theme.ink() : theme.muted());
        leftCol.addView(titleTv);

        String statusTag = rec.status().label
            + (rec.overdue() && active ? " · Overdue" : "")
            + (rec.estimated() ? " · Estimate" : "");
        addBodyText(activity, leftCol, rec.category().label + " · " + statusTag, 12,
            rec.estimated() || rec.overdue() ? theme.attention() : theme.muted(), rec.estimated() || rec.overdue());
        topRow.addView(leftCol, new LinearLayout.LayoutParams(0, -2, 1f));

        var amtCol = new LinearLayout(activity);
        amtCol.setOrientation(LinearLayout.VERTICAL);
        amtCol.setGravity(Gravity.END);
        var amtTv = new MoneyTextView(activity);
        amtTv.setText(active
            ? "−" + MoneyFormat.wholePaise(rec.remainingUnpaidPaise())
            : MoneyFormat.wholePaise(rec.amountPaise()));
        amtTv.setTextSize(17);
        amtTv.setTypeface(Typeface.DEFAULT_BOLD);
        amtTv.setTextColor(active ? theme.ink() : theme.muted());
        amtCol.addView(amtTv);
        if (active && rec.paidPaise() > 0L) {
            addBodyText(activity, amtCol, "Of " + MoneyFormat.wholePaise(rec.amountPaise()), 11, theme.muted(), false);
        }
        topRow.addView(amtCol);
        card.addView(topRow);

        var metaParts = new ArrayList<String>();
        if (rec.dueDate() != null) metaParts.add("Due " + SHORT_DATE.format(rec.dueDate()));
        metaParts.add(rec.recurrence().label);
        if (!rec.accountHint().isEmpty()) metaParts.add(rec.accountHint());
        metaParts.add(formatSourceLabel(rec.sourceRef()));
        addBodyText(activity, card, String.join(" · ", metaParts), 12, theme.muted(), false);

        if (!rec.reason().isEmpty()) {
            addBodyText(activity, card, rec.reason(), 12,
                rec.cardFinanced() || rec.status() == CommitmentModels.CommitmentStatus.PAID ? theme.income() : theme.muted(), false);
        }

        // Uncertain payment links for review
        for (var cand : uncertainCandidates) {
            var revRow = new LinearLayout(activity);
            revRow.setOrientation(LinearLayout.VERTICAL);
            revRow.setBackground(ThemeAttrs.rounded(activity, theme.surfaceRaised(), 10, theme.divider()));
            revRow.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8));
            var rLp = new LinearLayout.LayoutParams(-1, -2);
            rLp.topMargin = dp(activity, 8);
            card.addView(revRow, rLp);

            addBodyText(activity, revRow,
                "Possible Payment Match: " + cand.label() + " · " + MoneyFormat.wholePaise(cand.amountPaise())
                    + (cand.date() != null ? " (" + SHORT_DATE.format(cand.date()) + ")" : ""),
                13, theme.ink(), true);
            addBodyText(activity, revRow, cand.methodLabel() + " · " + cand.note(), 12, theme.muted(), false);

            var revBtns = new LinearLayout(activity);
            revBtns.setOrientation(LinearLayout.HORIZONTAL);
            var rbLp = new LinearLayout.LayoutParams(-1, -2);
            rbLp.topMargin = dp(activity, 6);
            revRow.addView(revBtns, rbLp);

            var linkChip = chipButton(activity, "Link Payment", WorkbenchChipView.State.ACTIVE, theme, () ->
                cb.onMarkPaid(rec, rec.paidPaise() + cand.amountPaise(), cand.fingerprint()));
            ((LinearLayout.LayoutParams) linkChip.getLayoutParams()).setMarginEnd(dp(activity, 8));
            revBtns.addView(linkChip);

            revBtns.addView(chipButton(activity, "Not a Match", WorkbenchChipView.State.NORMAL, theme, () ->
                cb.onRejectCandidate(rec, cand.fingerprint())));
        }

        // Action strip (>= 48dp touch targets)
        var actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        var actLp = new LinearLayout.LayoutParams(-1, -2);
        actLp.topMargin = dp(activity, 10);
        card.addView(actions, actLp);

        if (active) {
            var paidBtn = chipButton(activity, "Mark Paid", WorkbenchChipView.State.ACTIVE, theme, () ->
                showMarkPaidDialog(activity, rec, messages, zone, cb));
            ((LinearLayout.LayoutParams) paidBtn.getLayoutParams()).setMarginEnd(dp(activity, 8));
            actions.addView(paidBtn);

            var editBtn = chipButton(activity, "Edit", WorkbenchChipView.State.NORMAL, theme, () ->
                showCommitmentDialog(activity, theme, rec, LocalDate.now(zone), cb));
            ((LinearLayout.LayoutParams) editBtn.getLayoutParams()).setMarginEnd(dp(activity, 8));
            actions.addView(editBtn);

            var skipBtn = chipButton(activity, "Skip", WorkbenchChipView.State.NORMAL, theme, () ->
                cb.onSetSkipped(rec, true));
            actions.addView(skipBtn);
        } else {
            var reopenBtn = chipButton(activity, "Reopen", WorkbenchChipView.State.NORMAL, theme, () ->
                cb.onSetSkipped(rec, false));
            ((LinearLayout.LayoutParams) reopenBtn.getLayoutParams()).setMarginEnd(dp(activity, 8));
            actions.addView(reopenBtn);

            var editBtn = chipButton(activity, "Edit", WorkbenchChipView.State.NORMAL, theme, () ->
                showCommitmentDialog(activity, theme, rec, LocalDate.now(zone), cb));
            actions.addView(editBtn);
        }

        String inspectFp = !rec.linkedPaymentIds().isEmpty() ? rec.linkedPaymentIds().get(0)
            : (rec.sourceRef().startsWith("sms:") ? rec.sourceRef().substring(4) : "");
        if (!inspectFp.isEmpty()) {
            var inspectBtn = chipButton(activity, "Inspect SMS", WorkbenchChipView.State.NORMAL, theme, () ->
                cb.onInspectSms(inspectFp));
            ((LinearLayout.LayoutParams) inspectBtn.getLayoutParams()).setMarginStart(dp(activity, 8));
            actions.addView(inspectBtn);
        }

        return card;
    }

    // ---- Dialogs ----

    static void showCommitmentDialog(
            MainActivity activity,
            ThemeTokens theme,
            CommitmentModels.CommitmentRecord editing,
            LocalDate defaultDate,
            Callbacks cb
    ) {
        var panel = new LinearLayout(activity.dialogContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        panel.setPadding(pad, dp(activity, 12), pad, pad);

        var catGroup = new RadioGroup(activity.dialogContext());
        var cats = CommitmentModels.CommitmentCategory.values();
        int preCat = editing == null ? 0 : editing.category().ordinal();
        for (int i = 0; i < cats.length; i++) {
            var rb = new RadioButton(activity.dialogContext());
            rb.setText(cats[i].label);
            rb.setId(View.generateViewId());
            rb.setTag(cats[i]);
            catGroup.addView(rb);
            if (i == preCat) rb.setChecked(true);
        }
        panel.addView(catGroup);

        var titleInput = labeledField(activity, panel, "Merchant, Lender, or Service Name",
            editing == null ? "" : editing.title(), InputType.TYPE_CLASS_TEXT);
        var amtInput = labeledField(activity, panel, "Monthly / Due Amount (₹)",
            editing == null ? "" : CategorySplit.rupees(editing.amountPaise()).stripTrailingZeros().toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        var dateInput = labeledField(activity, panel, "Due Date (YYYY-MM-DD)",
            (editing != null && editing.dueDate() != null ? editing.dueDate() : defaultDate).toString(),
            InputType.TYPE_CLASS_DATETIME);
        var acctInput = labeledField(activity, panel, "Payment Account or Card (Optional)",
            editing == null ? "" : editing.accountHint(), InputType.TYPE_CLASS_TEXT);

        var recGroup = new RadioGroup(activity.dialogContext());
        var recMonth = new RadioButton(activity.dialogContext());
        recMonth.setText("Repeats Monthly");
        recMonth.setId(View.generateViewId());
        var recOne = new RadioButton(activity.dialogContext());
        recOne.setText("One-Time Obligation");
        recOne.setId(View.generateViewId());
        recGroup.addView(recMonth);
        recGroup.addView(recOne);
        boolean isMonthly = editing == null || editing.recurrence() == CommitmentModels.CommitmentRecurrence.MONTHLY;
        recMonth.setChecked(isMonthly);
        recOne.setChecked(!isMonthly);
        panel.addView(recGroup);

        var scroll = new ScrollView(activity.dialogContext());
        scroll.addView(panel);

        var dialog = new AlertDialog.Builder(activity.dialogContext())
            .setTitle(editing == null ? "Add Commitment" : "Edit Commitment")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save Changes", null)
            .show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String title = titleInput.getText().toString().trim();
            if (title.isEmpty()) {
                titleInput.setError("Enter a Name");
                return;
            }
            long paise;
            try {
                BigDecimal val = new BigDecimal(amtInput.getText().toString().trim().replace(",", ""));
                if (val.signum() <= 0) throw new IllegalArgumentException();
                paise = CategorySplit.paise(val);
            } catch (Exception bad) {
                amtInput.setError("Enter a Positive Amount");
                return;
            }
            LocalDate due;
            try {
                due = LocalDate.parse(dateInput.getText().toString().trim());
            } catch (Exception bad) {
                dateInput.setError("Use YYYY-MM-DD Format");
                return;
            }
            var selectedCatBtn = panel.findViewById(catGroup.getCheckedRadioButtonId());
            var cat = selectedCatBtn != null && selectedCatBtn.getTag() instanceof CommitmentModels.CommitmentCategory c
                ? c : CommitmentModels.CommitmentCategory.EMI_LOAN;
            var rec = recMonth.isChecked()
                ? CommitmentModels.CommitmentRecurrence.MONTHLY
                : CommitmentModels.CommitmentRecurrence.ONE_TIME;
            String acct = acctInput.getText().toString().trim();

            dialog.dismiss();
            if (editing == null) cb.onAddCommitment(cat, title, paise, due, rec, acct);
            else cb.onEditCommitment(editing, cat, title, paise, due, rec, acct);
        });
    }

    private static void showMarkPaidDialog(
            MainActivity activity,
            CommitmentModels.CommitmentRecord rec,
            List<Ledger.Message> messages,
            ZoneId zone,
            Callbacks cb
    ) {
        var options = new ArrayList<String>();
        options.add("Mark Fully Paid (" + MoneyFormat.wholePaise(rec.remainingUnpaidPaise()) + ")");
        options.add("Record Partial Payment");
        options.add("Link Recent Payment SMS");

        new AlertDialog.Builder(activity.dialogContext())
            .setTitle(rec.title())
            .setItems(options.toArray(new String[0]), (d, which) -> {
                if (which == 0) {
                    cb.onMarkPaid(rec, rec.amountPaise(), null);
                } else if (which == 1) {
                    showPartialPaymentDialog(activity, rec, cb);
                } else {
                    showLinkSmsPicker(activity, rec, messages, zone, cb);
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private static void showPartialPaymentDialog(
            MainActivity activity,
            CommitmentModels.CommitmentRecord rec,
            Callbacks cb
    ) {
        var panel = new LinearLayout(activity.dialogContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        panel.setPadding(pad, dp(activity, 12), pad, pad);

        var input = labeledField(activity, panel, "Additional Payment Amount (₹)", "",
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        var dialog = new AlertDialog.Builder(activity.dialogContext())
            .setTitle("Record Partial Payment")
            .setMessage("Total Paid Will Reduce Remaining Reserve For " + rec.title() + ".")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save Payment", null)
            .show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                BigDecimal addRupees = new BigDecimal(input.getText().toString().trim().replace(",", ""));
                if (addRupees.signum() <= 0) throw new IllegalArgumentException();
                long addPaise = CategorySplit.paise(addRupees);
                dialog.dismiss();
                cb.onMarkPaid(rec, rec.paidPaise() + addPaise, null);
            } catch (Exception bad) {
                input.setError("Enter a Positive Amount");
            }
        });
    }

    private static void showLinkSmsPicker(
            MainActivity activity,
            CommitmentModels.CommitmentRecord rec,
            List<Ledger.Message> messages,
            ZoneId zone,
            Callbacks cb
    ) {
        long cutoff = System.currentTimeMillis() - 45L * 86_400_000L;
        var candidates = new ArrayList<Ledger.Message>();
        if (messages != null) {
            for (var m : messages) {
                if (m.date < cutoff || m.transaction() == null) continue;
                var k = m.transaction().kind;
                if (k != FinanceSms.Kind.EXPENSE && k != FinanceSms.Kind.TRANSFER) continue;
                if (FinanceSms.cardPayment(m.body)) continue;
                candidates.add(m);
            }
        }
        candidates.sort((a, b) -> Long.compare(b.date, a.date));
        int cap = Math.min(candidates.size(), 25);
        if (cap == 0) {
            android.widget.Toast.makeText(
                activity.dialogContext(), "No Recent Payment SMS Found to Link", android.widget.Toast.LENGTH_SHORT
            ).show();
            return;
        }
        var shown = candidates.subList(0, cap);
        String[] labels = shown.stream()
            .map(m -> DailyLedger.vendor(m) + " · " + MoneyFormat.wholePaise(CategorySplit.paise(m.transaction().amount))
                + " · " + SHORT_DATE.format(Instant.ofEpochMilli(m.date).atZone(zone)))
            .toArray(String[]::new);

        new AlertDialog.Builder(activity.dialogContext())
            .setTitle("Link Payment SMS")
            .setItems(labels, (d, idx) -> {
                var picked = shown.get(idx);
                long txPaise = CategorySplit.paise(picked.transaction().amount);
                cb.onMarkPaid(rec, rec.paidPaise() + txPaise, picked.fingerprint());
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private static void showManualBalanceDialog(
            MainActivity activity,
            long currentPaise,
            Callbacks cb
    ) {
        var panel = new LinearLayout(activity.dialogContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        panel.setPadding(pad, dp(activity, 12), pad, pad);

        var input = labeledField(activity, panel, "Current Combined Bank Balance (₹)",
            currentPaise > 0L ? CategorySplit.rupees(currentPaise).stripTrailingZeros().toPlainString() : "",
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);

        var dialog = new AlertDialog.Builder(activity.dialogContext())
            .setTitle("Set Manual Bank Balance")
            .setMessage("Use When Bank SMS Balances Are Missing or Out of Date.")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save Balance", null)
            .show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                BigDecimal val = new BigDecimal(input.getText().toString().trim().replace(",", ""));
                long paise = CategorySplit.paise(val);
                dialog.dismiss();
                cb.onSetManualBalance(paise);
            } catch (Exception bad) {
                input.setError("Enter a Valid Rupee Amount");
            }
        });
    }

    // ---- UI Helpers ----

    private static void addSummaryLine(
            Context ctx,
            LinearLayout parent,
            ThemeTokens theme,
            String label,
            String value,
            int valueColor
    ) {
        var row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 4), 0, dp(ctx, 4));

        var l = new TextView(ctx);
        l.setText(label);
        l.setTextSize(14);
        l.setTextColor(theme.muted());
        row.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));

        var v = new MoneyTextView(ctx);
        v.setText(value);
        v.setTextSize(14);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(valueColor);
        row.addView(v);

        parent.addView(row);
    }

    private static void addSectionHeader(Context ctx, LinearLayout parent, ThemeTokens theme, String text) {
        var hdr = new SectionLabelView(ctx);
        hdr.setText(text);
        hdr.setTextColor(theme.muted());
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(ctx, 4);
        lp.bottomMargin = dp(ctx, 6);
        parent.addView(hdr, lp);
    }

    private static TextView addBodyText(
            Context ctx,
            LinearLayout parent,
            String text,
            int sizeSp,
            int color,
            boolean bold
    ) {
        var tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(tv);
        return tv;
    }

    private static Button primaryButton(MainActivity activity, String label, ThemeTokens theme, Runnable action) {
        var btn = new WorkbenchPrimaryButton(activity);
        btn.setText(label);
        btn.setVariant(WorkbenchPrimaryButton.Variant.ROSE, theme);
        btn.setMinimumHeight(dp(activity, 48));
        btn.setMinHeight(dp(activity, 48));
        btn.setOnClickListener(v -> action.run());
        return btn;
    }

    private static WorkbenchChipView chipButton(
            MainActivity activity,
            String label,
            WorkbenchChipView.State state,
            ThemeTokens theme,
            Runnable action
    ) {
        var chip = new WorkbenchChipView(activity);
        chip.setText(label);
        chip.setChipState(state, theme);
        chip.setPadding(dp(activity, 12), dp(activity, 4), dp(activity, 12), dp(activity, 4));
        chip.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        chip.setOnClickListener(v -> action.run());
        return chip;
    }

    private static EditText labeledField(MainActivity activity, LinearLayout host, String hint, String value, int inputType) {
        var lbl = new TextView(activity.dialogContext());
        lbl.setText(hint);
        lbl.setTextSize(13);
        lbl.setPadding(0, dp(activity, 8), 0, dp(activity, 2));
        host.addView(lbl);

        var et = new EditText(activity.dialogContext());
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setText(value);
        host.addView(et);
        return et;
    }

    private static void addSpacedCard(Context ctx, LinearLayout root, View card, int bottomDp) {
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(ctx, bottomDp);
        root.addView(card, lp);
    }

    private static String formatTime(long ms, ZoneId zone) {
        return ms <= 0L ? "" : SHORT_TIME.format(Instant.ofEpochMilli(ms).atZone(zone));
    }

    private static String formatSourceLabel(String src) {
        if (src == null || src.isEmpty()) return "Saved Record";
        if (src.startsWith("sms:")) return "SMS Reminder";
        if (src.startsWith("recurring:")) return "Recurring History";
        if (src.startsWith("expectedemi:")) return "EMI Tracker";
        if (src.startsWith("manualbill:") || src.startsWith("manual:")) return "Manual Entry";
        return "Saved Record";
    }

    private static int dp(Context ctx, int d) {
        return ThemeAttrs.dp(ctx, d);
    }
}
