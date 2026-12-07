package app.smsworkbench;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Renders the Trip Review expenses screen, day accordions, duplicate comparison, and refund linking. */
final class TripReviewBinder {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH);

    private TripReviewBinder() {}

    static void bind(
            TripActivity host,
            LinearLayout page,
            Trip trip,
            Trip.Scan scan,
            DailyLedger catalog,
            Trip.Summary summary,
            Trip.Method filter,
            boolean showCategoryTotals,
            Set<LocalDate> expanded,
            Set<String> expenseDetails,
            Map<LocalDate, Integer> limits,
            List<Trip> allTrips,
            List<Ledger.Message> inbox,
            int pageSize
    ) {
        var total = host.text(page, Trip.money(summary.total()), 23, host.accent, true);
        total.setContentDescription("Included net total " + Trip.money(summary.total()));
        host.text(page, "Included expenses only · Purchases " + Trip.money(summary.purchases()) + " · Refunds "
            + Trip.money(summary.refunded()), 13, host.muted, false);

        var scroller = new HorizontalScrollView(host);
        scroller.setHorizontalScrollBarEnabled(false);
        page.addView(scroller);
        var chips = new LinearLayout(host);
        scroller.addView(chips);
        filterChip(host, chips, trip, scan, expanded, filter, null, "All", summary.included().size(), summary.total());
        for (var method : Trip.Method.values()) {
            int count = 0;
            for (var item : summary.included()) if (trip.method(item) == method) count++;
            filterChip(host, chips, trip, scan, expanded, filter, method, method.label, count,
                summary.byMethod().getOrDefault(method, BigInteger.ZERO));
        }

        if (!summary.byCategory().isEmpty()) {
            var categories = host.card(page);
            host.button(categories, showCategoryTotals ? "Hide category totals" : "Spending by category", null, false, () -> {
                host.showCategoryTotals = !showCategoryTotals;
                host.render(true);
            });
            if (showCategoryTotals) {
                host.text(categories, "Included trip expenses · After refunds", 12, host.muted, false);
                summary.byCategory().forEach((name, amount) -> {
                    double share = summary.total().signum() > 0 ? amount.doubleValue() / summary.total().doubleValue() : 0;
                    String caption = catalog.displayName(name) + " · " + Trip.money(amount) + " · " + Math.round(share * 100) + "%";
                    var row = host.text(categories, caption, 14, host.ink, true);
                    host.clickableRow(row, caption + ", view expenses", () -> {
                        var items = summary.included().stream().filter(item -> trip.category(item).equals(name))
                            .map(item -> item.display() + " · " + Trip.money(trip.netAmount(item))).toArray(String[]::new);
                        PrivacyDialog.builder(host).setTitle(catalog.displayName(name)).setItems(items, null)
                            .setPositiveButton(R.string.ui_button_close_7d9eb7, null).show();
                    });
                    categories.addView(new BreakdownBar(host, share, host.accent, host.tint),
                        new LinearLayout.LayoutParams(-1, host.dp(5)));
                });
            }
        }

        var days = new LinkedHashMap<LocalDate, List<Trip.Entry>>();
        for (var item : scan.entries()) {
            if (filter != null && trip.method(item) != filter) continue;
            days.computeIfAbsent(trip.day(item), ignored -> new ArrayList<>()).add(item);
        }
        if (days.isEmpty()) {
            String note = scan.entries().isEmpty() ? "No expenses in this date range. Use + to add one." : "No expenses match this filter.";
            host.text(host.card(page), note, 14, host.muted, false);
            return;
        }
        for (var entry : days.entrySet()) {
            LocalDate day = entry.getKey();
            boolean open = expanded.contains(day);
            var group = host.card(page);
            var dayRow = new LinearLayout(host);
            dayRow.setGravity(Gravity.CENTER_VERTICAL);
            group.addView(dayRow);
            host.glyph(dayRow, R.drawable.trip_date);
            var heading = host.text(dayRow, day.format(DAY) + " · " + entry.getValue().size(), 14, host.ink, true);
            heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            host.glyph(dayRow, open ? R.drawable.trip_up : R.drawable.trip_down);
            host.clickableRow(dayRow, day.format(DAY) + (open ? ", collapse expenses" : ", expand expenses"), () -> {
                if (!expanded.add(day)) expanded.remove(day);
                host.render(true);
            });
            if (!open) continue;
            int limit = limits.getOrDefault(day, pageSize);
            for (var item : entry.getValue().subList(0, Math.min(limit, entry.getValue().size()))) {
                expenseRow(host, group, trip, scan, catalog, expenseDetails, allTrips, inbox, item);
            }
            if (entry.getValue().size() > limit) {
                host.button(group, "Show more on this day", null, false, () -> {
                    limits.put(day, limit + pageSize);
                    host.render(true);
                });
            }
        }
    }

    private static void filterChip(
            TripActivity host,
            LinearLayout chips,
            Trip trip,
            Trip.Scan scan,
            Set<LocalDate> expanded,
            Trip.Method activeFilter,
            Trip.Method method,
            String name,
            int count,
            BigInteger subtotal
    ) {
        String iconName = method == Trip.Method.UPI ? "upi"
            : (method == Trip.Method.CARD || method == Trip.Method.DEBIT_CARD) ? "card"
            : method == Trip.Method.CASH ? "cash" : null;
        var chip = host.button(chips, name + "  ·  " + count + "\n" + Trip.money(subtotal),
            iconName, method == activeFilter, () -> {
                host.filter = method;
                expanded.clear();
                for (var item : scan.entries()) {
                    if (method == null || trip.method(item) == method) {
                        expanded.add(trip.day(item));
                        break;
                    }
                }
                host.render(false);
            });
        chip.setSelected(method == activeFilter);
    }

    private static void expenseRow(
            TripActivity host,
            LinearLayout group,
            Trip trip,
            Trip.Scan scan,
            DailyLedger catalog,
            Set<String> expenseDetails,
            List<Trip> allTrips,
            List<Ledger.Message> inbox,
            Trip.Entry item
    ) {
        var row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        group.addView(row);
        var box = new CheckBox(host);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(host.accent));
        box.setMinHeight(host.dp(48));
        box.setChecked(!trip.choice(item).excluded());
        box.setContentDescription("Include " + item.display() + " " + Trip.money(item.amount()));
        box.setOnClickListener(view -> {
            if (host.busy) {
                box.setChecked(!trip.choice(item).excluded());
                return;
            }
            boolean included = box.isChecked();
            host.save(trip.choose(item, trip.choice(item).included(included)), () -> host.render(true));
        });
        row.addView(box, new LinearLayout.LayoutParams(host.dp(48), host.dp(48)));

        var itemText = host.column();
        itemText.setPadding(host.dp(4), host.dp(6), host.dp(2), host.dp(6));
        row.addView(itemText, new LinearLayout.LayoutParams(0, -2, 1));
        var primary = new LinearLayout(host);
        primary.setGravity(Gravity.CENTER_VERTICAL);
        itemText.addView(primary);

        var configuration = host.getResources().getConfiguration();
        boolean stacked = configuration.screenWidthDp < 360 || configuration.fontScale > 1.2f;
        var price = Trip.money(trip.netAmount(item));
        if (stacked || price.length() > 12) {
            primary.setOrientation(LinearLayout.VERTICAL);
            host.text(primary, item.display(), 15, host.ink, true);
            host.text(primary, price, 15, host.ink, true);
        } else {
            var vendor = host.text(primary, item.display(), 15, host.ink, true);
            vendor.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            vendor.setMaxLines(2);
            vendor.setEllipsize(TextUtils.TruncateAt.END);
            host.text(primary, price, 15, host.ink, true).setPadding(host.dp(6), host.dp(4), 0, host.dp(4));
        }

        host.text(itemText, trip.timestamp(item), 12, host.muted, false);
        var rate = trip.extras().exchanges().get(item.id());
        if (rate != null) host.text(itemText, rate.label(), 12, host.muted, false);
        String meta = trip.method(item).label + " · " + catalog.displayName(trip.category(item))
            + (item.isManual() ? " · Manual" : "");
        if (scan.possibleDuplicates().contains(item.id())) meta += " · Possible duplicate";
        boolean linked = trip.reconciliation().duplicates().containsKey(item.id());
        if (linked) meta += " · Linked duplicate";
        if (trip.choice(item).excluded()) meta += " · Excluded";
        var methodRow = new LinearLayout(host);
        methodRow.setGravity(Gravity.CENTER_VERTICAL);
        itemText.addView(methodRow);
        host.glyph(methodRow, host.methodIcon(trip.method(item)));
        host.text(methodRow, meta, 12, host.muted, false);
        box.setEnabled(!linked);
        if (linked) box.setChecked(false);

        boolean open = expenseDetails.contains(item.id());
        if (item.isManual()) {
            host.clickableRow(itemText, "Edit " + item.display(), () -> host.openManualExpense(trip.manual().get(item.id())));
            host.iconAction(row, R.drawable.trip_edit, "Edit " + item.display(), false,
                () -> host.openManualExpense(trip.manual().get(item.id())));
            host.iconAction(row, R.drawable.trip_cash, "Receipt and refunds for " + item.display(), false, () -> {
                var fields = host.dialogFields();
                host.button(fields, "Receipt and items", null, false, () -> host.receipt(item));
                refundActions(host, fields, trip, allTrips, inbox, item);
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_expense_details_409840)
                    .setView(host.scrollForm(fields)).setPositiveButton(R.string.ui_button_close_7d9eb7, null).show();
            });
            return;
        }

        Runnable toggle = () -> {
            if (!expenseDetails.add(item.id())) expenseDetails.remove(item.id());
            host.render(true);
        };
        String label = (open ? "Hide SMS from " : "Show SMS from ") + item.display();
        host.clickableRow(itemText, item.display() + ", " + Trip.money(item.amount()) + ", "
            + trip.timestamp(item) + ", " + meta + ", " + (open ? "collapse SMS" : "expand SMS"), toggle);
        host.iconAction(row, open ? R.drawable.trip_up : R.drawable.trip_down, label, false, toggle);
        if (!open) return;

        var details = host.column();
        details.setBackground(host.shape(host.tint));
        details.setPadding(host.dp(12), host.dp(8), host.dp(12), host.dp(8));
        group.addView(details, new LinearLayout.LayoutParams(-1, -2));
        host.text(details, "Original SMS", 12, host.accent, true);
        host.text(details, item.sms(), 14, host.ink, false).setTextIsSelectable(true);
        host.button(details, "View spend location on map", null, false, () -> {
            for (var message : inbox) {
                if (message.fingerprint().equals(item.id())) {
                    ExpenseLocation.openMap(host, message);
                    return;
                }
            }
            ExpenseLocation.openMap(host, null);
        });
        host.button(details, "Expense options", "edit", false, () -> host.editExpense(item));
        if (linked) {
            host.button(details, "Undo duplicate link", null, false, () ->
                host.save(trip.reconciled(trip.reconciliation().unlink(item.id())), () -> host.render(true)));
        }
        var peers = scan.duplicatePeers().get(item.id());
        if (peers != null) host.button(details, "Compare alerts", null, false, () -> compareAlerts(host, trip, scan, item, peers));
        refundActions(host, details, trip, allTrips, inbox, item);
        host.button(details, "Receipt and items", null, false, () -> host.receipt(item));
    }

    private static void compareAlerts(TripActivity host, Trip trip, Trip.Scan scan, Trip.Entry item, Set<String> peers) {
        var candidates = new ArrayList<Trip.Entry>();
        for (var entry : scan.entries()) if (peers.contains(entry.id())) candidates.add(entry);
        if (candidates.size() == 1) {
            compareAlerts(host, trip, item, candidates.get(0));
            return;
        }
        String[] labels = candidates.stream().map(other -> other.display() + " · " + trip.timestamp(other)).toArray(String[]::new);
        PrivacyDialog.builder(host).setTitle(R.string.ui_title_choose_an_alert_to_compare_2bd614)
            .setItems(labels, (dialog, index) -> compareAlerts(host, trip, item, candidates.get(index)))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
    }

    private static void compareAlerts(TripActivity host, Trip trip, Trip.Entry item, Trip.Entry other) {
        var fields = host.dialogFields();
        host.text(fields, item.display() + " · " + trip.timestamp(item), 15, host.ink, true);
        host.text(fields, item.sms(), 14, host.muted, false);
        host.text(fields, other.display() + " · " + trip.timestamp(other), 15, host.ink, true);
        host.text(fields, other.sms(), 14, host.muted, false);
        PrivacyDialog.builder(host).setTitle(R.string.ui_title_compare_alerts_b3b2dd).setView(host.scrollForm(fields))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setNeutralButton(R.string.ui_button_keep_both_38b99f,
                (dialog, which) -> host.updateReconciliation(trip.reconciliation().keep(item.id(), other.id())))
            .setPositiveButton(R.string.ui_button_link_as_one_670c66, (dialog, which) -> {
                var current = trip.choice(item);
                var secondary = trip.choice(other);
                var primary = current.equals(Trip.Choice.DEFAULT) && !secondary.equals(Trip.Choice.DEFAULT) ? other : item;
                var duplicate = primary == item ? other : item;
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_link_duplicate_alerts_a24264)
                    .setMessage("The expense will use the selections from " + primary.display() + " · " + trip.timestamp(primary)
                        + ". The other alert and its edits stay available if you undo the link.")
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                    .setPositiveButton(R.string.ui_button_link_a6a32d, (confirm, ignored) -> {
                        try {
                            host.updateReconciliation(trip.reconciliation().link(primary, duplicate));
                        } catch (IllegalArgumentException error) {
                            host.toast(error.getMessage());
                        }
                    }).show();
            }).show();
    }

    private static void refundActions(
            TripActivity host,
            LinearLayout parent,
            Trip trip,
            List<Trip> allTrips,
            List<Ledger.Message> inbox,
            Trip.Entry purchase
    ) {
        if (trip.reconciliation().duplicates().containsKey(purchase.id())) return;
        for (var entry : trip.reconciliation().refunds().entrySet()) {
            var refund = entry.getValue();
            if (!refund.purchase().equals(purchase.id())) continue;
            host.text(parent, "Refund " + Trip.money(refund.paise()) + " · " + host.dateTime(refund.time()), 13, host.muted, false);
            host.button(parent, "Unlink refund", null, false, () ->
                host.updateReconciliation(trip.reconciliation().unrefund(entry.getKey())));
        }
        if (trip.netAmount(purchase) > 0) {
            host.button(parent, "Link refund", null, false, () -> chooseRefund(host, trip, allTrips, inbox, purchase));
        }
    }

    private static void chooseRefund(
            TripActivity host,
            Trip trip,
            List<Trip> allTrips,
            List<Ledger.Message> inbox,
            Trip.Entry purchase
    ) {
        var used = new HashSet<String>();
        for (var saved : allTrips) used.addAll(saved.reconciliation().refunds().keySet());
        var candidates = new ArrayList<Ledger.Message>();
        for (var sms : inbox) {
            var transaction = sms.transaction();
            if (transaction == null || transaction.kind != FinanceSms.Kind.REFUND
                    || Instant.ofEpochMilli(sms.date).isBefore(purchase.time())
                    || transaction.amount.signum() <= 0
                    || transaction.amount.compareTo(CategorySplit.rupees(trip.netAmount(purchase))) > 0
                    || used.contains(CategoryReview.fingerprint(sms))) continue;
            candidates.add(sms);
        }
        if (candidates.isEmpty()) {
            host.toast("No unused refund alerts fit this purchase.");
            return;
        }
        String[] labels = candidates.stream().map(sms -> Trip.money(CategorySplit.paise(sms.transaction().amount))
            + " · " + sms.sender + " · " + host.dateTime(Instant.ofEpochMilli(sms.date))).toArray(String[]::new);
        PrivacyDialog.builder(host).setTitle(R.string.ui_title_select_refund_alert_6f93eb).setItems(labels, (dialog, index) -> {
            var sms = candidates.get(index);
            PrivacyDialog.builder(host).setTitle(R.string.ui_title_confirm_refund_b26aa8).setMessage(sms.body)
                .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                .setPositiveButton(R.string.ui_button_link_a6a32d, (confirm, which) -> {
                    try {
                        host.updateReconciliation(trip.reconciliation().refund(purchase, sms));
                    } catch (IllegalArgumentException | ArithmeticException error) {
                        host.toast(error.getMessage());
                    }
                }).show();
        }).setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
    }
}
