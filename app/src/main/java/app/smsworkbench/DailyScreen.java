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

    void originalMessages() {
        results(new DailyLedger.Query("", month.atDay(1), month.atEndOfMonth(), null, null, null, "", ""), 0, true);
    }

    void results(DailyLedger.Query query, int page) { results(query, page, false); }

    private void results(DailyLedger.Query query, int page, boolean original) {
        var matched = new ArrayList<Ledger.Message>();
        for (var item : messages) if (query.matches(data, reconciled, item, zone)) matched.add(item);
        if (matched.isEmpty()) { notice("SMS-detected transactions", "No matching expenses."); return; }
        int start = page * 35;
        int end = Math.min(matched.size(), start + 35);
        String[] rows = matched.subList(start, end).stream().map(item -> DailyLedger.vendor(item) + "\n"
            + Trip.money(CategorySplit.paise(Ledger.total(data.allocations(reconciled, item)))) + " · "
            + day(item) + " · " + reconciled.method(item).label).toArray(String[]::new);
        var dialog = new AlertDialog.Builder(host.dialogContext()).setTitle("SMS-detected · " + matched.size() + " expenses")
            .setItems(rows, (opened, index) -> { if (original) host.showMessage(matched.get(start + index)); else edit(matched.get(start + index)); }).setNeutralButton("Close", null);
        if (page > 0) dialog.setNegativeButton("Previous", (opened, index) -> results(query, page - 1, original));
        if (end < matched.size()) dialog.setPositiveButton("Next", (opened, index) -> results(query, page + 1, original));
        dialog.show();
    }

    void edit(Ledger.Message message) {
        var panel = form();
        var source = new android.widget.Button(host);
        source.setText("View original SMS");
        source.setOnClickListener(view -> host.showMessage(message));
        panel.addView(source);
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
            return data.displayName(category) + " · Spent " + Trip.money(CategorySplit.paise(spent)) + (budget == 0 ? ""
                : " · Remaining " + Trip.money(CategorySplit.paise(CategorySplit.rupees(budget).subtract(spent))));
        }).toArray(String[]::new);
        new AlertDialog.Builder(host.dialogContext()).setTitle("SMS-detected budgets · " + month).setItems(rows, (view, index) -> {
            String category = categories.get(index);
            new AlertDialog.Builder(host.dialogContext()).setTitle(data.displayName(category))
                .setItems(new String[]{"Set monthly budget", "View transactions"}, (menu, action) -> {
                    if (action == 0) editBudget(category);
                    else results(new DailyLedger.Query("", month.atDay(1), month.atEndOfMonth(), null, null, null, category, ""), 0);
                }).setNegativeButton("Close", null).show();
        }).setNeutralButton("Close", null).setPositiveButton("Add category", (view, index) -> addCategory()).show();
    }

    private void editBudget(String category) {
        var panel = form();
        var field = field(panel, "Monthly budget ₹ (0 to clear)", CategorySplit.rupees(data.budget(month, category)).toPlainString(), true);
        var dialog = dialog(data.displayName(category) + " · " + month, panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                var typed = amount(field);
                if (typed == null) throw new IllegalArgumentException();
                long paise = CategorySplit.paise(typed);
                host.saveDaily(state -> state.budget(month, category, paise), dialog::dismiss);
            } catch (RuntimeException invalid) { field.setError("Enter a valid amount."); }
        });
    }

    void manageCategories() {
        var ids = data.categories();
        String[] labels = ids.stream().map(data::displayName).toArray(String[]::new);
        new AlertDialog.Builder(host.dialogContext()).setTitle("Manage categories")
            .setItems(labels, (dialog, index) -> editCategory(ids.get(index)))
            .setPositiveButton("Create category", (dialog, index) -> editCategory(null))
            .setNegativeButton("Close", null).show();
    }

    private void addCategory() { editCategory(null); }

    private void editCategory(String id) {
        var panel = form();
        var name = field(panel, "Category name", id == null ? "" : data.displayName(id), false);
        var dialog = dialog(id == null ? "Create category" : "Rename category", panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String entered = value(name);
                if (id == null) data.addCategory(entered); else data.renameCategory(id, entered);
                host.saveDaily(state -> id == null ? state.addCategory(entered) : state.renameCategory(id, entered), dialog::dismiss);
            } catch (IllegalArgumentException invalid) { name.setError(invalid.getMessage()); }
        });
    }

    record CalendarData(Map<LocalDate, List<DueReminder>> days, DailyLedger data) {}

    CalendarData calendar() {
        return new CalendarData(ReminderMonth.index(messages, data, zone), data);
    }

    void reminders() { new ReminderCalendar(host, zone).open(); }

    void reminderOptions(DueReminder reminder, Runnable changed) {
        var options = new ArrayList<>(Arrays.asList(reminder.closed(data) ? "Reopen" : reminder.paise() > 0 ? "Mark paid" : "Mark done",
            "Snooze 1 day", "Edit reminder", "Show original SMS"));
        options.add("Add to phone calendar");
        if (reminder.paise() > 0 && !reminder.closed(data)) options.add("Match payment");
        new AlertDialog.Builder(host.dialogContext()).setTitle(reminder.label()).setItems(options.toArray(new String[0]), (dialog, choice) -> {
            String id = reminder.id();
            switch (choice) {
                case 0:
                    host.saveDaily(state -> state.toggle("paid", id).with("billmatch:" + id, ""), changed);
                    break;
                case 1:
                    var nextDay = Instant.ofEpochMilli(Math.max(reminder.scheduleAt(data, zone), System.currentTimeMillis())).atZone(zone).plusDays(1);
                    long next = nextDay.toInstant().toEpochMilli();
                    host.saveDaily(state -> state.with("snooze:" + id, Long.toString(next)).with("notified:" + id, ""), changed);
                    break;
                case 2: editReminder(reminder.message(), reminder, changed); break;
                case 3: notice(reminder.label(), reminder.message().body); break;
                case 4: addToCalendar(reminder); break;
                case 5: matchPayment(reminder, changed); break;
                default: break;
            }
        }).setNegativeButton("Close", null).show();
    }

    void editReminder(Ledger.Message message, DueReminder existing) { editReminder(message, existing, () -> {}); }

    private void addToCalendar(DueReminder reminder) {
        var start = ReminderMonth.effective(reminder, data, zone).atZone(zone).toInstant();
        var event = new android.content.Intent(android.content.Intent.ACTION_INSERT, android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, reminder.label())
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.toEpochMilli())
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, start.plusSeconds(30 * 60).toEpochMilli());
        try { host.startActivity(event); }
        catch (android.content.ActivityNotFoundException unavailable) { notice("Calendar unavailable", "Your phone has no app that can add this event."); }
    }

    private void editReminder(Ledger.Message message, DueReminder existing, Runnable changed) {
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
                    .with("snooze:" + id, "").with("notified:" + id, ""), () -> { dialog.dismiss(); changed.run(); });
            } catch (RuntimeException invalid) { date.setError("Check the date, time and amount."); }
        });
    }

    private void matchPayment(DueReminder reminder, Runnable changed) {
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
        new AlertDialog.Builder(host.dialogContext()).setTitle("Possible payments")
            .setItems(candidates.stream().map(item -> DailyLedger.vendor(item) + " · " + day(item)).toArray(String[]::new),
                (dialog, index) -> {
                    var selected = candidates.get(index);
                    new AlertDialog.Builder(host.dialogContext()).setTitle("Confirm payment").setMessage(selected.body)
                        .setNegativeButton("Cancel", null).setPositiveButton("Confirm", (confirmation, which) ->
                            host.saveDaily(state -> state.with("paid:" + reminder.id(), "1")
                                .with("billmatch:" + reminder.id(), CategoryReview.fingerprint(selected)), changed)).show();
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
        return new AlertDialog.Builder(host.dialogContext()).setTitle(title).setView(scroll).setNegativeButton("Cancel", null)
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
        String[] labels = values.stream().map(value -> label.equals("Category") ? data.displayName(value) : value).toArray(String[]::new);
        var spinner = new OptionPicker(host, label, labels, index);
        panel.addView(spinner);
        return spinner;
    }

    private void notice(String title, String body) { new AlertDialog.Builder(host.dialogContext()).setTitle(title).setMessage(body).setPositiveButton("Close", null).show(); }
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
