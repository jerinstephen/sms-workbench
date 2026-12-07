package app.smsworkbench;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Renders Trip Split balances, share defaults, traveler additions, expense split editor, and receipts. */
final class TripSplitBinder {
    private TripSplitBinder() {}

    private record Allocation(CheckBox included, EditText amount, EditText percent) {}

    static void bind(TripActivity host, LinearLayout page, Trip trip, DailyLedger catalog, Trip.Summary summary) {
        host.text(page, "Traveler balances", 19, host.ink, true);
        host.text(page, "Default split · " + trip.extras().mode().name().toLowerCase(Locale.ROOT), 14, host.muted, false);
        host.button(page, "Trip share defaults", "split", false, () -> shareDefaults(host, trip));
        host.button(page, "Add traveler", "people", false, () -> addTraveler(host, trip))
            .setEnabled(trip.travelers().size() < Trip.MAX_TRAVELERS);
        for (var entry : summary.balances().entrySet()) {
            var tile = host.card(page);
            var balance = entry.getValue();
            host.text(tile, entry.getKey(), 17, host.ink, true);
            host.text(tile, "Paid " + Trip.money(balance.paid()) + "  ·  Share " + Trip.money(balance.share()), 14, host.muted, false);
            String status = balance.net().signum() == 0 ? "Settled" : balance.net().signum() > 0 ? "To receive" : "To pay";
            host.text(tile, "Settled " + Trip.money(balance.settled()) + " · Outstanding " + status + " "
                + Trip.money(balance.net().abs()), 14, host.accent, true);
        }
        host.text(page, "Expense splits", 18, host.ink, true);
        for (var item : summary.included().subList(0, Math.min(TripActivity.PAGE_SIZE, summary.included().size()))) {
            host.button(page, item.display() + "  ·  " + Trip.money(item.amount()) + "\n"
                + catalog.displayName(trip.category(item)) + "  ·  Paid by " + trip.choice(item).payer(),
                "split", false, () -> host.editExpense(item));
        }
        if (summary.included().size() > TripActivity.PAGE_SIZE) {
            host.button(page, "Review all expenses", null, false, () -> host.move(TripActivity.Screen.REVIEW));
        }
    }

