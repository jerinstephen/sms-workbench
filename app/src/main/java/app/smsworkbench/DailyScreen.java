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
        new OriginalExpenses(host, zone, messages, reconciled, data).open(month);
    }

    void results(DailyLedger.Query query, int page) {
        var matched = new ArrayList<Ledger.Message>();
        for (var item : messages) if (query.matches(data, reconciled, item, zone)) matched.add(item);
        if (matched.isEmpty()) { notice("SMS-detected transactions", "No matching expenses."); return; }
        int start = page * 35;
        int end = Math.min(matched.size(), start + 35);
        Map<String, String> loaded;
        try { loaded = AutoCategorizer.loadDictionary(host.getAssets().open("merchants.json")); }
        catch (Exception ignored) { loaded = AutoCategorizer.loadDictionary(null); }
        final var autoMap = loaded;
        String[] rows = matched.subList(start, end).stream().map(item -> {
            var auto = AutoCategorizer.classify(item, data, autoMap, true);
            String tag = auto.applied() && AutoCategorizer.CONF_MEDIUM.equals(auto.confidence()) ? " · [Auto: " + auto.category() + "]" : "";
            return DailyLedger.vendor(item) + tag + "\n"
                + Trip.money(CategorySplit.paise(Ledger.total(data.allocations(reconciled, item)))) + " · "
                + day(item) + " · " + reconciled.method(item).label;
        }).toArray(String[]::new);
        var dialog = new AlertDialog.Builder(host.dialogContext()).setTitle("SMS-detected · " + matched.size() + " expenses")
            .setItems(rows, (opened, index) -> { edit(matched.get(start + index)); }).setNeutralButton("Close", null);
        if (page > 0) dialog.setNegativeButton("Previous", (opened, index) -> results(query, page - 1));
        if (end < matched.size()) dialog.setPositiveButton("Next", (opened, index) -> results(query, page + 1));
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
        var screen = new FinancePanel(host, "Monthly budgets");
        var scroll = screen.scroll();
        renderBudgets(screen, scroll, month);
        screen.show();
    }

    private void renderBudgets(FinancePanel screen, ScrollView scroll, YearMonth period) {
        var body = screen.body();
        scroll.removeAllViews();
        scroll.addView(body);
        screen.month(body, period, next -> renderBudgets(screen, scroll, next));
        var totals = new HashMap<String, BigDecimal>();
        for (var message : messages) {
            if (YearMonth.from(day(message)).equals(period)) data.allocations(reconciled, message)
                .forEach((category, part) -> totals.merge(category, part, BigDecimal::add));
        }
        var configured = new ArrayList<String>();
        var unconfigured = new ArrayList<String>();
        BigDecimal planned = BigDecimal.ZERO;
        BigDecimal used = BigDecimal.ZERO;
        for (var category : data.categories()) {
            long budget = data.budget(period, category);
            if (budget > 0) {
                configured.add(category);
                planned = planned.add(CategorySplit.rupees(budget));
                used = used.add(totals.getOrDefault(category, BigDecimal.ZERO));
            } else unconfigured.add(category);
        }

        var overview = screen.card(body, screen.theme.hero());
        screen.text(overview, "Budget overview", 14, screen.theme.onHero(), true);
        screen.gap(overview, 4);
        if (configured.isEmpty()) {
            screen.text(overview, "Set your first budget", 22, screen.theme.onHero(), true);
            screen.text(overview, "Choose a category below to set its monthly limit.", 14, screen.theme.onHero(), false);
        } else {
            screen.text(overview, funds(used), 26, screen.theme.onHero(), true);
            screen.text(overview, "Spent of " + funds(planned) + " across budgeted categories", 14, screen.theme.onHero(), false);
            screen.text(overview, budgetStatus(used, planned), 15, screen.theme.onHero(), true);
        }
        var actions = screen.row();
        screen.gap(body, 8);
        body.addView(actions);
        screen.text(actions, "SMS-detected spending", 13, screen.theme.muted(), true)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        Runnable refresh = () -> {
            int position = scroll.getScrollY();
            host.dailyScreen().renderBudgets(screen, scroll, period);
            scroll.post(() -> scroll.scrollTo(0, position));
        };
        var plan = screen.card(body, screen.theme.surface());
        screen.text(plan, "Savings plan", 18, screen.theme.ink(), true);
        String prefix = "plan:" + period + ":";
        String income = data.get(prefix + "income");
        String goal = data.get(prefix + "goal");
        if (!income.isEmpty() && !goal.isEmpty()) {
            BigDecimal cap = new BigDecimal(income).subtract(new BigDecimal(goal));
            BigDecimal spent = Ledger.total(totals);
            screen.text(plan, funds(new BigDecimal(goal)) + " savings target", 16, screen.theme.ink(), true);
            screen.text(plan, funds(cap) + " spending limit · " + budgetStatus(spent, cap), 14, screen.theme.muted(), false);
        }
        screen.action(plan, income.isEmpty() ? "Create savings plan" : "Edit savings plan",
            () -> editPlan(period, refresh));
        screen.action(plan, "Upcoming expense forecast", host::expenseForecast);
        screen.action(actions, "Add category", () -> editCategory(null, refresh));

        for (var category : configured) {
            budgetCard(screen, body, period, category, totals.getOrDefault(category, BigDecimal.ZERO), refresh);
        }
        if (!unconfigured.isEmpty()) {
            screen.gap(body, 14);
            screen.text(body, "Categories without budgets", 16, screen.theme.ink(), true);
            for (var category : unconfigured) {
                budgetCard(screen, body, period, category, totals.getOrDefault(category, BigDecimal.ZERO), refresh);
            }
        }
    }

    private void editPlan(YearMonth period, Runnable refresh) {
        var panel = form();
        String key = "plan:" + period + ":";
        var income = field(panel, "Monthly take-home income ₹", data.get(key + "income"), true);
        var goal = field(panel, "Savings target ₹", data.get(key + "goal"), true);
        var emi = field(panel, "Total loan EMIs ₹", data.get(key + "emi"), true);
        var bills = field(panel, "Housing, insurance and subscription bills ₹", data.get(key + "bills"), true);
        var utilities = field(panel, "Utilities ₹", data.get(key + "utilities"), true);
        var hint = new TextView(host.dialogContext());
        hint.setText("Enter fixed commitments separately. Blank uses a previous-month estimate when available. Enter 0 for none. Set next month separately if amounts change. Income minus your savings target is your spending limit for this month.");
        panel.addView(hint);
        var dialog = dialog("Savings plan · " + period.format(FinancePanel.MONTH), panel, "Save plan");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                BigDecimal pay = amount(income), target = amount(goal);
                if (pay == null || pay.signum() <= 0) { income.setError("Enter monthly take-home income."); return; }
                if (target == null) target = BigDecimal.ZERO;
                final BigDecimal savedTarget = target;
                if (target.compareTo(pay) > 0) { goal.setError("Enter a target between zero and your income."); return; }
                BigDecimal emiPlan = amount(emi), billPlan = amount(bills), utilityPlan = amount(utilities);
                host.saveDaily(state -> state.with(key + "income", pay.toPlainString()).with(key + "goal", savedTarget.toPlainString())
                    .with(key + "emi", emiPlan == null ? "" : emiPlan.toPlainString())
                    .with(key + "bills", billPlan == null ? "" : billPlan.toPlainString())
                    .with(key + "utilities", utilityPlan == null ? "" : utilityPlan.toPlainString()),
                    () -> { dialog.dismiss(); refresh.run(); });
            } catch (IllegalArgumentException invalid) { goal.setError("Use rupee amounts with up to two decimal places."); }
        });
    }

    private void budgetCard(FinancePanel screen, LinearLayout body, YearMonth period, String category,
            BigDecimal spent, Runnable refresh) {
        var card = screen.card(body, screen.theme.surface());
        screen.text(card, data.displayName(category), 17, screen.theme.ink(), true);
        var limit = CategorySplit.rupees(data.budget(period, category));
        boolean configured = limit.signum() > 0;
        screen.gap(card, 4);
        screen.text(card, funds(spent) + (configured ? " spent of " + funds(limit) : " spent"), 14, screen.theme.muted(), false);
        if (configured) {
            int color = spent.compareTo(limit) > 0 ? screen.theme.expense() : screen.theme.accent();
            int percent = spent.min(limit).multiply(BigDecimal.valueOf(100))
                .divide(limit, 0, java.math.RoundingMode.DOWN).intValue();
            var gauge = new ProgressBar(host.dialogContext(), null, android.R.attr.progressBarStyleHorizontal);
            gauge.setMax(100);
            gauge.setProgress(percent);
            gauge.setProgressTintList(android.content.res.ColorStateList.valueOf(color));
            gauge.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(screen.theme.tint()));
            gauge.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            card.addView(gauge, new LinearLayout.LayoutParams(-1, screen.dp(14)));
            screen.text(card, budgetStatus(spent, limit), 14, color, true);
        }
        screen.gap(card, 6);
        var controls = screen.row();
        card.addView(controls);
        var edit = screen.action(controls, configured ? "Edit budget" : "Set budget", () -> editBudget(period, category, refresh));
        var placement = new LinearLayout.LayoutParams(0, -2, 1);
        placement.setMarginEnd(screen.dp(6));
        edit.setLayoutParams(placement);
        screen.action(controls, "View expenses", () -> results(new DailyLedger.Query("", period.atDay(1), period.atEndOfMonth(),
            null, null, null, category, ""), 0)).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
    }

    private String budgetStatus(BigDecimal used, BigDecimal limit) {
        var remaining = limit.subtract(used);
        return remaining.signum() < 0 ? funds(remaining.abs()) + " over budget" : funds(remaining) + " remaining";
    }

    private String funds(BigDecimal amount) { return Trip.money(amount.movePointRight(2).toBigIntegerExact()); }

    private void editBudget(YearMonth period, String category, Runnable refresh) {
        var panel = form();
        var field = field(panel, "Monthly budget ₹ (0 to clear)", CategorySplit.rupees(data.budget(period, category)).toPlainString(), true);
        var dialog = dialog(data.displayName(category) + " · " + period.format(FinancePanel.MONTH), panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                var typed = amount(field);
                if (typed == null) throw new IllegalArgumentException();
                long paise = CategorySplit.paise(typed);
                host.saveDaily(state -> state.budget(period, category, paise), () -> { dialog.dismiss(); refresh.run(); });
            } catch (RuntimeException invalid) { field.setError("Enter a valid amount."); }
        });
    }

    void manageCategories() {
        var screen = new FinancePanel(host, "Manage Categories");
        var body = screen.body();
        screen.scroll().addView(body);
        Runnable[] draw = new Runnable[1];
        draw[0] = () -> {
            body.removeAllViews();
            var ids = data.categories();
            var counts = new LinkedHashMap<String, Integer>();
            for (String id : ids) counts.put(id, 0);
            for (var m : messages) {
                for (String cat : data.allocations(reconciled, m).keySet()) {
                    counts.merge(cat, 1, Integer::sum);
                }
            }

            var topBar = screen.row();
            body.addView(topBar);
            screen.action(topBar, "Create Category", () -> editCategory(null, draw[0]))
                .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (!data.hiddenCategories().isEmpty()) {
                var restore = screen.action(topBar, "Restore Hidden", () ->
                    host.saveDaily(DailyLedger::restoreHiddenCategories, () -> {
                        Toast.makeText(host, "Hidden categories restored.", Toast.LENGTH_SHORT).show();
                        draw[0].run();
                    }));
                var lp = new LinearLayout.LayoutParams(0, -2, 1);
                lp.setMarginStart(screen.dp(8));
                restore.setLayoutParams(lp);
            }

            var selected = new LinkedHashSet<String>();
            var checks = new LinkedHashMap<String, android.widget.CheckBox>();
            var listCard = screen.card(body, screen.theme.surface());
            screen.text(listCard, "Select Categories to Remove (" + ids.size() + ")", 15, screen.theme.ink(), true);
            screen.text(listCard, "Checked categories will be moved into your chosen category (e.g. Other) and removed in one step.", 12, screen.theme.muted(), false);

            var quickRow = screen.row();
            listCard.addView(quickRow);
            var unusedBtn = screen.action(quickRow, "Select Unused", () -> {
                for (var e : checks.entrySet()) {
                    if (counts.getOrDefault(e.getKey(), 0) == 0 && !"Other".equals(e.getKey())) {
                        e.getValue().setChecked(true);
                    }
                }
            });
            unusedBtn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            var invertBtn = screen.action(quickRow, "Invert Selection", () -> {
                for (var e : checks.entrySet()) {
                    if (!"Other".equals(e.getKey())) e.getValue().setChecked(!e.getValue().isChecked());
                }
            });
            var invLp = new LinearLayout.LayoutParams(0, -2, 1);
            invLp.setMarginStart(screen.dp(8));
            invertBtn.setLayoutParams(invLp);

            for (String id : ids) {
                var row = new LinearLayout(host.dialogContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(0, screen.dp(4), 0, screen.dp(4));

                var cb = new android.widget.CheckBox(host.dialogContext());
                cb.setEnabled(!"Other".equals(id));
                cb.setOnCheckedChangeListener((btn, isChecked) -> {
                    if (isChecked) selected.add(id);
                    else selected.remove(id);
                });
                checks.put(id, cb);
                row.addView(cb);

                var info = new LinearLayout(host.dialogContext());
                info.setOrientation(LinearLayout.VERTICAL);
                int count = counts.getOrDefault(id, 0);
                screen.text(info, data.displayName(id), 15, screen.theme.ink(), true);
                screen.text(info, count + (count == 1 ? " item" : " items") + ("Other".equals(id) ? " · Default fallback" : ""), 12, screen.theme.muted(), false);
                row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

                var more = screen.action(row, "Edit", () -> categoryOptions(id));
                more.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
                listCard.addView(row);
            }

            screen.action(body, "Move & Delete Selected", () -> {
                if (selected.isEmpty()) {
                    Toast.makeText(host, "Select at least one category to remove.", Toast.LENGTH_SHORT).show();
                    return;
                }
                var targets = new ArrayList<String>();
                for (String id : data.categories()) if (!selected.contains(id)) targets.add(id);
                if (targets.isEmpty()) targets.add("Other");
                String[] labels = targets.stream().map(data::displayName).toArray(String[]::new);
                new AlertDialog.Builder(host.dialogContext())
                    .setTitle("Move " + selected.size() + " Categories To")
                    .setItems(labels, (d, which) -> {
                        String target = targets.get(which);
                        host.saveDaily(state -> {
                            DailyLedger next = state;
                            for (String fromId : selected) {
                                next = next.reassignCategory(fromId, target, messages, reconciled, true);
                            }
                            return next;
                        }, () -> {
                            Toast.makeText(host, "Moved " + selected.size() + " categories to " + data.displayName(target) + ".", Toast.LENGTH_SHORT).show();
                            draw[0].run();
                        });
                    }).setNegativeButton("Cancel", null).show();
            });
        };
        draw[0].run();
        screen.show();
    }

    private void categoryOptions(String id) {
        String name = data.displayName(id);
        var options = new ArrayList<String>();
        options.add("Rename category");
        options.add("Reassign assigned items");
        if (!"Other".equals(id)) options.add("Move & remove category");
        new AlertDialog.Builder(host.dialogContext()).setTitle(name)
            .setItems(options.toArray(new String[0]), (d, which) -> {
                if (which == 0) editCategory(id);
                else if (which == 1) chooseReassignTarget(id, false);
                else chooseReassignTarget(id, true);
            }).setNegativeButton("Cancel", null).show();
    }

    private void chooseReassignTarget(String fromId, boolean removeSource) {
        var targets = new ArrayList<String>();
        for (String id : data.categories()) if (!id.equals(fromId)) targets.add(id);
        if (targets.isEmpty()) {
            Toast.makeText(host, "Create another category first.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = targets.stream().map(data::displayName).toArray(String[]::new);
        String title = removeSource ? "Move " + data.displayName(fromId) + " to" : "Reassign items from " + data.displayName(fromId) + " to";
        new AlertDialog.Builder(host.dialogContext()).setTitle(title)
            .setItems(labels, (d, which) -> {
                String toId = targets.get(which);
                host.saveDaily(state -> state.reassignCategory(fromId, toId, messages, reconciled, removeSource),
                    () -> Toast.makeText(host, (removeSource ? "Moved " : "Reassigned ") + data.displayName(fromId) + " to " + data.displayName(toId) + ".", Toast.LENGTH_SHORT).show());
            }).setNegativeButton("Cancel", null).show();
    }

    private void editCategory(String id) { editCategory(id, () -> {}); }

    private void editCategory(String id, Runnable refresh) {
        var panel = form();
        var name = field(panel, "Category name", id == null ? "" : data.displayName(id), false);
        var dialog = dialog(id == null ? "Create category" : "Rename category", panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String entered = value(name);
                if (id == null) data.addCategory(entered); else data.renameCategory(id, entered);
                host.saveDaily(state -> id == null ? state.addCategory(entered) : state.renameCategory(id, entered),
                    () -> { dialog.dismiss(); refresh.run(); });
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
                    var nextDay = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).plusDays(1);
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
        String key = "lead:" + message.fingerprint();
        var timing = AwarenessCards.timing(host.dialogContext(),panel,host.themeTokens(),data.number(data.get(key)));
        var dialog = dialog("Bill reminder", panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                var at = LocalDateTime.of(LocalDate.parse(value(date)), LocalTime.parse(value(time)));
                var money = amount(rupees);
                String id = CategoryReview.fingerprint(message);
                String lead = String.valueOf(timing.findViewById(timing.getCheckedRadioButtonId()).getTag());
                host.saveDaily(state -> state.with(key,lead).with("due:" + id, at.toString()).with("duelabel:" + id, value(title))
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
