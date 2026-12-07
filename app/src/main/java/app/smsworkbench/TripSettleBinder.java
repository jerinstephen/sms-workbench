package app.smsworkbench;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.text.format.DateFormat;
import android.widget.LinearLayout;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/** Renders the Trip Settlement screen, UPI requests, SMS repayment suggestions, and repayment dialogs. */
final class TripSettleBinder {
    private TripSettleBinder() {}

    static void bind(
            TripActivity host,
            LinearLayout page,
            Trip trip,
            List<Trip> allTrips,
            List<Ledger.Message> inbox,
            Trip.Summary summary
    ) {
        var balanceCard = host.card(page);
        var yours = summary.balances().get(Trip.YOU);
        host.text(balanceCard, yours.net().signum() >= 0 ? "You are owed" : "You owe", 14, host.muted, false);
        host.text(balanceCard, Trip.money(yours.net().abs()), 30, host.themeTokens().income(), true);
        host.text(balanceCard, "Balances update only when you confirm a repayment.", 12, host.muted, false);

        var transfers = host.card(page);
        host.text(transfers, "Who pays whom", 18, host.ink, true);
        if (summary.transfers().isEmpty()) host.text(transfers, "No outstanding transfers.", 14, host.muted, false);
        for (var item : summary.transfers()) {
            host.text(transfers, item.from() + " pays " + item.to() + " " + Trip.money(item.amount()), 15, host.ink, true);
            var transferActions = new LinearLayout(host);
            transfers.addView(transferActions);
            if (Trip.YOU.equals(item.to())) host.action(transferActions, "Request UPI", null, true, () -> requestUpi(host, trip, item));
            host.action(transferActions, "Mark paid", null, false, () -> recordRepayment(host, trip, item));
            if (Trip.YOU.equals(item.to())) addSuggestions(host, transfers, trip, allTrips, inbox, item);
        }

        for (var person : summary.balances().entrySet()) {
            var balance = person.getValue();
            var tile = host.card(page);
            host.text(tile, person.getKey(), 15, host.ink, true);
            host.text(tile, "Paid " + Trip.money(balance.paid()) + " · Share " + Trip.money(balance.share()), 13, host.muted, false);
            host.text(tile, "Settled " + Trip.money(balance.settled()) + " · Outstanding " + Trip.money(balance.net())
                + (balance.overpaid() ? " · Overpaid" : ""), 13, host.accent, true);
        }

        if (!trip.reconciliation().payments().isEmpty()) host.text(page, "Recorded repayments", 18, host.ink, true);
        for (var entry : trip.reconciliation().payments().entrySet()) {
            var repayment = entry.getValue();
            var tile = host.card(page);
            host.text(tile, repayment.from() + " paid " + repayment.to() + " " + Trip.money(repayment.paise()), 15, host.ink, true);
            host.text(tile, host.dateTime(repayment.time()), 13, host.muted, false);
            if (!repayment.note().isEmpty()) host.text(tile, repayment.note(), 13, host.muted, false);
            host.button(tile, "Undo repayment", null, false, () -> PrivacyDialog.builder(host)
                .setTitle(R.string.ui_title_undo_repayment_91434c)
                .setMessage(R.string.ui_text_this_payment_will_be_removed_from_the_tr_cffea2)
                .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                .setPositiveButton(R.string.ui_button_undo_a8283a, (dialog, which) ->
                    host.updateReconciliation(trip.reconciliation().undo(entry.getKey())))
                .show());
        }
    }

