package app.smsworkbench;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Coordinates category editing dialogs, category splits, people splits, and repayment tracking. */
final class CategoryDialogCoordinator {
    private CategoryDialogCoordinator() {}

    private record SplitRow(Spinner category, EditText amount) {}
    private record PersonRow(EditText name, EditText amount, EditText percent, TextViewHolder preview) {}
    private record TextViewHolder(android.widget.TextView view) {}
    private record OwedLine(Ledger.Message expense, PeopleSplit.Share share) {}

    static void editCategory(MainActivity host, Ledger.Message message, Runnable returnToList, Consumer<Boolean> onPanelEdited) {
        var tx = message.transaction();
        if (tx != null && tx.kind == FinanceSms.Kind.TRANSFER && FinanceSms.cardPayment(message.body)) {
            var scroll = new ScrollView(host);
            var box = host.column();
            box.setPadding(host.dp(20), host.dp(12), host.dp(20), host.dp(12));
            scroll.addView(box);
            String suffix = TransactionParties.cardSuffix(message.body);
            host.text(box, suffix.isEmpty() ? "Card Bill Payment" : "Card Bill Payment · •••• " + suffix, 16, host.INK, true);
            host.text(box, host.money(tx.amount) + "  ·  " + MainActivity.MESSAGE_DATE.format(
                Instant.ofEpochMilli(message.date).atZone(host.zone)), 14, host.MUTED, false);
            var avlLimit = CardAccounts.availableLimit(message.body);
            if (avlLimit != null) host.text(box, "Available Limit · " + host.money(avlLimit), 14, host.MUTED, false);
            host.text(box, "This is a payment to your credit card, so it is not counted as spending.", 14, host.INK, false);
            var rawSms = host.text(box, message.body, 14, host.MUTED, false);
            rawSms.setTextIsSelectable(true);
            rawSms.setVisibility(View.GONE);
            var showSms = host.button(box, "Show Original SMS", () -> {});
            showSms.setOnClickListener(clicked -> {
                boolean shown = rawSms.getVisibility() == View.VISIBLE;
                rawSms.setVisibility(shown ? View.GONE : View.VISIBLE);
                showSms.setText(shown ? "Show Original SMS" : "Hide Original SMS");
            });
            PrivacyDialog.builder(host)
                .setTitle(R.string.ui_title_card_bill_payment_52238a)
                .setView(scroll)
                .setNegativeButton(returnToList == null ? "Close" : "Back", (dialog, choice) -> {
                    if (returnToList != null) returnToList.run();
                })
                .show();
            return;
        }
        if (message.hasSplit()) {
            Runnable splitDone = onPanelEdited != null ? () -> onPanelEdited.accept(true) : returnToList;
            PrivacyDialog.builder(host).setTitle(R.string.ui_title_edit_split_expense_b76a9f)
                .setItems(new String[]{"Category split", "People split and repayments", "View spend location on map"}, (view, which) -> {
                    if (which == 0) editCategorySplit(host, message, splitDone);
                    else if (which == 1) openPeopleExpense(host, message, splitDone);
                    else ExpenseLocation.openMap(host, message);
                })
                .setNegativeButton(R.string.ui_button_back_76900f, (view, choice) -> {
                    if (returnToList != null) returnToList.run();
                }).show();
            return;
        }
        var scroll = new ScrollView(host);
        var view = host.column();
        view.setPadding(host.dp(20), host.dp(8), host.dp(20), host.dp(12));
        scroll.addView(view);
        String hint = CategoryReview.merchant(message);
        String merchant = hint.isEmpty() ? host.sender(message) : hint;
        host.text(view, merchant, 17, host.INK, true);
        var transaction = message.transaction();
        if (transaction != null) {
            host.text(view, TextUtils.concat(AmountStyle.amount(host, transaction.kind, host.money(transaction.amount)),
                "  ·  " + MainActivity.MESSAGE_DATE.format(Instant.ofEpochMilli(message.date).atZone(host.zone))),
                15, host.MUTED, false);
        }
        host.button(view, "View spend location on map", () -> ExpenseLocation.openMap(host, message));
        String explicit = host.displayedCategory(message);
        String selectedOverride = explicit.isEmpty() ? message.categoryOverride : explicit;
        String currentCategory = selectedOverride == null ? Ledger.category(message) : selectedOverride;
        host.text(view, "Current category  ·  " + host.daily.displayName(currentCategory), 14, host.MINT_INK, true);
        var sms = host.text(view, message.body, 14, host.MUTED, false);
        sms.setTextIsSelectable(true);
        sms.setVisibility(View.GONE);
        var toggle = host.button(view, "Show original SMS", () -> {});
        toggle.setOnClickListener(clicked -> {
            boolean expanded = sms.getVisibility() == View.VISIBLE;
            sms.setVisibility(expanded ? View.GONE : View.VISIBLE);
            toggle.setText(expanded ? "Show original SMS" : "Hide original SMS");
        });

        Button splitAction = Ledger.expense(message) != null ? host.button(view, "Split expense", () -> {}) : null;
        Button peopleAction = Ledger.expense(message) != null
            ? host.button(view, message.hasPeople() ? "People split and repayments" : "Split with people", () -> {}) : null;

        var original = new Ledger.Message(message.sender, message.body, message.date, message.type, message.starred);
        var options = new ArrayList<String>();
        options.add(null);
        options.addAll(host.daily.categories());
        if (message.categoryOverride != null && !options.contains(message.categoryOverride)) {
            options.add(message.categoryOverride);
        }
        if (!message.hasPeople() && !options.contains(Ledger.EXCLUDED)) options.add(Ledger.EXCLUDED);
        int current = options.indexOf(selectedOverride);
        String[] labels = options.stream()
            .map(id -> id == null ? "Automatic · " + host.daily.displayName(Ledger.category(original)) : host.daily.displayName(id))
            .toArray(String[]::new);
        var picker = new OptionPicker(host, "Spending category", labels, current);
        view.addView(picker);
        if (!hint.trim().isEmpty()) {
            host.button(view, "Remember for this merchant", () -> {
                int position = picker.getSelectedItemPosition();
                if (position <= 0 || position >= options.size() || Ledger.EXCLUDED.equals(options.get(position))) {
                    host.toast("Choose a spending category first");
                    return;
                }
                String category = options.get(position), vendor = DailyLedger.key(hint);

                var snapshotDaily = host.daily;
                host.run("Finding Similar Transactions...", () -> {
                    var snapshotMessages = host.ensureMessagesLoadedForPanel();
                    if (host.store != null && !host.demo) host.store.warmAllMerchants(snapshotMessages);
                    var matches = new ArrayList<Ledger.Message>();
                    for (var m : snapshotMessages) {
                        if (!m.hasSplit() && m.categoryOverride == null && Ledger.expense(m) != null
                                && snapshotDaily.category(m).isEmpty()
                                && vendor.equals(DailyLedger.key(CategoryReview.merchant(m)))) {
                            matches.add(m);
                        }
                    }
                    return matches.stream()
                        .map(m -> MainActivity.MESSAGE_DATE.format(Instant.ofEpochMilli(m.date).atZone(host.zone))
                            + " · " + host.money(Ledger.expense(m)))
                        .toArray(String[]::new);
                }, rows -> {
                    var previousDaily = host.daily;
                    Runnable afterChange = () -> {
                        if (onPanelEdited != null) onPanelEdited.accept(true);
                        else host.render();
                    };
                    Runnable future = () -> host.saveDailyInternal(d -> d.with("merchant:" + vendor, category)
                        .with("merchantdate:" + vendor, Long.toString(System.currentTimeMillis()))
                        .with("category:" + message.fingerprint(), category), afterChange, onPanelEdited != null, null);
                    PrivacyDialog.builder(host).setTitle("Apply to " + rows.length + " Similar Transactions?")
                        .setItems(rows, null)
                        .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                        .setNeutralButton(R.string.ui_button_future_only_8e9b32, (v, w) -> future.run())
                        .setPositiveButton(R.string.ui_button_apply_to_all_4e511c, (v, w) -> host.saveDailyInternal(
                            d -> d.with("merchant:" + vendor, category)
                                .with("merchantdate:" + vendor, "0")
                                .with("category:" + message.fingerprint(), category),
                            () -> {
                                afterChange.run();
                                PrivacyDialog.builder(host)
                                    .setTitle("Applied to " + rows.length + " Similar Transactions")
                                    .setMessage("Saved " + hint + " → " + category + ".")
                                    .setPositiveButton(R.string.ui_button_ok_565339, null)
                                    .setNeutralButton(R.string.ui_button_undo_a8283a,
                                        (ud, uw) -> host.saveDailyInternal(d -> previousDaily, afterChange, onPanelEdited != null, null))
                                    .show();
                            }, onPanelEdited != null, null))
                        .show();
                });
            });
        }
        var builder = PrivacyDialog.builder(host).setTitle(R.string.ui_title_change_spending_category_1535dd).setView(scroll)
            .setNegativeButton(returnToList == null ? "Cancel" : "Back", (dialog, choice) -> {
                if (returnToList != null) returnToList.run();
            }).setPositiveButton(R.string.ui_button_save_category_6fc49b, null);
        if (returnToList != null) builder.setOnCancelListener(dialog -> returnToList.run());
        var dialog = builder.show();
        Runnable subEditDone = onPanelEdited != null ? () -> onPanelEdited.accept(true) : returnToList;
        if (splitAction != null) {
            splitAction.setOnClickListener(clicked -> {
                dialog.dismiss();
                editCategorySplit(host, message, subEditDone);
            });
        }
        if (peopleAction != null) {
            peopleAction.setOnClickListener(clicked -> {
                dialog.dismiss();
                openPeopleExpense(host, message, subEditDone);
            });
        }
        var saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        saveButton.setEnabled(false);
        picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View row, int position, long id) {
                saveButton.setEnabled(position != current);
            }
            public void onNothingSelected(AdapterView<?> parent) { saveButton.setEnabled(false); }
        });
        saveButton.setOnClickListener(clicked -> {
            if (host.busy) { host.toast("Another operation is in progress."); return; }
            int selected = picker.getSelectedItemPosition();
            if (selected == current || selected < 0) return;
            String chosen = options.get(selected);
            dialog.dismiss();
            if (!host.demo) {
                host.saveTransactionCategory(message, chosen == null ? "" : chosen, returnToList, onPanelEdited);
                return;
            }
            host.run(() -> {
                int index = host.messages.indexOf(message);
                if (index < 0) return null;
                var changed = new ArrayList<>(host.messages);
                changed.set(index, message.withCategory(chosen));
                return host.new InboxData(changed);
            }, result -> {
                if (result == null) { host.toast("This message changed. Reopen it to edit the category."); return; }
                finishCategoryEdit(host, result,
                    onPanelEdited != null ? () -> onPanelEdited.accept(true) : returnToList, onPanelEdited != null);
            });
        });
    }

    static void editCategorySplit(MainActivity host, Ledger.Message message, Runnable returnToList) {
        if (host.demo) {
            editCategorySplitLoaded(host, message, returnToList);
            return;
        }
        host.resolvePanelMessage(message, resolved -> editCategorySplitLoaded(host, resolved, returnToList));
    }

    private static void editCategorySplitLoaded(MainActivity host, Ledger.Message message, Runnable returnToList) {
        long total;
        try {
            total = CategorySplit.paise(Ledger.expense(message));
        } catch (ArithmeticException error) {
            host.toast("This debit is outside the supported split range.");
            return;
        }
        if (total < 2) {
            host.toast("A category split needs at least two paise.");
            return;
        }
        var scroll = new ScrollView(host);
        var panel = host.column();
        panel.setPadding(host.dp(20), host.dp(4), host.dp(20), host.dp(12));
        panel.setFocusableInTouchMode(true);
        scroll.addView(panel);
        host.text(panel, "Original debit  ·  " + host.money(CategorySplit.rupees(total)), 17, host.INK, true);
        if (message.hasPeople()) {
            host.text(panel, "Only your share appears in spending charts. Changes here keep existing repayment links.",
                14, host.MUTED, false);
        }
        var status = host.text(panel, "", 15, host.PINE, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var rows = host.column();
        panel.addView(rows);
        var items = new ArrayList<SplitRow>();
        var dialog = PrivacyDialog.builder(host).setTitle(R.string.ui_title_split_expense_by_category_db9e45).setView(scroll)
            .setNegativeButton(R.string.ui_button_cancel_19766e, (view, choice) -> { if (returnToList != null) returnToList.run(); })
            .setPositiveButton(R.string.ui_button_save_split_3c2a6a, null).create();
        var add = host.button(panel, "Add category", () -> {});
        if (message.hasSplit()) {
            host.button(panel, "Remove category split", () -> confirmRemoveCategorySplit(host, message, dialog, returnToList));
        }
        if (returnToList != null) dialog.setOnCancelListener(view -> returnToList.run());
        dialog.show();
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable refresh = () -> {
            add.setEnabled(items.size() < Math.min(127, host.daily.categories().size()));
            save.setEnabled(false);
            try {
                long left = Math.subtractExact(total, CategorySplit.allocated(categoryParts(items)));
                status.setText(left == 0 ? "Fully allocated" : host.money(CategorySplit.rupees(Math.abs(left)))
                    + (left > 0 ? " left to allocate" : " over the debit amount"));
                save.setEnabled(left == 0 && items.size() >= 2);
            } catch (ArithmeticException | IllegalArgumentException error) {
                status.setText(error instanceof ArithmeticException ? "Check the amounts in each row." : error.getMessage());
            }
        };
        if (message.hasSplit()) {
            for (var part : message.split) appendSplitRow(host, rows, items, part.category(), part.paise(), refresh);
        } else {
            String category = Ledger.category(message);
            appendSplitRow(host, rows, items, category, 0, refresh);
            appendSplitRow(host, rows, items, "Groceries".equals(category) ? "Household" : "Groceries", 0, refresh);
        }
        panel.requestFocus();
        add.setOnClickListener(view -> {
            for (String category : host.daily.categories()) {
                int index = host.daily.categories().indexOf(category);
                if (items.stream().noneMatch(row -> row.category().getSelectedItemPosition() == index)) {
                    appendSplitRow(host, rows, items, category, 0, refresh);
                    break;
                }
            }
        });
        save.setOnClickListener(view -> {
            try {
                var parts = categoryParts(items);
                CategorySplit.validate(parts, Ledger.expense(message));
                updateCategorySplit(host, message, parts, dialog, returnToList);
            } catch (ArithmeticException | IllegalArgumentException error) {
                status.setText(R.string.ui_text_check_the_split_amounts_3ff195);
            }
        });
        refresh.run();
    }

    @SuppressWarnings("unchecked")
    private static List<CategorySplit.Part> categoryParts(List<SplitRow> rows) {
        var parts = new ArrayList<CategorySplit.Part>();
        for (var row : rows) {
            String value = row.amount().getText().toString().trim();
            long amount = value.isEmpty() ? 0 : enteredPaise(value);
            int category = row.category().getSelectedItemPosition();
            if (category < 0) throw new IllegalArgumentException("Choose a category for each row.");
            parts.add(new CategorySplit.Part(((List<String>) row.category().getTag()).get(category), amount));
        }
        return parts;
    }

    private static long enteredPaise(String value) {
        if (!value.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) {
            throw new IllegalArgumentException("Enter an amount in rupees with up to two decimal places.");
        }
        return CategorySplit.paise(new BigDecimal(value));
    }

    private static EditText splitInput(MainActivity host, String hint, String value, int inputType, int limit) {
        var input = new EditText(host);
        input.setSingleLine();
        input.setHint(hint);
        input.setInputType(inputType);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        input.setText(value);
        return input;
    }

    private static Spinner splitSpinner(MainActivity host, String label, String[] values) {
        return new OptionPicker(host, label, values, 0);
    }

    private static void appendSplitRow(
            MainActivity host,
            LinearLayout container,
            List<SplitRow> rows,
            String category,
            long paise,
            Runnable refresh
    ) {
        var block = host.card(container, host.SURFACE);
        var ids = new ArrayList<>(host.daily.categories());
        if (!ids.contains(category)) ids.add(category);
        var spinner = splitSpinner(host, "Spending category", ids.stream().map(host.daily::displayName).toArray(String[]::new));
        spinner.setTag(ids);
        block.addView(spinner);
        spinner.setSelection(ids.indexOf(category));
        var controls = new LinearLayout(host);
        block.addView(controls);
        var amount = splitInput(host, "Amount in ₹", paise == 0 ? "" : CategorySplit.rupees(paise).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        controls.addView(amount, new LinearLayout.LayoutParams(0, -2, 1));
        var row = new SplitRow(spinner, amount);
        rows.add(row);
        host.control(controls, "Remove", false, "chip", () -> {
            rows.remove(row);
            container.removeView(block);
            refresh.run();
        }).setContentDescription("Remove category row");
        watchSplitInput(amount, refresh);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) { refresh.run(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        refresh.run();
    }

    private static void watchSplitInput(EditText input, Runnable changed) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { changed.run(); }
            @Override public void afterTextChanged(Editable text) {}
        });
    }

    private static void confirmRemoveCategorySplit(MainActivity host, Ledger.Message item, AlertDialog editor, Runnable after) {
        PrivacyDialog.builder(host).setTitle(R.string.ui_title_remove_category_split_587619)
            .setMessage("The full expense will return to " + Ledger.category(item) + ".")
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_remove_c3812f, (dialog, choice) ->
                updateCategorySplit(host, item, Collections.emptyList(), editor, after))
            .show();
    }

    private static void updateCategorySplit(
            MainActivity host,
            Ledger.Message item,
            List<CategorySplit.Part> parts,
            AlertDialog editor,
            Runnable after
    ) {
        var replacement = new Ledger.Message(item.sender, item.body, item.date, item.type,
            item.starred, item.categoryOverride, parts, item.people);
        saveExpenseEdit(host, item, replacement, editor, after,
            parts.isEmpty() ? "Category split removed." : "Category split saved.");
    }

    private static void saveExpenseEdit(
            MainActivity host,
            Ledger.Message item,
            Ledger.Message replacement,
            AlertDialog editor,
            Runnable after,
            String notice
    ) {
        if (host.busy) { host.toast("Another operation is in progress."); return; }
        boolean sample = host.demo;
        host.run(() -> {
            int index = host.messages.indexOf(item);
            if (index < 0) return null;
            var changed = new ArrayList<>(host.messages);
            changed.set(index, replacement);
            var data = host.new InboxData(changed);
            if (!sample) host.save(changed);
            return data;
        }, data -> {
            if (data == null) { host.toast("This expense changed. Reopen it to edit."); return; }
            editor.dismiss();
            host.setInbox(data);
            host.render();
            host.toast(notice);
            if (after != null) after.run();
        });
    }

    static void openPeopleExpense(MainActivity host, Ledger.Message item, Runnable back) {
        if (host.demo) {
            openPeopleExpenseLoaded(host, item, back);
            return;
        }
        host.resolvePanelMessage(item, resolved -> openPeopleExpenseLoaded(host, resolved, back));
    }

    private static void openPeopleExpenseLoaded(MainActivity host, Ledger.Message item, Runnable back) {
        if (!item.hasPeople()) {
            editPeople(host, item, back);
            return;
        }
        var panel = host.column();
        panel.setPadding(host.dp(20), 0, host.dp(20), host.dp(12));
        var scroll = new ScrollView(host);
        scroll.addView(panel);
        host.text(panel, expenseTitle(host, item), 17, host.INK, true);
        host.text(panel, "You paid " + host.money(Ledger.expense(item)) + " · Your share "
            + host.money(CategorySplit.rupees(item.people.personal())), 14, host.MUTED, false);
        var dialog = PrivacyDialog.builder(host).setTitle(R.string.ui_title_people_split_10b886).setView(scroll)
            .setNegativeButton(back == null ? "Close" : "Back", (view, choice) -> { if (back != null) back.run(); })
            .create();
        for (var share : item.people.shares().subList(1, item.people.shares().size())) {
            var person = host.card(panel, host.SURFACE);
            host.text(person, share.name(), 16, host.INK, true);
            long due = item.people.due(share);
            host.text(person, due == 0 ? "Settled" : host.money(CategorySplit.rupees(due)) + " outstanding", 14, host.MUTED, false);
            host.button(person, due == 0 ? "Repayment history" : "Manage repayments", () -> {
                dialog.dismiss();
                showRepayments(host, item, share, () -> reopenPeople(host, item, back));
            });
        }
        host.button(panel, "Edit shares", () -> { dialog.dismiss(); editPeople(host, item, back); });
        host.button(panel, "Remove people split", () -> PrivacyDialog.builder(host)
            .setTitle(R.string.ui_title_remove_people_split_d4f409)
            .setMessage("The full debit will count as your spending. This clears the balances and "
                + item.people.repayments().size()
                + " recorded repayments. Any linked SMS credits return to their original classification.")
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_remove_c3812f, (view, choice) ->
                savePeople(host, item, PeopleSplit.REMOVED, dialog, back, "People split removed."))
            .show());
        if (back != null) dialog.setOnCancelListener(view -> back.run());
        dialog.show();
    }

    private static void reopenPeople(MainActivity host, Ledger.Message old, Runnable back) {
        String id = CategoryReview.fingerprint(old);
        for (var item : host.messages) {
            if (item == old || (item.date == old.date && CategoryReview.fingerprint(item).equals(id))) {
                openPeopleExpense(host, item, back);
                return;
            }
        }
        if (back != null) back.run();
    }

    private static String expenseTitle(MainActivity host, Ledger.Message item) {
        String merchant = CategoryReview.merchant(item);
        return (merchant.isEmpty() ? host.sender(item) : merchant) + " · "
            + MainActivity.MESSAGE_DATE.format(Instant.ofEpochMilli(item.date).atZone(host.zone));
    }

    private static void editPeople(MainActivity host, Ledger.Message item, Runnable back) {
        long total;
        try {
            total = CategorySplit.paise(Ledger.expense(item));
        } catch (ArithmeticException error) {
            host.toast("This debit is outside the supported split range.");
            return;
        }
        var panel = host.column();
        panel.setPadding(host.dp(20), 0, host.dp(20), host.dp(12));
        panel.setFocusableInTouchMode(true);
        var scroll = new ScrollView(host);
        scroll.addView(panel);
        host.text(panel, "You paid " + host.money(CategorySplit.rupees(total)), 17, host.INK, true);
        if (item.hasPeople() && !item.people.repayments().isEmpty()) {
            host.text(panel, "Existing repayments stay linked. Keep each paid person's name and give them at least the amount already repaid.",
                14, host.MUTED, false);
        }
        var mode = splitSpinner(host, "Split method", new String[]{"Equal shares", "Custom amounts", "Percentages"});
        panel.addView(mode);
        mode.setSelection(item.hasPeople() ? 1 : 0);
        var status = host.text(panel, "", 14, host.PINE, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var container = host.column();
        panel.addView(container);
        var rows = new ArrayList<PersonRow>();
        var add = host.button(panel, "Add person", () -> {});
        var payments = item.hasPeople() ? item.people.repayments() : Collections.<PeopleSplit.Repayment>emptyList();
        var dialog = PrivacyDialog.builder(host).setTitle(R.string.ui_title_split_with_people_5513de).setView(scroll)
            .setNegativeButton(R.string.ui_button_cancel_19766e, (view, choice) -> {
                if (item.hasPeople()) reopenPeople(host, item, back);
                else if (back != null) back.run();
            }).setPositiveButton(R.string.ui_button_save_split_3c2a6a, null).create();
        dialog.setOnCancelListener(view -> {
            if (item.hasPeople()) reopenPeople(host, item, back);
            else if (back != null) back.run();
        });
        dialog.show();
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable refresh = () -> {
            int method = mode.getSelectedItemPosition();
            add.setEnabled(rows.size() < PeopleSplit.MAX_PEOPLE);
            save.setEnabled(false);
            for (var row : rows) {
                row.amount().setVisibility(method == 1 ? View.VISIBLE : View.GONE);
                row.percent().setVisibility(method == 2 ? View.VISIBLE : View.GONE);
                row.preview().view().setText("");
            }
            try {
                var draft = peopleDraft(host, rows, method, total, item, payments);
                for (int i = 0; i < rows.size(); i++) {
                    rows.get(i).preview().view().setText(host.money(CategorySplit.rupees(draft.shares().get(i).paise())));
                }
                status.setText("Your spending  " + host.money(CategorySplit.rupees(draft.personal())) + " · Owed  "
                    + host.money(CategorySplit.rupees(total - draft.personal() - paidTotal(payments))));
                save.setEnabled(true);
            } catch (ArithmeticException | IllegalArgumentException error) {
                status.setText(error instanceof ArithmeticException ? "Check the entered amounts." : error.getMessage());
            }
        };
        if (item.hasPeople()) {
            for (var share : item.people.shares()) appendPerson(host, container, rows, share.name(), share.paise(), refresh);
        } else {
            appendPerson(host, container, rows, "Me", 0, refresh);
            appendPerson(host, container, rows, "", 0, refresh);
        }
        panel.requestFocus();
        add.setOnClickListener(view -> appendPerson(host, container, rows, "", 0, refresh));
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) { refresh.run(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        save.setOnClickListener(view -> {
            try {
                var draft = peopleDraft(host, rows, mode.getSelectedItemPosition(), total, item, payments);
                savePeople(host, item, draft, dialog, () -> reopenPeople(host, item, back), "People split saved.");
            } catch (ArithmeticException | IllegalArgumentException error) {
                refresh.run();
            }
        });
        refresh.run();
    }

    private static long paidTotal(List<PeopleSplit.Repayment> repayments) {
        long total = 0;
        for (var payment : repayments) total += payment.paise();
        return total;
    }

    private static PeopleSplit.Plan peopleDraft(
            MainActivity host,
            List<PersonRow> rows,
            int method,
            long total,
            Ledger.Message item,
            List<PeopleSplit.Repayment> payments
    ) {
        if (rows.size() < 2) throw new IllegalArgumentException("Add at least one other person.");
        var units = new long[rows.size()];
        long sum = 0;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            EditText input = method == 1 ? row.amount() : row.percent();
            String raw = input.getText().toString().trim();
            units[i] = method <= 0 ? 1 : raw.isEmpty() ? 0 : enteredPaise(raw);
            sum = Math.addExact(sum, units[i]);
        }
        if (method == 1 && sum != total) {
            throw new IllegalArgumentException(host.money(CategorySplit.rupees(Math.abs(total - sum)))
                + (sum < total ? " left to allocate." : " over the debit amount."));
        }
        if (method == 2 && sum != 10_000) throw new IllegalArgumentException("Percentages must total 100%.");
        var amounts = method == 1 ? units : PeopleSplit.apportioned(total, units);
        var shares = new ArrayList<PeopleSplit.Share>();
        for (int i = 0; i < rows.size(); i++) {
            String name = i == 0 ? "Me" : PeopleSplit.name(rows.get(i).name().getText().toString());
            shares.add(new PeopleSplit.Share(name, amounts[i]));
        }
        var plan = new PeopleSplit.Plan(shares, payments);
        PeopleSplit.validate(plan, Ledger.expense(item), item.date);
        return plan;
    }

    private static void appendPerson(
            MainActivity host,
            LinearLayout container,
            List<PersonRow> rows,
            String name,
            long paise,
            Runnable refresh
    ) {
        boolean self = rows.isEmpty();
        var block = host.card(container, host.SURFACE);
        var nameInput = splitInput(host, "Person’s name", name,
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 64);
        if (self) host.text(block, "Me", 16, host.INK, true);
        else block.addView(nameInput);
        int numeric = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
        var amount = splitInput(host, "Share in ₹", name.isEmpty() ? "" : CategorySplit.rupees(paise).toPlainString(), numeric, 20);
        var percent = splitInput(host, "Share in %", "", numeric, 6);
        block.addView(amount);
        block.addView(percent);
        var preview = host.text(block, "", 14, host.MINT_INK, true);
        var row = new PersonRow(nameInput, amount, percent, new TextViewHolder(preview));
        rows.add(row);
        if (!self) {
            host.control(block, "Remove person", false, "chip", () -> {
                rows.remove(row);
                container.removeView(block);
                refresh.run();
            });
        }
        watchSplitInput(nameInput, refresh);
        watchSplitInput(amount, refresh);
        watchSplitInput(percent, refresh);
        refresh.run();
    }

    private static void savePeople(
            MainActivity host,
            Ledger.Message item,
            PeopleSplit.Plan plan,
            AlertDialog editor,
            Runnable after,
            String notice
    ) {
        var updated = new Ledger.Message(item.sender, item.body, item.date, item.type, item.starred,
            item.categoryOverride, item.split, plan);
        saveExpenseEdit(host, item, updated, editor, after, notice);
    }

    static void showOwed(MainActivity host) {
        if (!host.archiveReady && !host.demo) { host.toast("Loading Inbox… Please Try Again."); return; }
        var messages = host.financialInput(host.messages);
        record Owed(TreeMap<String, List<OwedLine>> people, TreeMap<String, BigDecimal> balances, BigDecimal total) {}
        host.runOffMain(() -> {
            var people = new TreeMap<String, List<OwedLine>>();
            for (var item : messages) {
                if (!item.hasPeople()) continue;
                for (var share : item.people.shares().subList(1, item.people.shares().size())) {
                    people.computeIfAbsent(PeopleSplit.key(share.name()), key -> new ArrayList<>()).add(new OwedLine(item, share));
                }
            }
            var balances = new TreeMap<String, BigDecimal>();
            var total = BigDecimal.ZERO;
            for (var entry : people.entrySet()) {
                var amount = BigDecimal.ZERO;
                for (var line : entry.getValue()) amount = amount.add(CategorySplit.rupees(line.expense().people.due(line.share())));
                balances.put(entry.getKey(), amount);
                total = total.add(amount);
            }
            return new Owed(people, balances, total);
        }, result -> {
            var panel = host.column();
            panel.setPadding(host.dp(20), 0, host.dp(20), host.dp(12));
            var scroll = new ScrollView(host);
            scroll.addView(panel);
            var dialog = PrivacyDialog.builder(host).setTitle(R.string.ui_title_owed_to_me_6af3b6)
                .setView(scroll).setPositiveButton(R.string.ui_button_close_7d9eb7, null).create();
            if (result.people().isEmpty()) {
                host.text(panel, "Open an expense and tap Split with people to track what others owe.", 15, host.MUTED, false);
            } else {
                host.text(panel, "Total outstanding  " + host.money(result.total()), 17, host.INK, true);
            }
            var groups = result.people().entrySet().iterator();
            Runnable more = new Runnable() {
                @Override public void run() {
                    for (int i = 0; i < 25 && groups.hasNext(); i++) {
                        var entry = groups.next();
                        var key = entry.getKey();
                        var lines = entry.getValue();
                        var balance = result.balances().get(key);
                        String name = lines.get(0).share().name();
                        host.button(panel, name + "  ·  " + (balance.signum() == 0 ? "Settled" : host.money(balance)), () -> {
                            dialog.dismiss();
                            showPersonDebits(host, name, lines);
                        });
                    }
                    if (groups.hasNext()) {
                        var next = host.button(panel, "Show more", () -> {});
                        next.setOnClickListener(v -> {
                            panel.removeView(next);
                            run();
                        });
                    }
                }
            };
            more.run();
            dialog.show();
        });
    }

    private static void showPersonDebits(MainActivity host, String person, List<OwedLine> lines) {
        var labels = new String[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            long due = line.expense().people.due(line.share());
            labels[i] = expenseTitle(host, line.expense()) + "\n"
                + (due == 0 ? "Settled" : host.money(CategorySplit.rupees(due)) + " outstanding");
        }
        PrivacyDialog.builder(host).setTitle(person).setItems(labels, (view, choice) -> {
            var line = lines.get(choice);
            showRepayments(host, line.expense(), line.share(), () -> showOwed(host));
        }).setNegativeButton(R.string.ui_button_back_76900f, (view, choice) -> showOwed(host))
            .setOnCancelListener(view -> showOwed(host)).show();
    }

    private static void showRepayments(MainActivity host, Ledger.Message item, PeopleSplit.Share share, Runnable back) {
        var panel = host.column();
        panel.setPadding(host.dp(20), 0, host.dp(20), host.dp(12));
        var scroll = new ScrollView(host);
        scroll.addView(panel);
        host.text(panel, expenseTitle(host, item), 15, host.INK, true);
        long due = item.people.due(share);
        host.text(panel, host.money(CategorySplit.rupees(due)) + " outstanding", 17, host.PINE, true);
        var editor = PrivacyDialog.builder(host).setTitle(share.name() + " · Repayments").setView(scroll)
            .setNegativeButton(R.string.ui_button_back_76900f, (view, choice) -> back.run())
            .setOnCancelListener(view -> back.run()).create();
        if (due > 0 && item.people.repayments().size() < PeopleSplit.MAX_PAYMENTS) {
            host.button(panel, "Record manual repayment", () -> manualRepayment(host, item, share, due, editor, back));
            var matches = PeopleSplit.suggestions(host.messages, item, share, host.usedRepaymentSms(), 5);
            if (!matches.isEmpty()) {
                host.text(panel, "Possible repayment SMS", 15, host.INK, true);
                for (var sms : matches) {
                    host.button(panel, host.money(sms.transaction().amount) + "  ·  " + expenseTitle(host, sms),
                        () -> confirmRepaymentSms(host, item, share, sms, editor, back));
                }
            }
        }
        for (var saved : item.people.repayments()) {
            if (!saved.person().equals(PeopleSplit.key(share.name()))) continue;
            var row = host.card(panel, host.SURFACE);
            host.text(row, host.money(CategorySplit.rupees(saved.paise())) + " · "
                + (saved.smsKey() == null ? "Manual" : "Matched SMS")
                + " · " + MainActivity.MESSAGE_DATE.format(Instant.ofEpochMilli(saved.date()).atZone(host.zone)),
                14, host.INK, true);
            host.control(row, "Remove repayment", false, "chip", () ->
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_remove_repayment_bd0353)
                    .setMessage("The amount will be owed again." + (saved.smsKey() == null ? ""
                        : " The linked credit returns to its original classification."))
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                    .setPositiveButton(R.string.ui_button_remove_c3812f, (view, choice) -> {
                        var next = new ArrayList<>(item.people.repayments());
                        next.remove(saved);
                        savePeople(host, item, new PeopleSplit.Plan(item.people.shares(), next), editor, back, "Repayment removed.");
                    }).show());
        }
        editor.show();
    }

    private static void manualRepayment(
            MainActivity host,
            Ledger.Message item,
            PeopleSplit.Share share,
            long due,
            AlertDialog editor,
            Runnable back
    ) {
        var fields = host.column();
        fields.setPadding(host.dp(20), 0, host.dp(20), host.dp(12));
        var amount = splitInput(host, "Amount in ₹", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        fields.addView(amount);
        var dialog = PrivacyDialog.builder(host).setTitle("Record repayment from " + share.name()).setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_record_bfdd51, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                long paise = enteredPaise(amount.getText().toString().trim());
                if (paise <= 0 || paise > due) {
                    amount.setError("Enter more than zero, up to " + host.money(CategorySplit.rupees(due)) + ".");
                    return;
                }
                dialog.dismiss();
                recordRepayment(host, item, new PeopleSplit.Repayment(PeopleSplit.key(share.name()), paise,
                    Math.max(item.date, System.currentTimeMillis()), null), editor, back);
            } catch (ArithmeticException | IllegalArgumentException error) {
                amount.setError("Enter a valid amount in rupees.");
            }
        });
    }

    private static void confirmRepaymentSms(
            MainActivity host,
            Ledger.Message item,
            PeopleSplit.Share share,
            Ledger.Message credit,
            AlertDialog editor,
            Runnable back
    ) {
        PrivacyDialog.builder(host).setTitle("Confirm repayment from " + share.name() + "?")
            .setMessage(host.money(credit.transaction().amount)
                + " will reduce the amount owed and be classified as a repayment.\n\n" + credit.body)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_confirm_eebdd2, (view, choice) -> {
                String smsKey = CategoryReview.fingerprint(credit);
                if (!host.messages.contains(credit) || host.usedRepaymentSms().contains(smsKey)) {
                    host.toast("This SMS is already linked or unavailable.");
                    return;
                }
                recordRepayment(host, item, new PeopleSplit.Repayment(PeopleSplit.key(share.name()),
                    CategorySplit.paise(credit.transaction().amount), credit.date, smsKey), editor, back);
            }).show();
    }

    private static void recordRepayment(
            MainActivity host,
            Ledger.Message item,
            PeopleSplit.Repayment payment,
            AlertDialog editor,
            Runnable back
    ) {
        var repayments = new ArrayList<>(item.people.repayments());
        repayments.add(payment);
        savePeople(host, item, new PeopleSplit.Plan(item.people.shares(), repayments), editor, back, "Repayment recorded.");
    }

    private static void finishCategoryEdit(MainActivity host, MainActivity.InboxData data, Runnable returnToList, boolean deferRender) {
        host.setInbox(data);
        if (deferRender) {
            host.pendingUnderlyingRefresh = true;
        } else {
            host.render();
        }
        host.toast("Spending category saved.");
        if (returnToList != null) returnToList.run();
    }
}