    static void shareDefaults(TripActivity host, Trip trip) {
        var body = host.dialogFields();
        var mode = host.spinner(body, "Default split", new String[]{"Equal", "Weights", "Percentages"}, trip.extras().mode().ordinal());
        var fields = new LinkedHashMap<String, EditText>();
        for (String person : trip.travelers()) {
            long value = trip.extras().weights().getOrDefault(person, 0L);
            String initial = trip.extras().mode() == TripExtras.Mode.PERCENT
                ? CategorySplit.rupees(value).toPlainString()
                : Long.toString(Math.max(1, value));
            var field = host.input(person, initial, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 9);
            field.setContentDescription("Default share for " + person);
            host.text(body, person, 13, host.ink, true);
            body.addView(field);
            fields.put(person, field);
        }
        var status = host.text(body, "Use whole numbers for weights, or percentages totaling 100%.", 13, host.muted, false);
        var dialog = PrivacyDialog.builder(host)
            .setTitle(R.string.ui_title_trip_share_defaults_74be17)
            .setView(host.scrollForm(body))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_1509f5, null)
            .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                var selected = TripExtras.Mode.values()[mode.getSelectedItemPosition()];
                var weights = new LinkedHashMap<String, Long>();
                if (selected != TripExtras.Mode.EQUAL) {
                    for (var entry : fields.entrySet()) {
                        String raw = entry.getValue().getText().toString().trim();
                        if (!raw.matches(selected == TripExtras.Mode.WEIGHT ? "[0-9]{1,7}" : "[0-9]{1,3}(?:[.][0-9]{1,2})?")) {
                            throw new IllegalArgumentException("Enter a share for each traveler.");
                        }
                        weights.put(entry.getKey(), selected == TripExtras.Mode.WEIGHT
                            ? Long.parseLong(raw)
                            : CategorySplit.paise(new BigDecimal(raw)));
                    }
                }
                host.save(trip.withExtras(trip.extras().defaults(selected, weights)), () -> {
                    dialog.dismiss();
                    host.render(true);
                });
            } catch (IllegalArgumentException | ArithmeticException error) {
                status.setText(error.getMessage());
            }
        });
    }

    static void receipt(TripActivity host, Trip trip, Trip.Entry expense) {
        var receipt = trip.extras().receipts().getOrDefault(expense.id(),
            new TripExtras.Receipt(new byte[0], Collections.emptyList()));
        var fields = host.dialogFields();
        if (receipt.image().length != 0) {
            var preview = new ImageView(host);
            preview.setAdjustViewBounds(true);
            preview.setContentDescription("Receipt image");
            var image = decodeReceipt(receipt.image());
            if (image != null) {
                preview.setImageBitmap(image);
                fields.addView(preview, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        var dialog = PrivacyDialog.builder(host)
            .setTitle("Receipt · " + expense.display())
            .setView(host.scrollForm(fields))
            .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
            .create();
        host.button(fields, receipt.image().length == 0 ? "Attach receipt photo" : "Replace photo", null, false, () -> {
            if (host.busy) return;
            dialog.dismiss();
            host.attachingExpense = expense.id();
            host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*"), TripActivity.RECEIPT_IMAGE);
        });
        if (receipt.image().length != 0) {
            host.button(fields, "Remove photo", null, false, () ->
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_remove_receipt_photo_f39e73)
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                    .setPositiveButton(R.string.ui_button_remove_c3812f, (ask, which) ->
                        saveReceipt(host, trip, expense, new TripExtras.Receipt(new byte[0], receipt.lines()), dialog))
                    .show());
        }
        BigInteger total = BigInteger.ZERO;
        for (int i = 0; i < receipt.lines().size(); i++) {
            var line = receipt.lines().get(i);
            total = total.add(BigInteger.valueOf(line.paise()));
            int index = i;
            String subtitle = line.proRata() ? "Tax / service · pro rata"
                : line.participants().isEmpty() ? "Assign travelers" : TextUtils.join(", ", line.participants());
            host.button(fields, line.description() + " · " + Trip.money(line.paise()) + "\n" + subtitle,
                "edit", false, () -> editReceiptLine(host, trip, expense, receipt, index, dialog));
        }
        host.text(fields, "Itemized " + Trip.money(total) + " · Purchase " + Trip.money(expense.amount()), 13, host.muted, true);
        try {
            var assigned = ReceiptSplits.shares(receipt.lines(), trip.travelers(), expense.amount());
            assigned.forEach((name, paise) -> host.text(fields, name + " · " + Trip.money(paise), 14, host.ink, true));
        } catch (IllegalArgumentException | ArithmeticException incomplete) {
            host.text(fields, incomplete.getMessage(), 12, host.muted, false);
        }
        host.button(fields, "Assign all equally", null, false, () -> {
            var lines = receipt.lines().stream()
                .map(line -> new TripExtras.Line(line.description(), line.paise(), trip.travelers(), line.proRata()))
                .collect(Collectors.toList());
            saveReceipt(host, trip, expense, new TripExtras.Receipt(receipt.image(), lines), dialog);
        }).setEnabled(!receipt.lines().isEmpty());
        host.button(fields, "Save itemized split", null, true, () -> {
            try {
                var assigned = ReceiptSplits.shares(receipt.lines(), trip.travelers(), expense.amount());
                var before = trip.choice(expense);
                var choice = new Trip.Choice(before.excluded(), before.method(), before.payer(),
                    new ArrayList<>(assigned.keySet()), assigned);
                host.save(trip.choose(expense, choice), () -> {
                    dialog.dismiss();
                    host.render(true);
                    host.toast("Itemized split saved");
                });
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                host.toast(invalid.getMessage());
            }
        });
        host.button(fields, "Add item", null, false, () -> editReceiptLine(host, trip, expense, receipt, -1, dialog))
            .setEnabled(receipt.lines().size() < 200);
        dialog.show();
        host.expandDialog(dialog);
    }

    private static Bitmap decodeReceipt(byte[] bytes) {
        var bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        var options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / options.inSampleSize > 1500 || bounds.outHeight / options.inSampleSize > 1500) {
            options.inSampleSize *= 2;
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private static void editReceiptLine(
            TripActivity host,
            Trip trip,
            Trip.Entry expense,
            TripExtras.Receipt receipt,
            int index,
            AlertDialog previous
    ) {
        var fields = host.dialogFields();
        var line = index < 0 ? null : receipt.lines().get(index);
        var name = host.input("Item name", line == null ? "" : line.description(), InputType.TYPE_CLASS_TEXT, 120);
        var amount = host.input("Amount in ₹", line == null ? "" : CategorySplit.rupees(line.paise()).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        fields.addView(name);
        fields.addView(amount);
        var proRata = new CheckBox(host);
        proRata.setText(R.string.ui_text_tax_or_service_distribute_pro_rata_f5c86f);
        proRata.setTextColor(host.ink);
        proRata.setChecked(line != null && line.proRata());
        fields.addView(proRata);
        var participants = new LinkedHashMap<String, CheckBox>();
        host.text(fields, "Shared by", 14, host.muted, true);
        for (String person : trip.travelers()) {
            var check = new CheckBox(host);
            check.setText(person);
            check.setTextColor(host.ink);
            check.setMinHeight(host.dp(48));
            check.setChecked(line != null && line.participants().contains(person));
            fields.addView(check);
            participants.put(person, check);
        }
        var next = new ArrayList<>(receipt.lines());
        var builder = PrivacyDialog.builder(host)
            .setTitle(R.string.ui_title_receipt_item_c2dfc4)
            .setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_1509f5, null);
        if (line != null) {
            builder.setNeutralButton(R.string.ui_button_remove_c3812f, (dialog, which) -> {
                next.remove(index);
                saveReceipt(host, trip, expense, new TripExtras.Receipt(receipt.image(), next), previous);
            });
        }
        var dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String raw = amount.getText().toString().trim();
                if (!raw.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException("Enter a rupee amount.");
                var selected = participants.entrySet().stream()
                    .filter(e -> e.getValue().isChecked())
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toList());
                var item = new TripExtras.Line(name.getText().toString(), CategorySplit.paise(new BigDecimal(raw)),
                    selected, proRata.isChecked());
                if (index < 0) next.add(item); else next.set(index, item);
                dialog.dismiss();
                saveReceipt(host, trip, expense, new TripExtras.Receipt(receipt.image(), next), previous);
            } catch (IllegalArgumentException | ArithmeticException error) {
                amount.setError(error.getMessage());
            }
        });
    }

    private static void saveReceipt(
            TripActivity host,
            Trip trip,
            Trip.Entry expense,
            TripExtras.Receipt receipt,
            AlertDialog previous
    ) {
        host.save(trip.withExtras(trip.extras().receipt(expense.id(), receipt)), () -> {
            if (previous != null) previous.dismiss();
            host.render(true);
            receipt(host, host.trip, expense);
        });
    }

    static void attachPendingReceipt(TripActivity host) {
        if (host.trip == null || host.pendingReceipt == null || host.attachingExpense == null) return;
        var uri = host.pendingReceipt;
        host.pendingReceipt = null;
        for (var expense : host.scan.entries()) {
            if (!host.attachingExpense.equals(expense.id())) continue;
            host.run(() -> {
                try (var input = host.getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IOException("Receipt could not be opened.");
                    var buffer = new ByteArrayOutputStream();
                    var chunk = new byte[4096];
                    for (int count; (count = input.read(chunk)) >= 0;) {
                        if (buffer.size() + count > TripExtras.ATTACHMENT_LIMIT) {
                            throw new IOException("Choose a receipt image up to 2 MB.");
                        }
                        buffer.write(chunk, 0, count);
                    }
                    byte[] bytes = buffer.toByteArray();
                    if (decodeReceipt(bytes) == null) throw new IOException("Choose a supported receipt image.");
                    return bytes;
                }
            }, bytes -> {
                var existing = host.trip.extras().receipts().get(expense.id());
                saveReceipt(host, host.trip, expense, new TripExtras.Receipt(bytes,
                    existing == null ? Collections.emptyList() : existing.lines()), null);
            });
            return;
        }
    }

    private static void addTraveler(TripActivity host, Trip trip) {
        var fields = host.dialogFields();
        var traveler = host.input("Traveler name", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 64);
        fields.addView(traveler);
        var dialog = PrivacyDialog.builder(host)
            .setTitle(R.string.ui_title_add_traveler_a7d892)
            .setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_add_9fd728, null)
            .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                host.save(trip.addTraveler(traveler.getText().toString()), () -> {
                    dialog.dismiss();
                    host.render(true);
                    host.flash("Split updated", "split");
                });
            } catch (IllegalArgumentException error) {
                traveler.setError(error.getMessage());
            }
        });
    }

    static void editExpense(TripActivity host, Trip trip, Trip.Scan scan, Trip.Entry item) {
        var choice = trip.choice(item);
        var body = host.dialogFields();
        host.text(body, Trip.money(item.amount()) + "  ·  " + trip.timestamp(item), 14, host.muted, true);
        if (scan.possibleDuplicates().contains(item.id())) {
            host.text(body, "Possible duplicate. Compare with the other alerts in this trip before including it.",
                14, host.accent, false);
        }
        var includeExpense = new CheckBox(host);
        includeExpense.setText(R.string.ui_text_include_in_trip_8c73c4);
        includeExpense.setChecked(!choice.excluded());
        includeExpense.setMinHeight(host.dp(48));
        body.addView(includeExpense);
        host.text(body, "Payment method", 14, host.muted, true);
        String[] methods = new String[Trip.Method.values().length + 1];
        methods[0] = (item.isManual() ? "Entered · " : "Detected · ") + item.method().label;
        for (var value : Trip.Method.values()) methods[value.ordinal() + 1] = value.label;
        var method = host.spinner(body, "Payment method", methods, choice.method() == null ? 0 : choice.method().ordinal() + 1);
        var category = host.categoryPicker(body, item);
        host.text(body, "Paid by", 14, host.muted, true);
        var payer = host.spinner(body, "Paid by", trip.travelers().toArray(new String[0]), trip.travelers().indexOf(choice.payer()));
        host.segmentPicker(body, payer, trip.travelers().toArray(new String[0]));
        var mode = host.spinner(body, "Share method",
            new String[]{"Trip defaults", "Equal for selected travelers", "Custom amounts", "Percentages"},
            choice.custom().isEmpty() ? trip.extras().equal().contains(item.id()) ? 1 : 0 : choice.percentage() ? 3 : 2);
        host.segmentPicker(body, mode, new String[]{"Defaults", "Equal", "Amount", "Percent"});
        var status = host.text(body, "", 14, host.accent, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var rows = new LinkedHashMap<String, Allocation>();
        var allocations = trip.shares(item, choice);
        for (String name : trip.travelers()) {
            var line = new LinearLayout(host);
            body.addView(line);
            var selected = new CheckBox(host);
            selected.setMinHeight(host.dp(48));
            selected.setTextColor(host.ink);
            selected.setButtonTintList(ColorStateList.valueOf(host.accent));
            selected.setText(name);
            selected.setChecked(allocations.containsKey(name));
            line.addView(selected, new LinearLayout.LayoutParams(0, -2, 1));
            Long initial = allocations.get(name);
            var amount = host.input("Amount in ₹", initial == null ? "" : CategorySplit.rupees(initial).toPlainString(),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
            amount.setContentDescription("Share amount for " + name);
            line.addView(amount, new LinearLayout.LayoutParams(host.dp(118), -2));
            var percent = host.input("Share %", choice.percentage() && choice.custom().containsKey(name)
                ? BigDecimal.valueOf(choice.custom().get(name), 2).stripTrailingZeros().toPlainString() : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 6);
            percent.setContentDescription("Percentage for " + name);
            line.addView(percent, new LinearLayout.LayoutParams(host.dp(118), -2));
            rows.put(name, new Allocation(selected, amount, percent));
        }
        var scroller = new ScrollView(host);
        scroller.addView(body);
        var dialog = PrivacyDialog.builder(host).setTitle(item.display()).setView(scroller)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_split_3c2a6a, null).show();
        host.expandDialog(dialog);
        host.button(body, "Itemize receipt", null, false, () -> { dialog.dismiss(); receipt(host, trip, item); });
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable validate = () -> {
            boolean custom = mode.getSelectedItemPosition() == 2;
            rows.values().forEach(row -> {
                row.percent().setVisibility(mode.getSelectedItemPosition() == 3 ? View.VISIBLE : View.GONE);
                row.percent().setEnabled(row.included().isChecked());
                row.amount().setVisibility(custom ? View.VISIBLE : View.GONE);
                row.amount().setEnabled(custom && row.included().isChecked());
            });
            try {
                var draft = allocationChoice(trip, includeExpense.isChecked(), method, payer, mode, rows, item);
                save.setEnabled(true);
                status.setText(mode.getSelectedItemPosition() == 3 ? "100% allocated"
                    : custom ? "Custom shares fully allocated"
                    : trip.shares(item, draft).size() + " travelers sharing");
            } catch (ArithmeticException | IllegalArgumentException error) {
                status.setText(error instanceof ArithmeticException ? "Check the entered amounts." : error.getMessage());
                save.setEnabled(false);
            }
        };
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) { validate.run(); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        rows.values().forEach(row -> {
            row.included().setOnCheckedChangeListener((view, checked) -> validate.run());
            var watcher = new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) { validate.run(); }
                @Override public void afterTextChanged(Editable text) {}
            };
            row.amount().addTextChangedListener(watcher);
            row.percent().addTextChangedListener(watcher);
        });
        body.requestFocus();
        validate.run();
        save.setOnClickListener(view -> {
            try {
                var draft = allocationChoice(trip, includeExpense.isChecked(), method, payer, mode, rows, item);
                var extras = trip.extras().equal(item.id(), mode.getSelectedItemPosition() == 1)
                    .category(item.id(), host.selectedCategory(category));
                host.save(trip.choose(item, draft).withExtras(extras), () -> {
                    dialog.dismiss();
                    host.render(true);
                    if (host.screen == TripActivity.Screen.SPLIT) host.flash("Split saved", "split");
                });
            } catch (ArithmeticException | IllegalArgumentException error) {
                validate.run();
            }
        });
    }

    private static Trip.Choice allocationChoice(
            Trip trip,
            boolean included,
            Spinner method,
            Spinner payer,
            Spinner mode,
            Map<String, Allocation> rows,
            Trip.Entry item
    ) {
        int selectedMethod = method.getSelectedItemPosition();
        int payerIndex = payer.getSelectedItemPosition();
        if (selectedMethod < 0 || payerIndex < 0) throw new IllegalArgumentException("Choose a payment method and payer.");
        var travelers = new ArrayList<String>();
        var custom = new LinkedHashMap<String, Long>();
        for (var entry : rows.entrySet()) {
            if (!entry.getValue().included().isChecked()) continue;
            travelers.add(entry.getKey());
            if (mode.getSelectedItemPosition() == 3) {
                String value = entry.getValue().percent().getText().toString().trim();
                if (!value.matches("[0-9]{1,3}(?:[.][0-9]{1,2})?")) {
                    throw new IllegalArgumentException("Enter a percentage for each selected traveler.");
                }
                custom.put(entry.getKey(), new BigDecimal(value).movePointRight(2).longValueExact());
            } else if (mode.getSelectedItemPosition() == 2) {
                String text = entry.getValue().amount().getText().toString().trim();
                if (!text.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) {
                    throw new IllegalArgumentException("Enter an amount for each selected traveler.");
                }
                custom.put(entry.getKey(), CategorySplit.paise(new BigDecimal(text)));
            }
        }
        if (travelers.isEmpty()) throw new IllegalArgumentException("Select at least one traveler.");
        List<String> participants = travelers.size() == rows.size() && custom.isEmpty() ? Collections.emptyList() : travelers;
        var choice = new Trip.Choice(!included, selectedMethod == 0 ? null : Trip.Method.values()[selectedMethod - 1],
            trip.travelers().get(payerIndex), participants, custom, mode.getSelectedItemPosition() == 3);
        trip.shares(item, choice);
        return choice;
    }
}
