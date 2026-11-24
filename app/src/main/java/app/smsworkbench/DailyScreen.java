package app.smsworkbench;

import android.app.AlertDialog;
import android.text.InputType;
import android.widget.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.UnaryOperator;

final class DailyScreen {
    private final MainActivity host;
    private final ZoneId zone;
    private final YearMonth month;
    private final List<Ledger.Message> messages;
    private final FinanceAdjustments reconciled;
    private final DailyLedger data;

    DailyScreen(MainActivity host, ZoneId zone, YearMonth month, List<Ledger.Message> messages,
            FinanceAdjustments reconciled, DailyLedger data) {
        this.host = host;
        this.zone = zone;
        this.month = month;
        this.messages = messages;
        this.reconciled = reconciled;
        this.data = data;
    }

    void search() {
        var panel = form();
        var vendor = field(panel, "Vendor", "", false);
        var from = field(panel, "From date (YYYY-MM-DD)", month.atDay(1).toString(), false);
        var through = field(panel, "Through date (YYYY-MM-DD)", month.atEndOfMonth().toString(), false);
        var low = field(panel, "Minimum amount ₹", "", true);
        var high = field(panel, "Maximum amount ₹", "", true);
        var tag = field(panel, "Tag", "", false);
        var methods = new ArrayList<String>();
        methods.add("All payment methods");
        for (var method : Trip.Method.values()) methods.add(method.label);
        var category = new ArrayList<>(data.categories());
        category.add(0, "All categories");
        var method = select(panel, "Payment method", methods, 0);
        var chosen = select(panel, "Category", category, 0);
        var dialog = dialog("Transaction search", panel, "Search");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                LocalDate start = day(from);
                LocalDate end = day(through);
                BigDecimal minimum = amount(low);
                BigDecimal maximum = amount(high);
                if (start != null && end != null && end.isBefore(start)
                        || minimum != null && maximum != null && maximum.compareTo(minimum) < 0) {
                    throw new IllegalArgumentException("Check the range.");
                }
                int payment = method.getSelectedItemPosition();
                int type = chosen.getSelectedItemPosition();
                var query = new DailyLedger.Query(value(vendor), start, end, minimum, maximum,
                    payment <= 0 ? null : Trip.Method.values()[payment - 1], type <= 0 ? "" : category.get(type), value(tag));
                dialog.dismiss();
                results(query, 0);
            } catch (RuntimeException error) { vendor.setError("Check the dates and amount range."); }
        });
    }

    void results(DailyLedger.Query query, int page) {
        var matched = new ArrayList<Ledger.Message>();
        for (var item : messages) if (query.matches(data, reconciled, item, zone)) matched.add(item);
        if (matched.isEmpty()) { notice("SMS-detected transactions", "No matching expenses."); return; }
        int start = page * 35;
        int end = Math.min(matched.size(), start + 35);
        String[] rows = matched.subList(start, end).stream().map(item -> DailyLedger.vendor(item) + "\n"
            + Trip.money(CategorySplit.paise(Ledger.total(data.allocations(reconciled, item)))) + " · "
            + day(item) + " · " + reconciled.method(item).label).toArray(String[]::new);
        var dialog = new AlertDialog.Builder(host).setTitle("SMS-detected · " + matched.size() + " expenses")
            .setItems(rows, (opened, index) -> edit(matched.get(start + index))).setNeutralButton("Close", null);
        if (page > 0) dialog.setNegativeButton("Previous", (opened, index) -> results(query, page - 1));
        if (end < matched.size()) dialog.setPositiveButton("Next", (opened, index) -> results(query, page + 1));
        dialog.show();
    }

    void edit(Ledger.Message message) {
        var panel = form();
        var note = field(panel, "Private note", data.note(message), false);
        var tags = field(panel, "Tags, separated by commas", data.tags(message), false);
        var choices = new ArrayList<>(data.categories());
        choices.add(0, "Use existing category");
        var category = select(panel, "Category", choices, Math.max(0, choices.indexOf(data.category(message))));
        var dialog = dialog(DailyLedger.vendor(message), panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int index = category.getSelectedItemPosition();
            host.saveDaily(state -> state.annotate(message, value(note), value(tags), index <= 0 ? "" : choices.get(index)), dialog::dismiss);
        });
    }

    void budgets() {
        var categories = data.categories();
        var totals = new TreeMap<String, BigDecimal>();
        for (var message : messages) {
            if (YearMonth.from(day(message)).equals(month)) data.allocations(reconciled, message)
                .forEach((category, part) -> totals.merge(category, part, BigDecimal::add));
        }
        String[] rows = categories.stream().map(category -> {
            var spent = totals.getOrDefault(category, BigDecimal.ZERO);
            long budget = data.budget(month, category);
            return category + " · Spent " + Trip.money(CategorySplit.paise(spent)) + (budget == 0 ? ""
                : " · Remaining " + Trip.money(CategorySplit.paise(CategorySplit.rupees(budget).subtract(spent))));
        }).toArray(String[]::new);
        new AlertDialog.Builder(host).setTitle("SMS-detected budgets · " + month).setItems(rows, (view, index) -> {
            String category = categories.get(index);
            new AlertDialog.Builder(host).setTitle(category)
                .setItems(new String[]{"Set monthly budget", "View transactions"}, (menu, action) -> {
                    if (action == 0) editBudget(category);
                    else results(new DailyLedger.Query("", month.atDay(1), month.atEndOfMonth(), null, null, null, category, ""), 0);
                }).setNegativeButton("Close", null).show();
        }).setNeutralButton("Close", null).setPositiveButton("Add category", (view, index) -> addCategory()).show();
    }

    private void editBudget(String category) {
        var panel = form();
        var field = field(panel, "Monthly budget ₹ (0 to clear)", CategorySplit.rupees(data.budget(month, category)).toPlainString(), true);
        var dialog = dialog(category + " · " + month, panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                var typed = amount(field);
                if (typed == null) throw new IllegalArgumentException();
                long paise = CategorySplit.paise(typed);
                host.saveDaily(state -> state.budget(month, category, paise), dialog::dismiss);
            } catch (RuntimeException invalid) { field.setError("Enter a valid amount."); }
        });
    }

    private void addCategory() {
        var panel = form();
        var name = field(panel, "Category name", "", false);
        var dialog = dialog("Add category", panel, "Add");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                data.addCategory(value(name));
                host.saveDaily(state -> state.addCategory(value(name)), dialog::dismiss);
            } catch (IllegalArgumentException invalid) { name.setError(invalid.getMessage()); }
        });
    }

    void reminders() {
        var reminders = new ArrayList<DueReminder>();
        for (var message : messages) {
            var candidate = DueReminder.from(message, data);
            if (candidate != null) reminders.add(candidate);
        }
        reminders.sort(Comparator.comparing((DueReminder r) -> r.closed(data)).thenComparingLong(r -> r.scheduleAt(data, zone)));
        if (reminders.isEmpty()) { notice("Upcoming bills and reminders", "No clear dates were found in the available messages."); return; }
        String[] rows = reminders.stream().map(item -> item.label() + "\n"
            + item.at().format(DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm"))
            + (item.paise() > 0 ? " · " + Trip.money(item.paise()) : "")
            + (item.closed(data) ? " · Done" : data.get("snooze:" + item.id()).isEmpty() ? "" : " · Snoozed")).toArray(String[]::new);
        new AlertDialog.Builder(host).setTitle("Upcoming bills and reminders")
            .setItems(rows, (dialog, index) -> reminderOptions(reminders.get(index))).setNegativeButton("Close", null).show();
    }

    void reminderOptions(DueReminder reminder) {
        var options = new ArrayList<>(Arrays.asList(reminder.closed(data) ? "Reopen" : reminder.paise() > 0 ? "Mark paid" : "Mark done",
            "Snooze 1 day", "Edit reminder", "Show original SMS"));
        if (reminder.paise() > 0 && !reminder.closed(data)) options.add("Match payment");
        new AlertDialog.Builder(host).setTitle(reminder.label()).setItems(options.toArray(new String[0]), (dialog, choice) -> {
            String id = reminder.id();
            switch (choice) {
                case 0:
                    host.saveDaily(state -> state.toggle("paid", id).with("billmatch:" + id, ""), () -> {});
                    break;
                case 1:
                    long next = Math.max(reminder.scheduleAt(data, zone), System.currentTimeMillis()) + 86_400_000L;
                    host.saveDaily(state -> state.with("snooze:" + id, Long.toString(next)).with("notified:" + id, ""), () -> {});
                    break;
                case 2: editReminder(reminder.message(), reminder); break;
                case 3: notice(reminder.label(), reminder.message().body); break;
                case 4: matchPayment(reminder); break;
                default: break;
            }
        }).setNegativeButton("Close", null).show();
    }

    void editReminder(Ledger.Message message, DueReminder existing) {
        var panel = form();
        var title = field(panel, "Title", existing == null ? "Reminder" : existing.label(), false);
        var date = field(panel, "Date (YYYY-MM-DD)", existing == null ? day(message).toString() : existing.at().toLocalDate().toString(), false);
        var time = field(panel, "Time (HH:mm)", existing == null ? "09:00" : existing.at().toLocalTime().toString(), false);
        var rupees = field(panel, "Amount ₹ (optional)", existing == null ? "" : CategorySplit.rupees(existing.paise()).toPlainString(), true);
        var dialog = dialog("Edit reminder", panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                var at = LocalDateTime.of(LocalDate.parse(value(date)), LocalTime.parse(value(time)));
                var money = amount(rupees);
                String id = CategoryReview.fingerprint(message);
                host.saveDaily(state -> state.with("due:" + id, at.toString()).with("duelabel:" + id, value(title))
                    .with("dueamount:" + id, money == null ? "" : Long.toString(CategorySplit.paise(money)))
                    .with("snooze:" + id, "").with("notified:" + id, ""), dialog::dismiss);
            } catch (RuntimeException invalid) { date.setError("Check the date, time and amount."); }
        });
    }

    private void matchPayment(DueReminder reminder) {
        var claimed = new HashSet<String>();
        for (var message : messages) {
            String link = data.get("billmatch:" + CategoryReview.fingerprint(message));
            if (!link.isEmpty()) claimed.add(link);
        }
        var candidates = new ArrayList<Ledger.Message>();
        for (var item : messages) {
            if (item.date >= reminder.message().date && item.transaction() != null
                    && (item.transaction().kind == FinanceSms.Kind.EXPENSE || item.transaction().kind == FinanceSms.Kind.TRANSFER)
                    && item.transaction().amount.compareTo(CategorySplit.rupees(reminder.paise())) == 0
                    && !reconciled.duplicates().contains(CategoryReview.fingerprint(item))
                    && !claimed.contains(CategoryReview.fingerprint(item))) candidates.add(item);
        }
        if (candidates.isEmpty()) { notice("Match payment", "No unused same-amount payments were found."); return; }
        new AlertDialog.Builder(host).setTitle("Possible payments")
            .setItems(candidates.stream().map(item -> DailyLedger.vendor(item) + " · " + day(item)).toArray(String[]::new),
                (dialog, index) -> {
                    var selected = candidates.get(index);
                    new AlertDialog.Builder(host).setTitle("Confirm payment").setMessage(selected.body)
                        .setNegativeButton("Cancel", null).setPositiveButton("Confirm", (confirmation, which) ->
                            host.saveDaily(state -> state.with("paid:" + reminder.id(), "1")
                                .with("billmatch:" + reminder.id(), CategoryReview.fingerprint(selected)), () -> {})).show();
                }).setNegativeButton("Cancel", null).show();
    }

    private LinearLayout form() {
        var panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * host.getResources().getDisplayMetrics().density);
        panel.setPadding(padding, 0, padding, padding);
        return panel;
    }

    private AlertDialog dialog(String title, LinearLayout panel, String action) {
        var scroll = new ScrollView(host);
        scroll.addView(panel);
        return new AlertDialog.Builder(host).setTitle(title).setView(scroll).setNegativeButton("Cancel", null)
            .setPositiveButton(action, null).show();
    }

    private EditText field(LinearLayout panel, String hint, String value, boolean numeric) {
        var field = new EditText(host);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL : InputType.TYPE_CLASS_TEXT);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(numeric ? 20 : 240)});
        field.setText(value);
        field.setMinimumHeight((int) (48 * host.getResources().getDisplayMetrics().density));
        panel.addView(field);
        return field;
    }

    private Spinner select(LinearLayout panel, String label, List<String> values, int index) {
        var spinner = new Spinner(host);
        var source = new ArrayAdapter<>(host, android.R.layout.simple_spinner_item, values);
        source.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(source);
        spinner.setContentDescription(label);
        spinner.setSelection(index);
        spinner.setMinimumHeight((int) (48 * host.getResources().getDisplayMetrics().density));
        panel.addView(spinner);
        return spinner;
    }

    private void notice(String title, String body) { new AlertDialog.Builder(host).setTitle(title).setMessage(body).setPositiveButton("Close", null).show(); }
    private String value(EditText input) { return input.getText().toString().trim(); }
    private LocalDate day(EditText input) { return value(input).isEmpty() ? null : LocalDate.parse(value(input)); }
    private LocalDate day(Ledger.Message message) { return Instant.ofEpochMilli(message.date).atZone(zone).toLocalDate(); }
    private BigDecimal amount(EditText input) {
        String text = value(input);
        if (text.isEmpty()) return null;
        if (!text.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException();
        return new BigDecimal(text);
    }
}
