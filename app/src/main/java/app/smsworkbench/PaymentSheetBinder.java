package app.smsworkbench;
import app.smsworkbench.domain.text.SmsNumbers;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Binds res/layout/screen_payment.xml matching Redesign Page 5 and Section 7.5 rules. */
final class PaymentSheetBinder {
    interface Callbacks {
        void onFlowChanged(FlowType nextFlow, String pairedFp, PayeeRule optionalRule, String undoMsg);
        void onCategoryChanged(String categoryId, PayeeRule optionalRule);
        void onCreateCategoryAndApply(String newCategoryName, PayeeRule optionalRule);
        void onSaveNoteAndTag(String note, String tripTag);
        void openSplitByCategory();
        void openSplitWithPeople();
        void openMapPin();
        void attachSmsActions(LinearLayout actionsHost);
        void onSetSalaryOverride(Boolean salaryOrNull);
    }

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH);

    private PaymentSheetBinder() {}

    private static int countOtherPayments(List<Ledger.Message> allMessages, DailyLedger daily,
                                          Ledger.Message message, String payeeKey) {
        int otherCount = 0;
        if (!payeeKey.isEmpty()) {
            String myFp = message.fingerprint();
            for (var m : allMessages) {
                if (m.fingerprint().equals(myFp) || m.transaction() == null || m.transaction().kind == FinanceSms.Kind.BILL) continue;
                if (daily.flowTypeSource(m) == FlowTypeSource.USER) continue;
                String k = PayeeRule.normalizeKey(CategoryReview.merchant(m));
                if (k.isEmpty()) {
                    var mp = TransactionParties.from(m, m.transaction().kind == FinanceSms.Kind.CREDIT);
                    k = PayeeRule.normalizeKey(m.transaction().kind == FinanceSms.Kind.CREDIT ? mp.from() : mp.to());
                }
                if (payeeKey.equals(k)) otherCount++;
            }
        }
        return otherCount;
    }

    static View inflateAndBind(
            MainActivity activity,
            LinearLayout container,
            ThemeTokens theme,
            Ledger.Message message,
            FinanceSms.Transaction tx,
            BigDecimal displayedAmount,
            List<Ledger.Message> allMessages,
            DailyLedger daily,
            TransferDetector.Suggestion suggestion,
            Map<String, PayeeRule> rules,
            ZoneId zone,
            String activeUndoLabel,
            Runnable onUndo,
            Runnable onDismissUndo,
            Callbacks cb
    ) {
        View root = LayoutInflater.from(activity).inflate(R.layout.screen_payment, container, false);
        boolean credit = tx.kind == FinanceSms.Kind.CREDIT || tx.kind == FinanceSms.Kind.REFUND;
        boolean expense = tx.kind == FinanceSms.Kind.EXPENSE;
        BigDecimal amount = displayedAmount == null ? tx.amount : displayedAmount;

        LinearLayout undoSlot = root.findViewById(R.id.payment_undo_slot);
        WorkbenchCardView heroCard = root.findViewById(R.id.payment_hero_card);
        SectionLabelView heroKicker = root.findViewById(R.id.payment_hero_kicker);
        TextView heroParty = root.findViewById(R.id.payment_hero_party);
        MoneyTextView heroAmount = root.findViewById(R.id.payment_hero_amount);
        TextView heroMeta = root.findViewById(R.id.payment_hero_meta);
        SectionLabelView flowLabel = root.findViewById(R.id.payment_flow_label);
        LinearLayout flowRow = root.findViewById(R.id.payment_flow_row);
        TextView transferHint = root.findViewById(R.id.payment_transfer_hint);
        WorkbenchCardView notMeCard = root.findViewById(R.id.payment_not_me_card);
        LinearLayout catSection = root.findViewById(R.id.payment_category_section);
        TextView catNow = root.findViewById(R.id.payment_category_now);
        LinearLayout catGrid = root.findViewById(R.id.payment_category_grid);
        WorkbenchCardView noteCard = root.findViewById(R.id.payment_note_card);
        ImageView noteIcon = root.findViewById(R.id.payment_note_icon);
        TextView noteText = root.findViewById(R.id.payment_note_text);
        WorkbenchCardView rememberCard = root.findViewById(R.id.payment_remember_card);
        TextView rememberTitle = root.findViewById(R.id.payment_remember_title);
        TextView rememberSub = root.findViewById(R.id.payment_remember_sub);
        Switch rememberSwitch = root.findViewById(R.id.payment_remember_switch);
        LinearLayout splitsRow = root.findViewById(R.id.payment_splits_row);
        WorkbenchCardView splitCatCard = root.findViewById(R.id.payment_split_category_card);
        WorkbenchCardView splitPeopleCard = root.findViewById(R.id.payment_split_people_card);
        ImageView splitCatIcon = root.findViewById(R.id.payment_split_category_icon);
        ImageView splitPeopleIcon = root.findViewById(R.id.payment_split_people_icon);
        WorkbenchCardView locationCard = root.findViewById(R.id.payment_location_card);
        WorkbenchCardView smsCard = root.findViewById(R.id.payment_sms_card);
        LinearLayout smsHeader = root.findViewById(R.id.payment_sms_header);
        TextView smsTitle = root.findViewById(R.id.payment_sms_title);
        ImageView smsChev = root.findViewById(R.id.payment_sms_chev);
        LinearLayout smsBodyContainer = root.findViewById(R.id.payment_sms_body_container);
        TextView smsBody = root.findViewById(R.id.payment_sms_body);
        LinearLayout smsActions = root.findViewById(R.id.payment_sms_actions);

        if (activeUndoLabel != null && onUndo != null) {
            undoSlot.setVisibility(View.VISIBLE);
            var bar = new WorkbenchUndoBarView(activity);
            bar.bind(activeUndoLabel, theme, onUndo, () -> {
                undoSlot.setVisibility(View.GONE);
                if (onDismissUndo != null) onDismissUndo.run();
            });
            undoSlot.addView(bar);
        }

        FlowType currentFlow = daily.flowType(message, rules);
        FlowTypeSource currentFlowSource = daily.flowTypeSource(message);

        // Hero card
        heroCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        var parties = TransactionParties.from(message, credit);
        String party = credit ? parties.from() : expense ? parties.to() : "";
        boolean isCardBillPayment = FinanceSms.cardPayment(message.body) && tx.kind == FinanceSms.Kind.TRANSFER;
        String kicker = isCardBillPayment ? "Card Bill Payment"
            : credit ? "Received From"
            : currentFlow == FlowType.TRANSFER ? "Transfer"
            : currentFlow == FlowType.EXCLUDED ? "Excluded Payment"
            : currentFlow == FlowType.NOT_ME ? "Flagged Not Me"
            : "Sent To";
        heroKicker.setText(kicker);
        heroParty.setText(party.isEmpty() ? activity.sender(message) : party);
        heroAmount.setText((credit ? "+" : "") + MoneyFormat.compact(amount));
        int heroAmtColor = currentFlow == FlowType.INCOME ? theme.income()
            : currentFlow == FlowType.SPEND ? theme.ink() : theme.muted();
        heroAmount.setTextColor(heroAmtColor);

        String acct = BankBalances.accountLabel(message, daily);
        String whenStr = WHEN.format(Trip.effectiveInstant(message, zone).atZone(zone));
        String meta = activity.paymentMethod(message) + " · " + whenStr + (acct.isEmpty() ? "" : " · " + acct);
        heroMeta.setText(meta);

        // Remember Payee details
        String rawPayee = CategoryReview.merchant(message);
        if (rawPayee.isEmpty()) rawPayee = party.isEmpty() ? activity.sender(message) : party;
        String payeeKey = PayeeRule.normalizeKey(rawPayee);
        String payeeDisplay = rawPayee.isEmpty() ? "This Payee" : rawPayee;
        boolean showRemember = tx.kind != FinanceSms.Kind.BILL && !payeeKey.isEmpty() && currentFlow != FlowType.NOT_ME;
        if (showRemember) {
            rememberCard.setVisibility(View.VISIBLE);
            rememberCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            rememberTitle.setText("Remember for " + payeeDisplay);
            rememberSub.setText("Applies to matching payments");
            activity.readPayeeCount(() -> countOtherPayments(allMessages, daily, message, payeeKey), count -> {
                if (count == null || !rememberSub.isAttachedToWindow()) return;
                rememberSub.setText(count > 0
                    ? "Applies to " + count + (count == 1 ? " other payment" : " other payments")
                    : "Applies to future payments");
            });
            rememberSwitch.setChecked(true);
        }

        // What was this? 3-way control
        if (tx.kind == FinanceSms.Kind.BILL) {
            flowLabel.setVisibility(View.GONE);
            flowRow.setVisibility(View.GONE);
        } else {
            FlowType firstType = credit ? FlowType.INCOME : FlowType.SPEND;
            String firstLabel = credit ? "Income" : "Spending";
            boolean firstActive = currentFlow == firstType;
            boolean xferActive = currentFlow == FlowType.TRANSFER || currentFlow == FlowType.EXCLUDED;
            boolean notMeActive = currentFlow == FlowType.NOT_ME;
            String pairFp = suggestion != null
                ? (message.fingerprint().equals(suggestion.debit().fingerprint())
                    ? (suggestion.credit() == null ? null : suggestion.credit().fingerprint())
                    : suggestion.debit().fingerprint())
                : null;

            String currentCat = daily.category(message).isEmpty() ? Ledger.category(message) : daily.category(message);
            addFlowPill(activity, flowRow, firstLabel, firstActive ? WorkbenchChipView.State.ACTIVE : WorkbenchChipView.State.NORMAL, theme, () -> {
                PayeeRule rule = !payeeKey.isEmpty() && rememberSwitch.isChecked()
                    ? new PayeeRule(payeeKey, firstType, firstType == FlowType.SPEND ? currentCat : null, System.currentTimeMillis()) : null;
                cb.onFlowChanged(firstType, null, rule, "Marked as " + firstLabel);
            });
            boolean highlightTransferAmber = suggestion != null && xferActive || (suggestion != null && currentFlowSource == FlowTypeSource.AUTO);
            WorkbenchChipView.State xferState = xferActive
                ? (highlightTransferAmber ? WorkbenchChipView.State.ATTENTION : WorkbenchChipView.State.ACTIVE)
                : (suggestion != null ? WorkbenchChipView.State.ATTENTION : WorkbenchChipView.State.NORMAL);
            addFlowPill(activity, flowRow, "Transfer", xferState, theme, () -> {
                PayeeRule rule = !payeeKey.isEmpty() && rememberSwitch.isChecked() && pairFp == null
                    ? new PayeeRule(payeeKey, FlowType.TRANSFER, null, System.currentTimeMillis()) : null;
                cb.onFlowChanged(FlowType.TRANSFER, pairFp, rule, "Marked as Transfer · Not Spending");
            });
            addFlowPill(activity, flowRow, "Not Me", notMeActive ? WorkbenchChipView.State.ATTENTION : WorkbenchChipView.State.NORMAL, theme, () ->
                cb.onFlowChanged(FlowType.NOT_ME, null, null, "Flagged as Not Me · Alert Added"));

            if (suggestion != null && currentFlow == FlowType.SPEND && currentFlowSource == FlowTypeSource.AUTO) {
                transferHint.setVisibility(View.VISIBLE);
                transferHint.setText(suggestion.reason() + ", so this may be a transfer.");
                transferHint.setTextColor(theme.attention());
            }
        }

        // Not Me guidance card (only SMS numbers parsed cleanly)
        if (currentFlow == FlowType.NOT_ME) {
            notMeCard.setVisibility(View.VISIBLE);
            notMeCard.setVariant(WorkbenchCardView.VARIANT_ATTENTION, theme);
            var h = new TextView(activity);
            h.setText("What to Do Next");
            h.setTextSize(15);
            h.setTypeface(Typeface.DEFAULT_BOLD);
            h.setTextColor(theme.ink());
            notMeCard.addView(h);
            var phones = SmsNumbers.phoneNumbers(message.body);
            var b = new TextView(activity);
            b.setText("Block UPI in your bank app and call your bank."
                + (phones.isEmpty() ? "" : "\nNumbers found in SMS: " + String.join(", ", phones)));
            b.setTextSize(13);
            b.setTextColor(theme.muted());
            b.setPadding(0, ThemeAttrs.dp(activity, 4), 0, 0);
            notMeCard.addView(b);
        }

        // Category chips section (when flowType == SPEND)
        if (expense && currentFlow == FlowType.SPEND) {
            catSection.setVisibility(View.VISIBLE);
            String resolvedCat = resolveCategory(message, daily, rules);
            catNow.setText("Now: " + daily.displayName(resolvedCat));
            populateCategoryChips(activity, catGrid, theme, daily, resolvedCat, payeeKey, rememberSwitch, cb);
        }

        // Note / Trip tag card
        noteCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        noteIcon.setColorFilter(theme.muted());
        String savedNote = daily.note(message);
        String savedTag = daily.get("triptag:" + message.fingerprint());
        if (savedTag.isEmpty()) savedTag = daily.tags(message);
        String combinedNote = "";
        if (!savedNote.isEmpty() && !savedTag.isEmpty()) combinedNote = savedNote + " · #" + savedTag;
        else if (!savedNote.isEmpty()) combinedNote = savedNote;
        else if (!savedTag.isEmpty()) combinedNote = "#" + savedTag;
        noteText.setText(combinedNote.isEmpty() ? "Add a note or trip tag" : combinedNote);
        noteText.setTextColor(combinedNote.isEmpty() ? theme.muted() : theme.ink());
        final String curNote = savedNote;
        final String curTag = savedTag;
        noteCard.setOnClickListener(v -> showNoteTagDialog(activity, curNote, curTag, cb));

        // Splits row
        if (expense) {
            splitsRow.setVisibility(View.VISIBLE);
            splitCatCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            splitPeopleCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            splitCatIcon.setColorFilter(theme.accent());
            splitPeopleIcon.setColorFilter(theme.accent());
            splitCatCard.setOnClickListener(v -> cb.openSplitByCategory());
            splitPeopleCard.setOnClickListener(v -> cb.openSplitWithPeople());

            String place = ExpenseLocation.read(activity, message);
            locationCard.setVisibility(View.VISIBLE);
            locationCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            var locTitle = new TextView(activity);
            locTitle.setText(place == null ? "Expense Location" : "Saved Pin · " + place);
            locTitle.setTextSize(14);
            locTitle.setTextColor(theme.ink());
            locationCard.addView(locTitle);
            locationCard.setOnClickListener(v -> cb.openMapPin());
        } else if (tx.kind == FinanceSms.Kind.CREDIT) {
            boolean forced = SalaryDetector.isUserForcedSalary(message, daily);
            boolean rejected = SalaryDetector.isUserRejectedSalary(message, daily);
            boolean autoSal = SalaryDetector.isKeywordSalary(message);
            boolean activeSalary = !rejected && (forced || autoSal);
            locationCard.setVisibility(View.VISIBLE);
            locationCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
            var salTitle = new TextView(activity);
            salTitle.setText(activeSalary
                ? "Salary Credit · Tap to Change Classification"
                : "Credit Income · Tap to Mark As Salary");
            salTitle.setTextSize(14);
            salTitle.setTextColor(activeSalary ? theme.income() : theme.ink());
            locationCard.addView(salTitle);
            locationCard.setOnClickListener(v -> {
                String[] choices = {"Mark As Salary Credit", "Not Salary Credit", "Use Automatic Detection"};
                PrivacyDialog.builder(activity)
                    .setTitle("Salary Classification")
                    .setItems(choices, (d, idx) ->
                        cb.onSetSalaryOverride(idx == 0 ? Boolean.TRUE : idx == 1 ? Boolean.FALSE : null))
                    .setNegativeButton("Cancel", null)
                    .show();
            });
        }

        // Collapsible Original SMS (collapsed by default)
        smsCard.setVariant(WorkbenchCardView.VARIANT_SURFACE, theme);
        String senderLabel = message.sender.isEmpty() ? "SMS" : message.sender;
        smsTitle.setText("Original SMS · " + senderLabel);
        smsChev.setColorFilter(theme.muted());
        smsBody.setText(message.body);
        cb.attachSmsActions(smsActions);
        smsHeader.setOnClickListener(v -> {
            boolean open = smsBodyContainer.getVisibility() == View.VISIBLE;
            smsBodyContainer.setVisibility(open ? View.GONE : View.VISIBLE);
            smsChev.setRotation(open ? 0f : 180f);
        });

        return root;
    }

    private static String resolveCategory(Ledger.Message m, DailyLedger daily, Map<String, PayeeRule> rules) {
        String explicit = daily.category(m);
        if (!explicit.isEmpty()) return explicit;
        if (m.categoryOverride != null && !m.categoryOverride.isEmpty()) return m.categoryOverride;
        String key = PayeeRule.normalizeKey(CategoryReview.merchant(m));
        if (!key.isEmpty() && rules != null && rules.containsKey(key)) {
            var r = rules.get(key);
            if (r.category() != null && !r.category().isEmpty()) return r.category();
        }
        return Ledger.category(m);
    }

    private static void addFlowPill(
            MainActivity activity,
            LinearLayout row,
            String label,
            WorkbenchChipView.State state,
            ThemeTokens theme,
            Runnable onClick
    ) {
        var chip = new WorkbenchChipView(activity);
        chip.setText(label);
        chip.setChipState(state, theme);
        chip.setPadding(ThemeAttrs.dp(activity, 8), ThemeAttrs.dp(activity, 6), ThemeAttrs.dp(activity, 8), ThemeAttrs.dp(activity, 6));
        chip.setOnClickListener(v -> onClick.run());
        var lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.setMarginStart(ThemeAttrs.dp(activity, 8));
        row.addView(chip, lp);
    }

    private static void populateCategoryChips(
            MainActivity activity,
            LinearLayout grid,
            ThemeTokens theme,
            DailyLedger daily,
            String activeCategory,
            String payeeKey,
            Switch rememberSwitch,
            Callbacks cb
    ) {
        var cats = new ArrayList<>(daily.categories());
        LinearLayout currentRow = null;
        int col = 0;
        for (int i = 0; i <= cats.size(); i++) {
            if (currentRow == null || col >= 3) {
                currentRow = new LinearLayout(activity);
                currentRow.setOrientation(LinearLayout.HORIZONTAL);
                var rLp = new LinearLayout.LayoutParams(-1, -2);
                rLp.bottomMargin = ThemeAttrs.dp(activity, 8);
                grid.addView(currentRow, rLp);
                col = 0;
            }
            var chip = new WorkbenchChipView(activity);
            if (i < cats.size()) {
                String catId = cats.get(i);
                chip.setText(daily.displayName(catId));
                chip.setChipState(catId.equals(activeCategory) ? WorkbenchChipView.State.ACTIVE : WorkbenchChipView.State.NORMAL, theme);
                chip.setOnClickListener(v -> {
                    PayeeRule rule = !payeeKey.isEmpty() && rememberSwitch.isChecked()
                        ? new PayeeRule(payeeKey, FlowType.SPEND, catId, System.currentTimeMillis()) : null;
                    cb.onCategoryChanged(catId, rule);
                });
            } else {
                chip.setText("+ New");
                chip.setChipState(WorkbenchChipView.State.DASHED, theme);
                chip.setOnClickListener(v -> showNewCategoryDialog(activity, payeeKey, rememberSwitch, cb));
            }
            var lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(ThemeAttrs.dp(activity, 8));
            currentRow.addView(chip, lp);
            col++;
        }
    }

    private static void showNewCategoryDialog(
            MainActivity activity,
            String payeeKey,
            Switch rememberSwitch,
            Callbacks cb
    ) {
        var input = new EditText(activity.dialogContext());
        input.setSingleLine(true);
        input.setHint("Category Name");
        var dialog = PrivacyDialog.builder(activity)
            .setTitle("New Category")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add", null)
            .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("Enter a category name.");
                return;
            }
            PayeeRule rule = !payeeKey.isEmpty() && rememberSwitch.isChecked()
                ? new PayeeRule(payeeKey, FlowType.SPEND, name, System.currentTimeMillis()) : null;
            dialog.dismiss();
            cb.onCreateCategoryAndApply(name, rule);
        });
    }

    private static void showNoteTagDialog(
            MainActivity activity,
            String currentNote,
            String currentTag,
            Callbacks cb
    ) {
        var box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ThemeAttrs.dp(activity, 20), ThemeAttrs.dp(activity, 8), ThemeAttrs.dp(activity, 20), 0);

        var noteInput = new EditText(activity.dialogContext());
        noteInput.setHint("Note (optional)");
        noteInput.setText(currentNote);
        box.addView(noteInput);

        var tagInput = new EditText(activity.dialogContext());
        tagInput.setHint("Trip tag, e.g. Goa Dec (optional)");
        tagInput.setSingleLine(true);
        tagInput.setInputType(InputType.TYPE_CLASS_TEXT);
        tagInput.setText(currentTag);
        box.addView(tagInput);

        PrivacyDialog.builder(activity)
            .setTitle("Note & Trip Tag")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (d, w) -> cb.onSaveNoteAndTag(
                noteInput.getText().toString().trim(),
                tagInput.getText().toString().trim()))
            .show();
    }
}
