package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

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

    private record PreparedResults(List<Ledger.Message> matched, String[] rows, int start, int end) {}

    private DailyLedger.Query lastQuery;
    private List<Ledger.Message> lastMatches;
    private Map<String, String> searchDictionary;

    void results(DailyLedger.Query query, int page) {
        host.runOffMain(() -> {
            if (!query.equals(lastQuery)) {
                var matches = new ArrayList<Ledger.Message>();
                for (var item : messages) if (query.matches(data, reconciled, item, zone)) matches.add(item);
                lastMatches = matches;
                lastQuery = query;
            }
            var matched = lastMatches;
            if (matched.isEmpty()) return new PreparedResults(matched, new String[0], 0, 0);
            int start = page * 35;
            int end = Math.min(matched.size(), start + 35);
            if (searchDictionary == null) {
                try (var input = host.getAssets().open("merchants.json")) {
                    searchDictionary = AutoCategorizer.loadDictionary(input);
                } catch (Exception failure) {
                    SafeLog.failure("DailyScreen-search", failure);
                    searchDictionary = AutoCategorizer.loadDictionary(null);
                }
            }
            var autoMap = searchDictionary;
            String[] rows = matched.subList(start, end).stream().map(item -> {
                var auto = AutoCategorizer.classify(item, data, autoMap, true);
                String tag = auto.applied() && AutoCategorizer.CONF_MEDIUM.equals(auto.confidence()) ? " · [Auto: " + auto.category() + "]" : "";
                return DailyLedger.vendor(item) + tag + "\n"
                    + Trip.money(CategorySplit.paise(Ledger.total(data.allocations(reconciled, item)))) + " · "
                    + day(item) + " · " + reconciled.method(item).label;
            }).toArray(String[]::new);
            return new PreparedResults(matched, rows, start, end);
        }, prepared -> {
            if (prepared.matched().isEmpty()) { notice("SMS-Detected Transactions", "No Matching Expenses."); return; }
            var dialog = PrivacyDialog.builder(host).setTitle("SMS-Detected · " + prepared.matched().size() + " Expenses")
                .setItems(prepared.rows(), (opened, index) -> edit(prepared.matched().get(prepared.start() + index)))
                .setNeutralButton("Close", null);
            if (page > 0) dialog.setNegativeButton("Previous", (opened, index) -> results(query, page - 1));
            if (prepared.end() < prepared.matched().size()) dialog.setPositiveButton("Next", (opened, index) -> results(query, page + 1));
            dialog.show();
        });
    }

    void edit(Ledger.Message message) {
        var panel = form();
        var source = new android.widget.Button(host);
        source.setText("View Original SMS");
        source.setOnClickListener(view -> host.showMessage(message));
        panel.addView(source);
        var note = field(panel, "Private Note", data.note(message), false);
        var tags = field(panel, "Tags (Comma-Separated)", data.tags(message), false);
        var choices = new ArrayList<>(data.categories());
        choices.add(0, "Use Existing Category");
        var category = select(panel, "Category", choices, Math.max(0, choices.indexOf(data.category(message))));
        var dialog = dialog(DailyLedger.vendor(message), panel, "Save");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int index = category.getSelectedItemPosition();
            String noteText = value(note);
            String tagText = value(tags);
            String selected = index <= 0 ? "" : choices.get(index);
            host.saveDaily(state -> state.annotate(message, noteText, tagText, selected), dialog::dismiss);
        });
    }

    void budgets() {
        var screen = new FinancePanel(host, "Monthly Budgets");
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
        screen.text(overview, "Budget Overview", 14, screen.theme.onHero(), true);
        screen.gap(overview, 4);
        if (configured.isEmpty()) {
            screen.text(overview, "Set Your First Budget", 22, screen.theme.onHero(), true);
            screen.text(overview, "Choose a category below to set its monthly limit.", 14, screen.theme.onHero(), false);
        } else {
            screen.text(overview, funds(used), 26, screen.theme.onHero(), true);
            screen.text(overview, "Spent of " + funds(planned) + " across budgeted categories", 14, screen.theme.onHero(), false);
            screen.text(overview, budgetStatus(used, planned), 15, screen.theme.onHero(), true);
        }
        var actions = screen.row();
        screen.gap(body, 8);
        body.addView(actions);
        screen.text(actions, "SMS-Detected Spending", 13, screen.theme.muted(), true)
            .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        Runnable refresh = () -> {
            int position = scroll.getScrollY();
            host.dailyScreen().renderBudgets(screen, scroll, period);
            scroll.post(() -> scroll.scrollTo(0, position));
        };
        var plan = screen.card(body, screen.theme.surface());
        screen.text(plan, "Savings Plan", 18, screen.theme.ink(), true);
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
        var edit = screen.action(controls, configured ? "Edit Budget" : "Set Budget", () -> editBudget(period, category, refresh));
        var placement = new LinearLayout.LayoutParams(0, -2, 1);
        placement.setMarginEnd(screen.dp(6));
        edit.setLayoutParams(placement);
        screen.action(controls, "View Expenses", () -> results(new DailyLedger.Query("", period.atDay(1), period.atEndOfMonth(),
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
        Runnable[] draw = new Runnable[1];
        screen.headerAction("New", () -> editCategory(null, draw[0]));
        screen.menu(anchor -> {
            var popup = new PopupMenu(host.dialogContext(), anchor);
            var hidden = host.daily.hiddenCategories();
            popup.getMenu().add(0, 1, 0, hidden.isEmpty() ? "Restore Hidden (None)" : "Restore Hidden (" + hidden.size() + ")")
                .setEnabled(!hidden.isEmpty());
            popup.setOnMenuItemClickListener(item -> {
                if (item.getItemId() == 1 && !hidden.isEmpty()) {
                    host.saveDaily(DailyLedger::restoreHiddenCategories, () -> {
                        Toast.makeText(host, "Restored " + hidden.size() + " hidden categories.", Toast.LENGTH_SHORT).show();
                        draw[0].run();
                    });
                    return true;
                }
                return false;
            });
            popup.show();
        });

        var body = screen.body();
        screen.scroll().addView(body);

        // Sticky bottom bar + Undo snackbar
        var bottomWrap = screen.column();
        bottomWrap.setBackgroundColor(screen.theme.surface());
        bottomWrap.setPadding(screen.dp(16), screen.dp(8), screen.dp(16), screen.dp(12));
        screen.root.addView(bottomWrap, new LinearLayout.LayoutParams(-1, -2));

        var undoBar = screen.row();
        undoBar.setBackground(screen.shape(screen.theme.hero(), 12));
        undoBar.setPadding(screen.dp(12), screen.dp(6), screen.dp(8), screen.dp(6));
        undoBar.setVisibility(android.view.View.GONE);
        var undoText = screen.text(undoBar, "", 13, screen.theme.onHero(), true);
        undoText.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        var undoBtn = screen.action(undoBar, "Undo", () -> {});
        var undoLp = new LinearLayout.LayoutParams(-1, -2);
        undoLp.bottomMargin = screen.dp(8);
        bottomWrap.addView(undoBar, undoLp);

        var removeBtn = screen.action(bottomWrap, "Remove 0 Categories", () -> {});
        removeBtn.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));

        var kept = new LinkedHashSet<String>();
        final boolean[] initialized = {false};
        final String[] query = {""};
        final String[] lastAnnouncement = {null};

        draw[0] = () -> {
            body.removeAllViews();
            DailyLedger current = host.daily;
            var ids = current.categories();
            var counts = new LinkedHashMap<String, Integer>();
            for (String id : ids) counts.put(id, 0);
            for (var m : messages) {
                for (String cat : current.allocations(reconciled, m).keySet()) {
                    counts.merge(cat, 1, Integer::sum);
                }
            }

            if (!initialized[0]) {
                for (String id : ids) {
                    if ("Other".equals(id) || DailyLedger.isDefaultUsualCategory(id)
                            || DailyLedger.isDefaultUsualCategory(current.displayName(id))) {
                        kept.add(id);
                    }
                }
                if (kept.size() <= 1) kept.addAll(ids);
                initialized[0] = true;
            } else {
                kept.retainAll(ids);
                if (ids.contains("Other")) kept.add("Other");
            }

            // Intro card
            var intro = screen.card(body, screen.theme.surface());
            screen.text(intro, "Tick the ones you use. Untick the rest, then remove them together. Their transactions move to Other, and you can undo.",
                13, screen.theme.muted(), false);

            // Filter chips
            var chips = new HorizontalScrollView(host.dialogContext());
            chips.setHorizontalScrollBarEnabled(false);
            var chipRow = screen.row();
            chipRow.setPadding(0, screen.dp(8), 0, screen.dp(4));
            chips.addView(chipRow);
            body.addView(chips);

            var usualIds = new LinkedHashSet<String>();
            for (String id : ids) {
                if ("Other".equals(id) || DailyLedger.isDefaultUsualCategory(id)
                        || DailyLedger.isDefaultUsualCategory(current.displayName(id))) {
                    usualIds.add(id);
                }
            }
            var keepUsualBtn = screen.action(chipRow, "Keep These " + usualIds.size(), () -> {
                kept.clear();
                kept.addAll(usualIds);
                if (ids.contains("Other")) kept.add("Other");
                draw[0].run();
            });
            var selectAllBtn = screen.action(chipRow, "Select All", () -> {
                kept.clear();
                kept.addAll(ids);
                draw[0].run();
            });
            var selectAllLp = new LinearLayout.LayoutParams(-2, -2);
            selectAllLp.setMarginStart(screen.dp(8));
            selectAllBtn.setLayoutParams(selectAllLp);

            var unusedBtn = screen.action(chipRow, "Unused", () -> {
                for (String id : ids) {
                    if (!"Other".equals(id) && counts.getOrDefault(id, 0) == 0 && !current.hasAnyBudget(id)) {
                        kept.remove(id);
                    }
                }
                draw[0].run();
            });
            unusedBtn.setContentDescription("Untick unused categories with zero transactions and no budget");
            var unusedLp = new LinearLayout.LayoutParams(-2, -2);
            unusedLp.setMarginStart(screen.dp(8));
            unusedBtn.setLayoutParams(unusedLp);
            keepUsualBtn.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));

            // Search field when > 10 categories
            if (ids.size() > 10) {
                var search = new EditText(host.dialogContext());
                search.setHint("Search Categories");
                search.setText(query[0]);
                search.setSelection(query[0].length());
                search.setTextColor(screen.theme.ink());
                search.setHintTextColor(screen.theme.muted());
                search.setBackground(screen.shape(screen.theme.surface(), 12));
                search.setPadding(screen.dp(14), screen.dp(12), screen.dp(14), screen.dp(12));
                search.setMinimumHeight(screen.dp(48));
                var searchLp = new LinearLayout.LayoutParams(-1, -2);
                searchLp.topMargin = screen.dp(6);
                body.addView(search, searchLp);
                search.addTextChangedListener(new android.text.TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                    @Override public void afterTextChanged(android.text.Editable s) {
                        String nextQ = s.toString();
                        if (!nextQ.equals(query[0])) {
                            query[0] = nextQ;
                            draw[0].run();
                        }
                    }
                });
            }

            String filter = DailyLedger.key(query[0]);
            var keepingList = new ArrayList<String>();
            var removingList = new ArrayList<String>();
            int totalRemoving = 0;
            for (String id : ids) {
                boolean isKept = "Other".equals(id) || kept.contains(id);
                if (!isKept) totalRemoving++;
                String name = current.displayName(id);
                if (!filter.isEmpty() && !DailyLedger.key(name).contains(filter) && !DailyLedger.key(id).contains(filter)) continue;
                if (isKept) keepingList.add(id); else removingList.add(id);
            }

            // Keeping section
            var keepCard = screen.card(body, screen.theme.surface());
            var keepHeader = screen.text(keepCard, "Keeping · " + keepingList.size(), 15, screen.theme.ink(), true);
            if (android.os.Build.VERSION.SDK_INT >= 28) keepHeader.setAccessibilityHeading(true);
            for (String id : keepingList) {
                keepCard.addView(categoryRow(screen, current, id, counts.getOrDefault(id, 0), true, () -> {
                    if ("Other".equals(id)) return;
                    kept.remove(id);
                    lastAnnouncement[0] = "Moved " + current.displayName(id) + " to Removing";
                    draw[0].run();
                }, () -> categoryOptions(id)));
            }

            // Removing section
            var remCard = screen.card(body, screen.theme.surface());
            var remHeader = screen.text(remCard, "Removing · " + removingList.size(), 15, screen.theme.muted(), true);
            if (android.os.Build.VERSION.SDK_INT >= 28) remHeader.setAccessibilityHeading(true);
            if (removingList.isEmpty()) {
                screen.text(remCard, filter.isEmpty() ? "No categories marked for removal." : "No matching categories in Removing.",
                    13, screen.theme.muted(), false);
            } else {
                for (String id : removingList) {
                    remCard.addView(categoryRow(screen, current, id, counts.getOrDefault(id, 0), false, () -> {
                        kept.add(id);
                        lastAnnouncement[0] = "Moved " + current.displayName(id) + " to Keeping";
                        draw[0].run();
                    }, () -> categoryOptions(id)));
                }
            }

            if (lastAnnouncement[0] != null) {
                body.announceForAccessibility(lastAnnouncement[0]);
                lastAnnouncement[0] = null;
            }

            // Update sticky remove button
            int removeCount = totalRemoving;
            removeBtn.setText(removeCount == 1 ? "Remove 1 Category" : "Remove " + removeCount + " Categories");
            removeBtn.setEnabled(removeCount > 0);
            removeBtn.setAlpha(removeCount > 0 ? 1f : 0.45f);
            var remBg = screen.shape(screen.theme.attentionSurface(), ThemeTokens.CHIP_RADIUS);
            remBg.setStroke(screen.dp(1), screen.theme.attentionBorder());
            removeBtn.setBackground(remBg);
            removeBtn.setTextColor(screen.theme.attention());
            removeBtn.setOnClickListener(v -> {
                var toRemove = new ArrayList<String>();
                int txCount = 0;
                int budgetCount = 0;
                for (String id : current.categories()) {
                    if (!"Other".equals(id) && !kept.contains(id)) {
                        toRemove.add(id);
                        txCount += counts.getOrDefault(id, 0);
                        if (current.hasAnyBudget(id)) budgetCount++;
                    }
                }
                if (toRemove.isEmpty()) return;

                var targets = new ArrayList<String>();
                targets.add("Other");
                for (String id : current.categories()) {
                    if (!"Other".equals(id) && !toRemove.contains(id)) targets.add(id);
                }
                final String[] chosenTarget = {"Other"};
                var sheetPanel = form();
                String txWord = txCount == 1 ? "1 payment" : txCount + " payments";
                var msgText = screen.text(sheetPanel,
                    "No payments are deleted. " + txWord + " will move cleanly to " + current.displayName(chosenTarget[0]) + ", and you can undo right away.",
                    14, screen.theme.ink(), false);
                if (budgetCount > 0) {
                    screen.text(sheetPanel,
                        budgetCount + (budgetCount == 1 ? " removed category has a budget" : " removed categories have budgets")
                            + " that will be merged into the target category.",
                        13, screen.theme.muted(), false);
                }
                String[] targetLabels = targets.stream().map(current::displayName).toArray(String[]::new);
                var picker = new OptionPicker(host.dialogContext(), "Move Transactions To", targetLabels, 0);
                picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) {
                        chosenTarget[0] = targets.get(position);
                        msgText.setText("No payments are deleted. " + txWord + " will move cleanly to " + current.displayName(chosenTarget[0]) + ", and you can undo right away.");
                    }
                    @Override public void onNothingSelected(AdapterView<?> parent) {}
                });
                sheetPanel.addView(picker);

                int finalTxCount = txCount;
                PrivacyDialog.builder(host)
                    .setTitle(toRemove.size() == 1 ? "Remove 1 Category?" : "Remove " + toRemove.size() + " Categories?")
                    .setView(sheetPanel)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove", (d, w) -> {
                        DailyLedger previousSnapshot = host.daily;
                        String target = chosenTarget[0];
                        host.saveDaily(state -> {
                            DailyLedger next = state;
                            for (String fromId : toRemove) {
                                next = next.reassignCategory(fromId, target, messages, reconciled, true);
                            }
                            return next;
                        }, () -> {
                            undoText.setText("Removed " + toRemove.size() + (toRemove.size() == 1 ? " category" : " categories") + " · " + finalTxCount + " moved");
                            undoBar.setVisibility(android.view.View.VISIBLE);
                            undoBtn.setOnClickListener(uv -> host.saveDaily(s -> previousSnapshot, () -> {
                                undoBar.setVisibility(android.view.View.GONE);
                                Toast.makeText(host, "Restored " + toRemove.size() + " categories.", Toast.LENGTH_SHORT).show();
                                initialized[0] = false;
                                draw[0].run();
                            }));
                            draw[0].run();
                        });
                    })
                    .show();
            });
        };
        draw[0].run();
        screen.show();
    }

    private LinearLayout categoryRow(FinancePanel screen, DailyLedger current, String id, int count,
                                     boolean isKept, Runnable onToggle, Runnable onEdit) {
        var row = screen.row();
        row.setMinimumHeight(screen.dp(48));
        row.setPadding(0, screen.dp(6), 0, screen.dp(6));
        row.setAlpha(isKept ? 1f : 0.72f);

        String name = current.displayName(id);
        String countText = count + (count == 1 ? " transaction" : " transactions");
        String statusText = "Other".equals(id) ? "kept, default fallback" : (isKept ? "kept" : "marked for removal");
        row.setContentDescription(name + ", " + countText + ", " + statusText);

        var cb = new CheckBox(host.dialogContext());
        cb.setMinWidth(screen.dp(48));
        cb.setMinHeight(screen.dp(48));
        cb.setChecked(isKept);
        cb.setEnabled(!"Other".equals(id));
        cb.setContentDescription((isKept ? "Untick " : "Tick ") + name);
        cb.setOnClickListener(v -> onToggle.run());
        row.addView(cb);

        var info = screen.column();
        var title = screen.text(info, name, 15, isKept ? screen.theme.ink() : screen.theme.muted(), true);
        title.setSingleLine(false);
        var sub = screen.text(info, countText + ("Other".equals(id) ? " · Always kept" : ""), 12, screen.theme.muted(), false);
        sub.setSingleLine(false);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        if (!"Other".equals(id)) row.setOnClickListener(v -> onToggle.run());

        var edit = screen.action(row, "Edit", onEdit);
        edit.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    private void categoryOptions(String id) {
        String name = data.displayName(id);
        var options = new ArrayList<String>();
        options.add("Rename Category");
        options.add("Reassign Assigned Items");
        if (!"Other".equals(id)) options.add("Move & Remove Category");
        PrivacyDialog.builder(host).setTitle(name)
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
        PrivacyDialog.builder(host).setTitle(title)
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
        PrivacyDialog.builder(host).setTitle(reminder.label()).setItems(options.toArray(new String[0]), (dialog, choice) -> {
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
        record Matches(List<Ledger.Message> items, String[] labels) {}
        host.runOffMain(() -> {
            var claimed = new HashSet<String>();
            var candidates = new ArrayList<Ledger.Message>();
            var amount = CategorySplit.rupees(reminder.paise());
            for (var item : messages) {
                String id = CategoryReview.fingerprint(item);
                String link = data.get("billmatch:" + id);
                if (!link.isEmpty()) claimed.add(link);
                if (item.date < reminder.message().date || reconciled.duplicates().contains(id)) continue;
                var transaction = item.transaction();
                if (transaction != null && (transaction.kind == FinanceSms.Kind.EXPENSE
                        || transaction.kind == FinanceSms.Kind.TRANSFER) && transaction.amount.compareTo(amount) == 0)
                    candidates.add(item);
            }
            candidates.removeIf(item -> claimed.contains(CategoryReview.fingerprint(item)));
            var labels = candidates.stream().map(item -> DailyLedger.vendor(item) + " \u00b7 " + day(item)).toArray(String[]::new);
            return new Matches(candidates, labels);
        }, result -> {
            var candidates = result.items();
            if (candidates.isEmpty()) { notice("Match payment", "No unused same-amount payments were found."); return; }
            PrivacyDialog.builder(host).setTitle("Possible payments")
                .setItems(result.labels(),
                    (dialog, index) -> {
                        var selected = candidates.get(index);
                        PrivacyDialog.builder(host).setTitle("Confirm payment").setMessage(selected.body)
                            .setNegativeButton("Cancel", null).setPositiveButton("Confirm", (confirmation, which) ->
                                host.saveDaily(state -> state.with("paid:" + reminder.id(), "1")
                                    .with("billmatch:" + reminder.id(), CategoryReview.fingerprint(selected)), changed)).show();
                    }).setNegativeButton("Cancel", null).show();
        });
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
        return PrivacyDialog.builder(host).setTitle(title).setView(scroll).setNegativeButton("Cancel", null)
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

    private void notice(String title, String body) { PrivacyDialog.builder(host).setTitle(title).setMessage(body).setPositiveButton("Close", null).show(); }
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