    private static void addSuggestions(
            TripActivity host,
            LinearLayout parent,
            Trip trip,
            List<Trip> allTrips,
            List<Ledger.Message> inbox,
            Trip.Transfer item
    ) {
        var claimed = new WorkbenchData(new Archive.State(inbox, Collections.emptySet()), allTrips).adjustments().repayments();
        var used = PeopleSplit.linkedCredits(inbox);
        used.addAll(claimed);
        long start = trip.from().atStartOfDay(trip.zone()).toInstant().toEpochMilli();
        for (var sms : PeopleSplit.suggestions(inbox, start, item.from(), new BigDecimal(item.amount(), 2), used, 5)) {
            long amount = CategorySplit.paise(sms.transaction().amount);
            host.button(parent, "Review " + Trip.money(amount) + " SMS", null, false, () ->
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_confirm_repayment_sms_854074).setMessage(sms.body)
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                    .setPositiveButton(R.string.ui_button_confirm_eebdd2, (dialog, which) -> {
                        var payment = new TripReconciliation.Payment(item.from(), item.to(), amount,
                            Instant.ofEpochMilli(sms.date), "", CategoryReview.fingerprint(sms));
                        try {
                            host.updateReconciliation(trip.reconciliation().payment(payment));
                        } catch (IllegalArgumentException error) {
                            host.toast(error.getMessage());
                        }
                    }).show());
        }
    }

    private static void requestUpi(TripActivity host, Trip trip, Trip.Transfer transfer) {
        var prefs = host.getSharedPreferences("trip_requests", Context.MODE_PRIVATE);
        var field = host.input("Your UPI ID", prefs.getString("vpa", ""), InputType.TYPE_CLASS_TEXT, 100);
        var dialog = PrivacyDialog.builder(host).setTitle("Request " + Trip.money(transfer.amount()) + " from " + transfer.from())
            .setMessage(R.string.ui_text_share_a_payment_link_confirm_the_repayme_91cc52)
            .setView(field)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_share_request_b85933, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String vpa = field.getText().toString().trim();
            if (!vpa.matches("[a-zA-Z0-9._-]+@[a-zA-Z0-9.-]+")) {
                field.setError("Enter your UPI ID");
                return;
            }
            prefs.edit().putString("vpa", vpa).apply();
            var uri = new Uri.Builder().scheme("upi").authority("pay").appendQueryParameter("pa", vpa)
                .appendQueryParameter("pn", "Trip settlement")
                .appendQueryParameter("am", new BigDecimal(transfer.amount(), 2).toPlainString())
                .appendQueryParameter("cu", "INR").appendQueryParameter("tn", trip.name()).build();
            host.openReportShare(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
                transfer.from() + ", please pay " + Trip.money(transfer.amount()) + " for " + trip.name() + "\n" + uri));
            dialog.dismiss();
        });
    }

    private static void recordRepayment(TripActivity host, Trip trip, Trip.Transfer item) {
        var fields = host.dialogFields();
        var amount = host.input("Amount in ₹", new BigDecimal(item.amount(), 2).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        var note = host.input("Note (optional)", "", InputType.TYPE_CLASS_TEXT, 240);
        fields.addView(amount);
        fields.addView(note);
        LocalDateTime[] dateTime = {LocalDateTime.now(trip.zone()).withSecond(0).withNano(0)};
        var dates = new LinearLayout(host);
        fields.addView(dates);
        var date = host.action(dates, host.dateButton("Date", dateTime[0].toLocalDate()), "date", false, () -> {});
        var time = host.action(dates, host.timeButton(dateTime[0].toLocalTime()), "time", false, () -> {});
        date.setOnClickListener(view -> host.chooseDate(dateTime[0].toLocalDate(), selected -> {
            dateTime[0] = selected.atTime(dateTime[0].toLocalTime());
            date.setText(host.dateButton("Date", selected));
        }));
        time.setOnClickListener(view -> new TimePickerDialog(host, (picker, hour, minute) -> {
            dateTime[0] = dateTime[0].toLocalDate().atTime(hour, minute);
            time.setText(host.timeButton(dateTime[0].toLocalTime()));
        }, dateTime[0].getHour(), dateTime[0].getMinute(), DateFormat.is24HourFormat(host)).show());
        var dialog = PrivacyDialog.builder(host).setTitle(item.from() + " pays " + item.to())
            .setView(host.scrollForm(fields))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_record_bfdd51, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String raw = amount.getText().toString().trim();
                if (!raw.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException("Enter a valid amount.");
                long paise = CategorySplit.paise(new BigDecimal(raw));
                if (paise <= 0 || BigInteger.valueOf(paise).compareTo(item.amount()) > 0) {
                    throw new IllegalArgumentException("Enter an amount up to the outstanding balance.");
                }
                var payment = new TripReconciliation.Payment(item.from(), item.to(), paise,
                    dateTime[0].atZone(trip.zone()).toInstant(), note.getText().toString().trim(), null);
                host.save(trip.reconciled(trip.reconciliation().payment(payment)), () -> {
                    dialog.dismiss();
                    host.render(true);
                });
            } catch (IllegalArgumentException | ArithmeticException error) {
                amount.setError(error.getMessage());
            }
        });
    }
}
