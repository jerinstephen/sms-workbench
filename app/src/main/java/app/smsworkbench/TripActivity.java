package app.smsworkbench;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class TripActivity extends GateActivity {
    private static final int PAGE_SIZE = 40;
    private static final int RECEIPT_IMAGE = 408;
    private String attachingExpense;
    private android.net.Uri pendingReceipt;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH);
    private enum Screen { TRIPS, REVIEW, SPLIT, SETTLE, REPORT }

    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<LocalDate> expanded = new HashSet<>();
    private final Set<String> expenseDetails = new HashSet<>();
    private final Map<LocalDate, Integer> limits = new HashMap<>();
    private List<Trip> trips = Collections.emptyList();
    private List<Ledger.Message> inbox = Collections.emptyList();
    private Trip trip;
    private Trip.Scan scan;
    private Screen screen = Screen.TRIPS;
    private Trip.Method filter;
    private boolean ready, busy;
    private LinearLayout root;
    private LinearLayout page;
    private ScrollView scroll;
    private WorkbenchStore store;
    private int background, surface, ink, muted, accent, outline, tint;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        background = dark ? 0xFF101B18 : 0xFFF3F6F4;
        surface = dark ? 0xFF192924 : 0xFFFFFFFF;
        ink = dark ? 0xFFF0F7F4 : 0xFF142B26;
        muted = dark ? 0xFFB0C7BE : 0xFF526660;
        accent = dark ? 0xFF9BE4C0 : 0xFF146454;
        outline = dark ? 0xFF3C574C : 0xFFDDE7E1;
        tint = dark ? 0xFF254638 : 0xFFE4F1E8;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        store = new WorkbenchStore(this);
        attachingExpense = state == null ? null : state.getString("receipt");
        String active = state == null ? null : state.getString("trip");
        Screen restore = state == null ? Screen.TRIPS : Screen.valueOf(state.getString("page", "TRIPS"));
        render(false);
        run(() -> new Initial(store.read().trips(), initialInbox()), initial -> {
            trips = initial.trips();
            inbox = initial.inbox();
            ready = true;
            for (var candidate : trips) {
                if (candidate.id().equals(active)) {
                    open(candidate);
                    screen = restore;
                    break;
                }
            }
            render(false);
            if (pendingReceipt != null) whenUnlocked(this::attachPendingReceipt);
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page", screen.name());
        state.putString("receipt", attachingExpense);
        if (trip != null) state.putString("trip", trip.id());
    }

    private record Initial(List<Trip> trips, List<Ledger.Message> inbox) {}

    private List<Ledger.Message> initialInbox() throws Exception {
        try {
            return readInbox(true);
        } catch (java.io.IOException phoneUnavailable) {
            return readInbox(false);
        }
    }

    private List<Ledger.Message> readInbox(boolean phone) throws Exception {
        var state = store.read().inbox();
        if (!phone || checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return state.messages();
        }
        return Archive.merge(state.messages(), PhoneInbox.read(getContentResolver()), state.deleted());
    }

    private void save(Trip next, Runnable done) {
        if (busy) { toast("Please wait for the current change to finish."); return; }
        var updated = new ArrayList<>(trips);
        int index = -1;
        for (int i = 0; i < updated.size(); i++) {
            if (updated.get(i).id().equals(next.id())) { index = i; break; }
        }
        if (index < 0) updated.add(0, next);
        else updated.set(index, next);
        run(() -> store.putTrips(updated, inbox), result -> {
            trips = result.trips();
            inbox = result.inbox().messages();
            trip = next;
            scan = next.scan(inbox);
            done.run();
        });
    }

    private void open(Trip chosen) {
        trip = chosen;
        scan = chosen.scan(inbox);
        screen = Screen.REVIEW;
        filter = null;
        expanded.clear();
        expenseDetails.clear();
        limits.clear();
        if (!scan.entries().isEmpty()) expanded.add(chosen.day(scan.entries().get(0)));
        render(false);
    }

    private void refresh() {
        if (busy) return;
        toast("Refreshing trip expenses…");
        run(() -> readInbox(true), found -> {
            inbox = found;
            scan = trip.scan(inbox);
            if (expanded.isEmpty() && !scan.entries().isEmpty()) expanded.add(trip.day(scan.entries().get(0)));
            render(true);
            toast("Trip expenses refreshed.");
        });
    }

    private void render(boolean keepScroll) {
        int previousY = keepScroll && scroll != null ? scroll.getScrollY() : 0;
        root = column();
        root.setBackgroundColor(background);
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(surface);
        if (background == 0xFFF3F6F4) getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard));
                return insets;
            });
        }
        setContentView(root);
        var header = column();
        header.setPadding(dp(16), dp(6), dp(16), dp(8));
        root.addView(header);
        var top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(top);
        String title = screen == Screen.TRIPS ? "Trips" : trip.name();
        var heading = text(top, title, 24, ink, true);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        if (screen == Screen.TRIPS) {
            iconAction(top, R.drawable.trip_add, "New trip", true, this::newTrip)
                .setEnabled(ready && trips.size() < Trip.MAX_TRIPS);
        } else if (screen == Screen.REVIEW) {
            iconAction(top, R.drawable.trip_refresh, "Refresh expenses", false, this::refresh);
            iconAction(top, R.drawable.trip_add, "Add expense", true, () -> manualExpense(null));
        }
        if (screen != Screen.TRIPS) text(header, trip.dateRange(), 14, muted, false);
        Trip.Summary summary = screen == Screen.TRIPS ? null : trip.summarize(scan.entries());
        scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        var frame = new FrameLayout(this);
        scroll.addView(frame);
        page = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int size = Math.min(View.MeasureSpec.getSize(width), dp(680));
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY), height);
            }
        };
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), 0, dp(16), dp(12));
        frame.addView(page, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        switch (screen) {
            case TRIPS: trips(); break;
            case REVIEW: review(summary); break;
            case SPLIT: split(summary); break;
            case SETTLE: settle(summary); break;
            case REPORT: report(summary); break;
        }
        var footer = column();
        footer.setBackgroundColor(surface);
        footer.setPadding(dp(12), dp(4), dp(12), dp(8));
        root.addView(footer);
        if (screen == Screen.REVIEW) {
            var total = text(footer, summary.included().size() + " included  ·  " + Trip.money(summary.total()), 13, accent, true);
            total.setGravity(Gravity.CENTER);
            total.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }
        var actions = new LinearLayout(this);
        footer.addView(actions);
        if (screen != Screen.TRIPS) {
            String back = screen == Screen.REPORT ? "Back to settle" : screen == Screen.SETTLE ? "Back to split"
                : screen == Screen.SPLIT ? "Back to expenses" : "Back to trips";
            iconAction(actions, R.drawable.trip_back, back, false, this::onBackPressed);
        }
        switch (screen) {
            case TRIPS:
                mainTabs(actions);
                break;
            case REVIEW:
                action(actions, "Split", "split", true, () -> move(Screen.SPLIT)).setEnabled(!summary.included().isEmpty());
                break;
            case SPLIT:
                action(actions, "Settle", "people", true, () -> move(Screen.SETTLE));
                break;
            case SETTLE:
                action(actions, "Preview report", "copy", true, () -> move(Screen.REPORT));
                break;
            case REPORT:
                var copy = action(actions, "Copy report", "copy", true, () -> {});
                copy.setOnClickListener(view -> copyReport(copy, trip.report(summary)));
                break;
        }
        if (previousY > 0) scroll.post(() -> scroll.scrollTo(0, previousY));
    }

    private void move(Screen next) { screen = next; render(false); }

    @Override public void onBackPressed() {
        if (busy) return;
        switch (screen) {
            case REPORT: move(Screen.SETTLE); break;
            case SETTLE: move(Screen.SPLIT); break;
            case SPLIT: move(Screen.REVIEW); break;
            case REVIEW: move(Screen.TRIPS); break;
            default: finish(); break;
        }
    }

    private void trips() {
        if (!ready) {
            text(page, "Opening saved trips…", 16, muted, false);
            return;
        }
        if (trips.isEmpty()) {
            var empty = card(page);
            text(empty, "No trips yet", 16, ink, true);
            text(empty, "Use the + button to pick your trip dates.", 14, muted, false);
        }
        for (var saved : trips) {
            var tile = card(page);
            var row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            tile.addView(row);
            glyph(row, R.drawable.nav_trips);
            var labels = column();
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            text(labels, saved.name(), 16, ink, true);
            text(labels, saved.dateRange() + " · " + saved.travelers().size() + " travelers", 13, muted, false);
            glyph(row, R.drawable.trip_next);
            clickableRow(row, saved.name() + ", open trip", () -> open(saved));
        }
    }

    private void newTrip() {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        LocalDate[] dates = {today, today};
        var fields = dialogFields();
        var name = input("Trip name", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 64);
        fields.addView(name);
        var row = new LinearLayout(this);
        fields.addView(row);
        var from = action(row, dateButton("From", today), "date", false, () -> {});
        var through = action(row, dateButton("To", today), "date", false, () -> {});
        from.setOnClickListener(view -> chooseDate(dates[0], selected -> {
            dates[0] = selected;
            from.setText(dateButton("From", selected));
        }));
        through.setOnClickListener(view -> chooseDate(dates[1], selected -> {
            dates[1] = selected;
            through.setText(dateButton("To", selected));
        }));
        text(fields, "Both dates included · " + zone.getId(), 13, muted, false);
        var error = text(fields, "", 14, accent, true);
        var dialog = new AlertDialog.Builder(this).setTitle("New trip").setView(scrollForm(fields))
            .setNegativeButton("Cancel", null).setPositiveButton("Review expenses", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                Trip created = Trip.create(name.getText().toString(), dates[0], dates[1], zone);
                save(created, () -> { dialog.dismiss(); open(created); });
            } catch (IllegalArgumentException invalid) {
                error.setText(dates[1].isBefore(dates[0]) ? "To date must be on or after From." : "Enter a trip name.");
            }
        });
    }

    private String dateButton(String prefix, LocalDate day) {
        return prefix + "\n" + day.format(DateTimeFormatter.ofPattern("dd MMM yy", Locale.ENGLISH));
    }

    private void chooseDate(LocalDate date, Consumer<LocalDate> selected) {
        new DatePickerDialog(this, (view, year, month, day) -> selected.accept(LocalDate.of(year, month + 1, day)),
            date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth()).show();
    }

    private void manualExpense(Trip.ManualExpense existing) {
        if (busy) return;
        var fields = dialogFields();
        var vendor = input("Vendor", existing == null ? "" : existing.vendor(),
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 96);
        fields.addView(vendor);
        var priorRate = existing == null ? null : trip.extras().exchanges().get(existing.id());
        var amount = input("Amount in ₹", existing == null ? "" : priorRate != null ? priorRate.original().toPlainString()
            : CategorySplit.rupees(existing.amount()).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        fields.addView(amount);
        var foreign = new CheckBox(this);
        foreign.setText("Foreign currency · settle in INR");
        foreign.setMinHeight(dp(48));
        foreign.setChecked(priorRate != null);
        fields.addView(foreign);
        var exchange = column();
        fields.addView(exchange);
        var code = input("Currency code (USD, EUR…)", priorRate == null ? "" : priorRate.currency(), InputType.TYPE_CLASS_TEXT, 3);
        var rate = input("INR per 1 foreign unit", priorRate == null ? "" : priorRate.inrPerUnit().toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        var rateDate = input("Rate date (YYYY-MM-DD)", priorRate == null ? "" : priorRate.date().toString(), InputType.TYPE_CLASS_TEXT, 10);
        exchange.addView(code);
        exchange.addView(rate);
        exchange.addView(rateDate);
        Runnable showCurrency = () -> {
            exchange.setVisibility(foreign.isChecked() ? View.VISIBLE : View.GONE);
            amount.setHint(foreign.isChecked() ? "Foreign amount" : "Amount in ₹");
        };
        foreign.setOnCheckedChangeListener((view, enabled) -> {
            if (priorRate != null) amount.setText(enabled ? priorRate.original().toPlainString() : CategorySplit.rupees(existing.amount()).toPlainString());
            showCurrency.run();
        });
        showCurrency.run();
        var now = ZonedDateTime.now(trip.zone()).withSecond(0).withNano(0);
        LocalDate initialDay = now.toLocalDate().isBefore(trip.from()) ? trip.from()
            : now.toLocalDate().isAfter(trip.through()) ? trip.through() : now.toLocalDate();
        LocalDateTime[] timestamp = {existing == null ? initialDay.atTime(now.toLocalTime())
            : LocalDateTime.ofInstant(existing.time(), trip.zone())};
        var dates = new LinearLayout(this);
        fields.addView(dates);
        var date = action(dates, dateButton("Date", timestamp[0].toLocalDate()), "date", false, () -> {});
        var time = action(dates, timeButton(timestamp[0].toLocalTime()), "time", false, () -> {});
        var status = text(fields, "", 13, accent, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        date.setOnClickListener(view -> chooseDate(timestamp[0].toLocalDate(), selected -> {
            if (selected.isBefore(trip.from()) || selected.isAfter(trip.through())) {
                status.setText("Choose a date within the trip.");
                return;
            }
            timestamp[0] = selected.atTime(timestamp[0].toLocalTime());
            date.setText(dateButton("Date", selected));
            status.setText("");
        }));
        time.setOnClickListener(view -> {
            var current = timestamp[0].toLocalTime();
            new TimePickerDialog(this, (picker, hour, minute) -> {
                timestamp[0] = timestamp[0].toLocalDate().atTime(hour, minute);
                time.setText(timeButton(timestamp[0].toLocalTime()));
                status.setText("");
            }, current.getHour(), current.getMinute(), android.text.format.DateFormat.is24HourFormat(this)).show();
        });
        text(fields, "Payment method", 13, muted, true);
        var methods = Arrays.stream(Trip.Method.values()).map(method -> method.label).toArray(String[]::new);
        var method = spinner(fields, "Payment method", methods,
            existing == null ? Trip.Method.CASH.ordinal() : trip.method(existing.entry()).ordinal());
        if (existing != null && !trip.choice(existing.entry()).custom().isEmpty()) {
            text(fields, "Changing the amount resets this expense’s custom shares to equal.", 13, muted, false);
        }
        var builder = new AlertDialog.Builder(this).setTitle(existing == null ? "Add expense" : "Edit expense")
            .setView(scrollForm(fields)).setNegativeButton("Cancel", null).setPositiveButton("Save", null);
        if (existing != null && trip.reconciliation().refundAmount(existing.id()) == 0) builder.setNeutralButton("Remove", null);
        var dialog = builder.show();
        if (dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
            new AlertDialog.Builder(this).setTitle("Remove expense?")
                .setMessage(existing.vendor() + " · " + Trip.money(existing.amount()))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (choice, which) -> save(trip.removeManual(existing.id()), () -> {
                    dialog.dismiss();
                    scan = trip.scan(inbox);
                    render(true);
                })).show());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String raw = amount.getText().toString().trim();
                if (!raw.matches(foreign.isChecked() ? "[0-9]{1,17}(?:[.][0-9]{1,6})?" : "[0-9]{1,17}(?:[.][0-9]{1,2})?")) {
                    throw new IllegalArgumentException("Enter an amount with up to two decimal places.");
                }
                TripExtras.Exchange converted = foreign.isChecked()
                    ? TripExtras.Exchange.create(code.getText().toString().trim().toUpperCase(Locale.ROOT), new BigDecimal(raw),
                        new BigDecimal(rate.getText().toString().trim()), LocalDate.parse(rateDate.getText().toString().trim())) : null;
                long paise = converted == null ? CategorySplit.paise(new BigDecimal(raw)) : converted.paise();
                if (existing != null && trip.reconciliation().refundAmount(existing.id()) > paise) {
                    throw new IllegalArgumentException("Amount cannot be lower than linked refunds.");
                }
                var offsets = trip.zone().getRules().getValidOffsets(timestamp[0]);
                if (offsets.isEmpty()) {
                    status.setText("Choose another time. The clock skips this time on that date.");
                    return;
                }
                var instant = existing != null && LocalDateTime.ofInstant(existing.time(), trip.zone()).equals(timestamp[0])
                    ? existing.time() : timestamp[0].toInstant(offsets.get(0));
                var selected = Trip.Method.values()[method.getSelectedItemPosition()];
                String name = vendor.getText().toString();
                var expense = existing == null ? Trip.ManualExpense.create(name, paise, instant, selected)
                    : new Trip.ManualExpense(existing.id(), name, paise, instant, selected);
                var updated = trip.saveManual(expense);
                save(updated.withExtras(updated.extras().exchange(expense.id(), converted)), () -> {
                    dialog.dismiss();
                    scan = trip.scan(inbox);
                    filter = null;
                    expanded.add(trip.day(expense.entry()));
                    render(true);
                });
            } catch (ArithmeticException | IllegalArgumentException | java.time.DateTimeException error) {
                status.setText(error instanceof ArithmeticException ? "The amount is too large." : error.getMessage());
            }
        });
    }

    private String timeButton(LocalTime time) {
        String pattern = android.text.format.DateFormat.is24HourFormat(this) ? "HH:mm" : "h:mm a";
        return time.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()));
    }

    private ScrollView scrollForm(LinearLayout fields) {
        var form = new ScrollView(this);
        form.addView(fields);
        return form;
    }

    private void mainTabs(LinearLayout host) {
        for (int i = 0; i < MainActivity.TABS.length; i++) {
            String name = MainActivity.TABS[i];
            boolean selected = "Trips".equals(name);
            var tab = column();
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(dp(56));
            if (selected) tab.setBackground(shape(tint));
            host.addView(tab, new LinearLayout.LayoutParams(0, -1, 1));
            glyph(tab, MainActivity.TAB_ICONS[i]);
            var label = text(tab, name, 11, selected ? accent : muted, selected);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tab.setSelected(selected);
            clickableRow(tab, name, () -> {
                if (busy || selected) return;
                var target = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.TAB_EXTRA, name);
                startActivity(target);
                finish();
            });
        }
    }

    private void clickableRow(View row, String description, Runnable action) {
        row.setMinimumHeight(dp(48));
        row.setContentDescription(description);
        row.setFocusable(true);
        row.setOnClickListener(view -> action.run());
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(Button.class.getName());
            }
        });
    }

    private void glyph(LinearLayout target, int resource) {
        var image = new ImageView(this);
        image.setImageResource(resource);
        image.setColorFilter(accent);
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var params = new LinearLayout.LayoutParams(dp(24), dp(24));
        if (target.getOrientation() == LinearLayout.HORIZONTAL) params.setMarginEnd(dp(8));
        target.addView(image, params);
    }

    private ImageButton iconAction(LinearLayout host, int resource, String label, boolean primary, Runnable action) {
        var button = new ImageButton(this);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setImageResource(resource);
        button.setColorFilter(accent);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(outline), shape(primary ? tint : surface), null));
        var size = new LinearLayout.LayoutParams(dp(48), dp(48));
        size.setMargins(dp(3), dp(2), dp(3), dp(2));
        host.addView(button, size);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void review(Trip.Summary summary) {
        var total = text(page, Trip.money(summary.total()), 23, accent, true);
        total.setContentDescription("Included net total " + Trip.money(summary.total()));
        text(page, "Included expenses only · Purchases " + Trip.money(summary.purchases()) + " · Refunds "
            + Trip.money(summary.refunded()), 13, muted, false);
        var scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        page.addView(scroller);
        var chips = new LinearLayout(this);
        scroller.addView(chips);
        filterChip(chips, null, "All", summary.included().size(), summary.total());
        for (var method : Trip.Method.values()) {
            int count = 0;
            for (var item : summary.included()) if (trip.method(item) == method) count++;
            filterChip(chips, method, method.label, count, summary.byMethod().getOrDefault(method, BigInteger.ZERO));
        }
        var days = new LinkedHashMap<LocalDate, List<Trip.Entry>>();
        for (var item : scan.entries()) {
            if (filter != null && trip.method(item) != filter) continue;
            days.computeIfAbsent(trip.day(item), ignored -> new ArrayList<>()).add(item);
        }
        if (days.isEmpty()) {
            String note = scan.entries().isEmpty() ? "No expenses in this date range. Use + to add one." : "No expenses match this filter.";
            text(card(page), note, 14, muted, false);
            return;
        }
        for (var entry : days.entrySet()) {
            LocalDate day = entry.getKey();
            boolean open = expanded.contains(day);
            var group = card(page);
            var dayRow = new LinearLayout(this);
            dayRow.setGravity(Gravity.CENTER_VERTICAL);
            group.addView(dayRow);
            glyph(dayRow, R.drawable.trip_date);
            var heading = text(dayRow, day.format(DAY) + " · " + entry.getValue().size(), 14, ink, true);
            heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            glyph(dayRow, open ? R.drawable.trip_up : R.drawable.trip_down);
            clickableRow(dayRow, day.format(DAY) + (open ? ", collapse expenses" : ", expand expenses"), () -> {
                if (!expanded.add(day)) expanded.remove(day);
                render(true);
            });
            if (!open) continue;
            int limit = limits.getOrDefault(day, PAGE_SIZE);
            for (var item : entry.getValue().subList(0, Math.min(limit, entry.getValue().size()))) expenseRow(group, item);
            if (entry.getValue().size() > limit) {
                button(group, "Show more on this day", null, false, () -> { limits.put(day, limit + PAGE_SIZE); render(true); });
            }
        }
    }

    private void filterChip(LinearLayout chips, Trip.Method method, String name, int count, BigInteger subtotal) {
        var chip = button(chips, name + "  ·  " + count + "\n" + Trip.money(subtotal),
            method == Trip.Method.UPI ? "upi" : method == Trip.Method.CARD ? "card" : method == Trip.Method.CASH ? "cash" : null, method == filter, () -> {
                filter = method;
                expanded.clear();
                for (var item : scan.entries()) {
                    if (method == null || trip.method(item) == method) { expanded.add(trip.day(item)); break; }
                }
                render(false);
            });
        chip.setSelected(method == filter);
    }

    private void expenseRow(LinearLayout group, Trip.Entry item) {
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        group.addView(row);
        var box = new CheckBox(this);
        box.setMinHeight(dp(48));
        box.setChecked(!trip.choice(item).excluded());
        box.setContentDescription("Include " + item.display() + " " + Trip.money(item.amount()));
        box.setOnClickListener(view -> {
            if (busy) { box.setChecked(!trip.choice(item).excluded()); return; }
            boolean included = box.isChecked();
            save(trip.choose(item, trip.choice(item).included(included)), () -> render(true));
        });
        row.addView(box, new LinearLayout.LayoutParams(dp(48), dp(48)));
        var itemText = column();
        itemText.setPadding(dp(4), dp(6), dp(2), dp(6));
        row.addView(itemText, new LinearLayout.LayoutParams(0, -2, 1));
        var primary = new LinearLayout(this);
        primary.setGravity(Gravity.CENTER_VERTICAL);
        itemText.addView(primary);
        var configuration = getResources().getConfiguration();
        boolean stacked = configuration.screenWidthDp < 360 || configuration.fontScale > 1.2f;
        var price = Trip.money(trip.netAmount(item));
        if (stacked || price.length() > 12) {
            primary.setOrientation(LinearLayout.VERTICAL);
            text(primary, item.display(), 15, ink, true);
            text(primary, price, 15, ink, true);
        } else {
            var vendor = text(primary, item.display(), 15, ink, true);
            vendor.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            vendor.setMaxLines(2);
            vendor.setEllipsize(android.text.TextUtils.TruncateAt.END);
            text(primary, price, 15, ink, true).setPadding(dp(6), dp(4), 0, dp(4));
        }
        text(itemText, trip.timestamp(item), 12, muted, false);
        var rate = trip.extras().exchanges().get(item.id());
        if (rate != null) text(itemText, rate.label(), 12, muted, false);
        String meta = trip.method(item).label + (item.isManual() ? " · Manual" : "");
        if (scan.possibleDuplicates().contains(item.id())) meta += " · Possible duplicate";
        boolean linked = trip.reconciliation().duplicates().containsKey(item.id());
        if (linked) meta += " · Linked duplicate";
        if (trip.choice(item).excluded()) meta += " · Excluded";
        var methodRow = new LinearLayout(this);
        methodRow.setGravity(Gravity.CENTER_VERTICAL);
        itemText.addView(methodRow);
        glyph(methodRow, methodIcon(trip.method(item)));
        text(methodRow, meta, 12, muted, false);
        box.setEnabled(!linked);
        if (linked) box.setChecked(false);
        boolean open = expenseDetails.contains(item.id());
        if (item.isManual()) {
            clickableRow(itemText, "Edit " + item.display(), () -> manualExpense(trip.manual().get(item.id())));
            iconAction(row, R.drawable.trip_edit, "Edit " + item.display(), false,
                () -> manualExpense(trip.manual().get(item.id())));
            iconAction(row, R.drawable.trip_cash, "Receipt and refunds for " + item.display(), false, () -> {
                var fields = dialogFields();
                button(fields, "Receipt and items", null, false, () -> receipt(item));
                refundActions(fields, item);
                new AlertDialog.Builder(this).setTitle("Expense details").setView(scrollForm(fields)).setPositiveButton("Close", null).show();
            });
        } else {
            Runnable toggle = () -> {
                if (!expenseDetails.add(item.id())) expenseDetails.remove(item.id());
                render(true);
            };
            String label = (open ? "Hide SMS from " : "Show SMS from ") + item.display();
            clickableRow(itemText, item.display() + ", " + Trip.money(item.amount()) + ", "
                + trip.timestamp(item) + ", " + meta + ", " + (open ? "collapse SMS" : "expand SMS"), toggle);
            iconAction(row, open ? R.drawable.trip_up : R.drawable.trip_down, label, false, toggle);
        }
        if (!open || item.isManual()) return;
        var details = column();
        details.setBackground(shape(tint));
        details.setPadding(dp(12), dp(8), dp(12), dp(8));
        group.addView(details, new LinearLayout.LayoutParams(-1, -2));
        text(details, "Original SMS", 12, accent, true);
        text(details, item.sms(), 14, ink, false).setTextIsSelectable(true);
        button(details, "Expense options", "edit", false, () -> editExpense(item));
        if (linked) button(details, "Undo duplicate link", null, false, () ->
            save(trip.reconciled(trip.reconciliation().unlink(item.id())), () -> render(true)));
        var peers = scan.duplicatePeers().get(item.id());
        if (peers != null) button(details, "Compare alerts", null, false, () -> compareAlerts(item, peers));
        refundActions(details, item);
        button(details, "Receipt and items", null, false, () -> receipt(item));
    }

    private void compareAlerts(Trip.Entry item, Set<String> peers) {
        var candidates = new ArrayList<Trip.Entry>();
        for (var entry : scan.entries()) if (peers.contains(entry.id())) candidates.add(entry);
        if (candidates.size() == 1) {
            compareAlerts(item, candidates.get(0));
            return;
        }
        String[] labels = candidates.stream().map(other -> other.display() + " · " + trip.timestamp(other)).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Choose an alert to compare")
            .setItems(labels, (dialog, index) -> compareAlerts(item, candidates.get(index)))
            .setNegativeButton("Cancel", null).show();
    }

    private void compareAlerts(Trip.Entry item, Trip.Entry other) {
        var fields = dialogFields();
        text(fields, item.display() + " · " + trip.timestamp(item), 15, ink, true);
        text(fields, item.sms(), 14, muted, false);
        text(fields, other.display() + " · " + trip.timestamp(other), 15, ink, true);
        text(fields, other.sms(), 14, muted, false);
        new AlertDialog.Builder(this).setTitle("Compare alerts").setView(scrollForm(fields))
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Keep both", (dialog, which) -> updateReconciliation(trip.reconciliation().keep(item.id(), other.id())))
            .setPositiveButton("Link as one", (dialog, which) -> {
                var current = trip.choice(item);
                var secondary = trip.choice(other);
                var primary = current.equals(Trip.Choice.DEFAULT) && !secondary.equals(Trip.Choice.DEFAULT) ? other : item;
                var duplicate = primary == item ? other : item;
                new AlertDialog.Builder(this).setTitle("Link duplicate alerts?")
                    .setMessage("The expense will use the selections from " + primary.display() + " · " + trip.timestamp(primary)
                        + ". The other alert and its edits stay available if you undo the link.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Link", (confirm, ignored) -> {
                        try { updateReconciliation(trip.reconciliation().link(primary, duplicate)); }
                        catch (IllegalArgumentException error) { toast(error.getMessage()); }
                    }).show();
            }).show();
    }

    private void refundActions(LinearLayout host, Trip.Entry purchase) {
        if (trip.reconciliation().duplicates().containsKey(purchase.id())) return;
        for (var entry : trip.reconciliation().refunds().entrySet()) {
            var refund = entry.getValue();
            if (!refund.purchase().equals(purchase.id())) continue;
            text(host, "Refund " + Trip.money(refund.paise()) + " · " + dateTime(refund.time()), 13, muted, false);
            button(host, "Unlink refund", null, false, () -> updateReconciliation(trip.reconciliation().unrefund(entry.getKey())));
        }
        if (trip.netAmount(purchase) > 0) button(host, "Link refund", null, false, () -> chooseRefund(purchase));
    }

    private void chooseRefund(Trip.Entry purchase) {
        var used = new HashSet<String>();
        for (var saved : trips) used.addAll(saved.reconciliation().refunds().keySet());
        var candidates = new ArrayList<Ledger.Message>();
        for (var sms : inbox) {
            var transaction = sms.transaction();
            if (transaction == null || transaction.kind != FinanceSms.Kind.REFUND
                    || java.time.Instant.ofEpochMilli(sms.date).isBefore(purchase.time())
                    || transaction.amount.signum() <= 0 || transaction.amount.compareTo(CategorySplit.rupees(trip.netAmount(purchase))) > 0
                    || used.contains(CategoryReview.fingerprint(sms))) continue;
            candidates.add(sms);
        }
        if (candidates.isEmpty()) {
            toast("No unused refund alerts fit this purchase.");
            return;
        }
        String[] labels = candidates.stream().map(sms -> Trip.money(CategorySplit.paise(sms.transaction().amount))
            + " · " + sms.sender + " · " + dateTime(java.time.Instant.ofEpochMilli(sms.date))).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Select refund alert").setItems(labels, (dialog, index) -> {
            var sms = candidates.get(index);
            new AlertDialog.Builder(this).setTitle("Confirm refund").setMessage(sms.body)
                .setNegativeButton("Cancel", null).setPositiveButton("Link", (confirm, which) -> {
                    try { updateReconciliation(trip.reconciliation().refund(purchase, sms)); }
                    catch (IllegalArgumentException | ArithmeticException error) { toast(error.getMessage()); }
                }).show();
        }).setNegativeButton("Cancel", null).show();
    }

    private void settle(Trip.Summary summary) {
        var transfers = card(page);
        text(transfers, "Who pays whom", 18, ink, true);
        if (summary.transfers().isEmpty()) text(transfers, "No outstanding transfers.", 14, muted, false);
        for (var item : summary.transfers()) {
            text(transfers, item.from() + " pays " + item.to() + " " + Trip.money(item.amount()), 15, ink, true);
            button(transfers, "Record repayment", "people", false, () -> recordRepayment(item));
            if (Trip.YOU.equals(item.to())) addSuggestions(transfers, item);
        }
        for (var person : summary.balances().entrySet()) {
            var balance = person.getValue();
            var tile = card(page);
            text(tile, person.getKey(), 15, ink, true);
            text(tile, "Paid " + Trip.money(balance.paid()) + " · Share " + Trip.money(balance.share()), 13, muted, false);
            text(tile, "Settled " + Trip.money(balance.settled()) + " · Outstanding " + Trip.money(balance.net())
                + (balance.overpaid() ? " · Overpaid" : ""), 13, accent, true);
        }
        if (!trip.reconciliation().payments().isEmpty()) text(page, "Recorded repayments", 18, ink, true);
        for (var entry : trip.reconciliation().payments().entrySet()) {
            var repayment = entry.getValue();
            var tile = card(page);
            text(tile, repayment.from() + " paid " + repayment.to() + " " + Trip.money(repayment.paise()), 15, ink, true);
            text(tile, dateTime(repayment.time()), 13, muted, false);
            if (!repayment.note().isEmpty()) text(tile, repayment.note(), 13, muted, false);
            button(tile, "Undo repayment", null, false, () -> new AlertDialog.Builder(this).setTitle("Undo repayment?")
                .setMessage("This payment will be removed from the trip and its balance will be recalculated.")
                .setNegativeButton("Cancel", null).setPositiveButton("Undo", (dialog, which) ->
                    updateReconciliation(trip.reconciliation().undo(entry.getKey()))).show());
        }
    }

    private void addSuggestions(LinearLayout host, Trip.Transfer item) {
        var claimed = new WorkbenchData(new Archive.State(inbox, Collections.emptySet()), trips).adjustments().repayments();
        var used = PeopleSplit.linkedCredits(inbox);
        used.addAll(claimed);
        long start = trip.from().atStartOfDay(trip.zone()).toInstant().toEpochMilli();
        for (var sms : PeopleSplit.suggestions(inbox, start, item.from(), new BigDecimal(item.amount(), 2), used, 5)) {
            long amount = CategorySplit.paise(sms.transaction().amount);
            button(host, "Review " + Trip.money(amount) + " SMS", null, false, () ->
                new AlertDialog.Builder(this).setTitle("Confirm repayment SMS").setMessage(sms.body)
                    .setNegativeButton("Cancel", null).setPositiveButton("Confirm", (dialog, which) -> {
                        var payment = new TripReconciliation.Payment(item.from(), item.to(), amount,
                            java.time.Instant.ofEpochMilli(sms.date), "", CategoryReview.fingerprint(sms));
                        try { updateReconciliation(trip.reconciliation().payment(payment)); }
                        catch (IllegalArgumentException error) { toast(error.getMessage()); }
                    }).show());
        }
    }

    private void recordRepayment(Trip.Transfer item) {
        var fields = dialogFields();
        var amount = input("Amount in ₹", new BigDecimal(item.amount(), 2).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        var note = input("Note (optional)", "", InputType.TYPE_CLASS_TEXT, 240);
        fields.addView(amount);
        fields.addView(note);
        LocalDateTime[] dateTime = {LocalDateTime.now(trip.zone()).withSecond(0).withNano(0)};
        var dates = new LinearLayout(this);
        fields.addView(dates);
        var date = action(dates, dateButton("Date", dateTime[0].toLocalDate()), "date", false, () -> {});
        var time = action(dates, timeButton(dateTime[0].toLocalTime()), "time", false, () -> {});
        date.setOnClickListener(view -> chooseDate(dateTime[0].toLocalDate(), selected -> {
            dateTime[0] = selected.atTime(dateTime[0].toLocalTime());
            date.setText(dateButton("Date", selected));
        }));
        time.setOnClickListener(view -> new TimePickerDialog(this, (picker, hour, minute) -> {
            dateTime[0] = dateTime[0].toLocalDate().atTime(hour, minute);
            time.setText(timeButton(dateTime[0].toLocalTime()));
        }, dateTime[0].getHour(), dateTime[0].getMinute(), android.text.format.DateFormat.is24HourFormat(this)).show());
        var dialog = new AlertDialog.Builder(this).setTitle(item.from() + " pays " + item.to())
            .setView(scrollForm(fields)).setNegativeButton("Cancel", null).setPositiveButton("Record", null).show();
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
                save(trip.reconciled(trip.reconciliation().payment(payment)), () -> { dialog.dismiss(); render(true); });
            } catch (IllegalArgumentException | ArithmeticException error) { amount.setError(error.getMessage()); }
        });
    }

    private void updateReconciliation(TripReconciliation reconciliation) {
        save(trip.reconciled(reconciliation), () -> render(true));
    }

    private String dateTime(java.time.Instant time) {
        return DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm", Locale.ENGLISH).format(time.atZone(trip.zone()));
    }

    private int methodIcon(Trip.Method method) {
        switch (method) {
            case CARD: return R.drawable.trip_card;
            case UPI: return R.drawable.trip_upi;
            case CASH: return R.drawable.trip_cash;
            default: return R.drawable.trip_unknown;
        }
    }

    private void split(Trip.Summary summary) {
        text(page, "Traveler balances", 19, ink, true);
        text(page, "Default split · " + trip.extras().mode().name().toLowerCase(Locale.ROOT), 14, muted, false);
        button(page, "Trip share defaults", "split", false, this::shareDefaults);
        button(page, "Add traveler", "people", false, this::addTraveler).setEnabled(trip.travelers().size() < Trip.MAX_TRAVELERS);
        for (var entry : summary.balances().entrySet()) {
            var tile = card(page);
            var balance = entry.getValue();
            text(tile, entry.getKey(), 17, ink, true);
            text(tile, "Paid " + Trip.money(balance.paid()) + "  ·  Share " + Trip.money(balance.share()), 14, muted, false);
            String status = balance.net().signum() == 0 ? "Settled" : balance.net().signum() > 0 ? "To receive" : "To pay";
            text(tile, "Settled " + Trip.money(balance.settled()) + " · Outstanding " + status + " "
                + Trip.money(balance.net().abs()), 14, accent, true);
        }
        text(page, "Expense splits", 18, ink, true);
        for (var item : summary.included().subList(0, Math.min(PAGE_SIZE, summary.included().size()))) {
            button(page, item.display() + "  ·  " + Trip.money(item.amount()) + "\nPaid by " + trip.choice(item).payer(),
                "split", false, () -> editExpense(item));
        }
        if (summary.included().size() > PAGE_SIZE) {
            button(page, "Review all expenses", null, false, () -> move(Screen.REVIEW));
        }
    }

    private void shareDefaults() {
        var body = dialogFields();
        var mode = spinner(body, "Default split", new String[]{"Equal", "Weights", "Percentages"}, trip.extras().mode().ordinal());
        var fields = new LinkedHashMap<String, EditText>();
        for (String person : trip.travelers()) {
            long value = trip.extras().weights().getOrDefault(person, 0L);
            String initial = trip.extras().mode() == TripExtras.Mode.PERCENT ? CategorySplit.rupees(value).toPlainString()
                : Long.toString(Math.max(1, value));
            var field = input(person, initial, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 9);
            field.setContentDescription("Default share for " + person);
            text(body, person, 13, ink, true);
            body.addView(field);
            fields.put(person, field);
        }
        var status = text(body, "Use whole numbers for weights, or percentages totaling 100%.", 13, muted, false);
        var dialog = new AlertDialog.Builder(this).setTitle("Trip share defaults").setView(scrollForm(body))
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                var selected = TripExtras.Mode.values()[mode.getSelectedItemPosition()];
                var weights = new LinkedHashMap<String, Long>();
                if (selected != TripExtras.Mode.EQUAL) for (var entry : fields.entrySet()) {
                    String raw = entry.getValue().getText().toString().trim();
                    if (!raw.matches(selected == TripExtras.Mode.WEIGHT ? "[0-9]{1,7}" : "[0-9]{1,3}(?:[.][0-9]{1,2})?")) {
                        throw new IllegalArgumentException("Enter a share for each traveler.");
                    }
                    weights.put(entry.getKey(), selected == TripExtras.Mode.WEIGHT ? Long.parseLong(raw) : CategorySplit.paise(new BigDecimal(raw)));
                }
                save(trip.withExtras(trip.extras().defaults(selected, weights)), () -> { dialog.dismiss(); render(true); });
            } catch (IllegalArgumentException | ArithmeticException error) { status.setText(error.getMessage()); }
        });
    }

    private void receipt(Trip.Entry expense) {
        var receipt = trip.extras().receipts().getOrDefault(expense.id(),
            new TripExtras.Receipt(new byte[0], Collections.emptyList()));
        var fields = dialogFields();
        if (receipt.image().length != 0) {
            var preview = new ImageView(this);
            preview.setAdjustViewBounds(true);
            preview.setContentDescription("Receipt image");
            var image = decodeReceipt(receipt.image());
            if (image != null) {
                preview.setImageBitmap(image);
                fields.addView(preview, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        var dialog = new AlertDialog.Builder(this).setTitle("Receipt · " + expense.display()).setView(scrollForm(fields))
            .setNegativeButton("Close", null).create();
        button(fields, receipt.image().length == 0 ? "Attach receipt photo" : "Replace photo", null, false, () -> {
            if (busy) return;
            dialog.dismiss();
            attachingExpense = expense.id();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), RECEIPT_IMAGE);
        });
        if (receipt.image().length != 0) button(fields, "Remove photo", null, false, () ->
            new AlertDialog.Builder(this).setTitle("Remove receipt photo?")
                .setNegativeButton("Cancel", null).setPositiveButton("Remove", (ask, which) ->
                    saveReceipt(expense, new TripExtras.Receipt(new byte[0], receipt.lines()), dialog)).show());
        BigInteger total = BigInteger.ZERO;
        for (int i = 0; i < receipt.lines().size(); i++) {
            var line = receipt.lines().get(i);
            total = total.add(BigInteger.valueOf(line.paise()));
            int index = i;
            button(fields, line.description() + " · " + Trip.money(line.paise()), "edit", false,
                () -> editReceiptLine(expense, receipt, index, dialog));
        }
        text(fields, "Itemized " + Trip.money(total) + " · Purchase " + Trip.money(expense.amount()), 13, muted, true);
        button(fields, "Add item", null, false, () -> editReceiptLine(expense, receipt, -1, dialog))
            .setEnabled(receipt.lines().size() < 200);
        dialog.show();
    }

    private android.graphics.Bitmap decodeReceipt(byte[] bytes) {
        var bounds = new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        var options = new android.graphics.BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / options.inSampleSize > 1500 || bounds.outHeight / options.inSampleSize > 1500) {
            options.inSampleSize *= 2;
        }
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private void editReceiptLine(Trip.Entry expense, TripExtras.Receipt receipt, int index, AlertDialog previous) {
        var fields = dialogFields();
        var line = index < 0 ? null : receipt.lines().get(index);
        var name = input("Item name", line == null ? "" : line.description(), InputType.TYPE_CLASS_TEXT, 120);
        var amount = input("Amount in ₹", line == null ? "" : CategorySplit.rupees(line.paise()).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        fields.addView(name);
        fields.addView(amount);
        var next = new ArrayList<>(receipt.lines());
        var builder = new AlertDialog.Builder(this).setTitle("Receipt item").setView(fields).setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null);
        if (line != null) builder.setNeutralButton("Remove", (dialog, which) -> {
            next.remove(index);
            saveReceipt(expense, new TripExtras.Receipt(receipt.image(), next), previous);
        });
        var dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String raw = amount.getText().toString().trim();
                if (!raw.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException("Enter a rupee amount.");
                var item = new TripExtras.Line(name.getText().toString(), CategorySplit.paise(new BigDecimal(raw)));
                if (index < 0) next.add(item); else next.set(index, item);
                dialog.dismiss();
                saveReceipt(expense, new TripExtras.Receipt(receipt.image(), next), previous);
            } catch (IllegalArgumentException | ArithmeticException error) { amount.setError(error.getMessage()); }
        });
    }

    private void saveReceipt(Trip.Entry expense, TripExtras.Receipt receipt, AlertDialog previous) {
        save(trip.withExtras(trip.extras().receipt(expense.id(), receipt)), () -> {
            if (previous != null) previous.dismiss();
            render(true);
            receipt(expense);
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request != RECEIPT_IMAGE || result != RESULT_OK || intent == null || intent.getData() == null) return;
        pendingReceipt = intent.getData();
        whenUnlocked(this::attachPendingReceipt);
    }

    private void attachPendingReceipt() {
        if (trip == null || pendingReceipt == null || attachingExpense == null) return;
        var uri = pendingReceipt;
        pendingReceipt = null;
        for (var expense : scan.entries()) {
            if (!attachingExpense.equals(expense.id())) continue;
            run(() -> {
                try (var input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new java.io.IOException("Receipt could not be opened.");
                    var buffer = new java.io.ByteArrayOutputStream();
                    var chunk = new byte[4096];
                    for (int count; (count = input.read(chunk)) >= 0;) {
                        if (buffer.size() + count > TripExtras.ATTACHMENT_LIMIT) throw new java.io.IOException("Choose a receipt image up to 2 MB.");
                        buffer.write(chunk, 0, count);
                    }
                    byte[] bytes = buffer.toByteArray();
                    if (decodeReceipt(bytes) == null) throw new java.io.IOException("Choose a supported receipt image.");
                    return bytes;
                }
            }, bytes -> {
                var existing = trip.extras().receipts().get(expense.id());
                saveReceipt(expense, new TripExtras.Receipt(bytes,
                    existing == null ? Collections.emptyList() : existing.lines()), null);
            });
            return;
        }
    }

    private void addTraveler() {
        var fields = dialogFields();
        var traveler = input("Traveler name", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 64);
        fields.addView(traveler);
        var dialog = new AlertDialog.Builder(this).setTitle("Add traveler").setView(fields)
            .setNegativeButton("Cancel", null).setPositiveButton("Add", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                save(trip.addTraveler(traveler.getText().toString()), () -> {
                    dialog.dismiss();
                    render(true);
                    flash("Split updated", "split");
                });
            } catch (IllegalArgumentException error) {
                traveler.setError(error.getMessage());
            }
        });
    }

    private record Allocation(CheckBox included, EditText amount) {}

    private void editExpense(Trip.Entry item) {
        var choice = trip.choice(item);
        var body = dialogFields();
        text(body, Trip.money(item.amount()) + "  ·  " + trip.timestamp(item), 14, muted, true);
        if (scan.possibleDuplicates().contains(item.id())) {
            text(body, "Possible duplicate. Compare with the other alerts in this trip before including it.", 14, accent, false);
        }
        var includeExpense = new CheckBox(this);
        includeExpense.setText("Include in trip");
        includeExpense.setChecked(!choice.excluded());
        includeExpense.setMinHeight(dp(48));
        body.addView(includeExpense);
        text(body, "Payment method", 14, muted, true);
        String[] methods = new String[Trip.Method.values().length + 1];
        methods[0] = (item.isManual() ? "Entered · " : "Detected · ") + item.method().label;
        for (var value : Trip.Method.values()) methods[value.ordinal() + 1] = value.label;
        var method = spinner(body, "Payment method", methods, choice.method() == null ? 0 : choice.method().ordinal() + 1);
        text(body, "Paid by", 14, muted, true);
        var payer = spinner(body, "Paid by", trip.travelers().toArray(new String[0]), trip.travelers().indexOf(choice.payer()));
        var mode = spinner(body, "Share method", new String[]{"Trip defaults", "Equal for selected travelers", "Custom amounts"},
            choice.custom().isEmpty() ? trip.extras().equal().contains(item.id()) ? 1 : 0 : 2);
        var status = text(body, "", 14, accent, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var rows = new LinkedHashMap<String, Allocation>();
        var allocations = trip.shares(item, choice);
        for (String name : trip.travelers()) {
            var line = new LinearLayout(this);
            body.addView(line);
            var selected = new CheckBox(this);
            selected.setMinHeight(dp(48));
            selected.setText(name);
            selected.setChecked(allocations.containsKey(name));
            line.addView(selected, new LinearLayout.LayoutParams(0, -2, 1));
            Long initial = allocations.get(name);
            var amount = input("Amount in ₹", initial == null ? "" : CategorySplit.rupees(initial).toPlainString(),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
            amount.setContentDescription("Share amount for " + name);
            line.addView(amount, new LinearLayout.LayoutParams(dp(118), -2));
            rows.put(name, new Allocation(selected, amount));
        }
        var scroller = new ScrollView(this);
        scroller.addView(body);
        var dialog = new AlertDialog.Builder(this).setTitle(item.display()).setView(scroller)
            .setNegativeButton("Cancel", null).setPositiveButton("Save expense", null).show();
        var save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable validate = () -> {
            boolean custom = mode.getSelectedItemPosition() == 2;
            rows.values().forEach(row -> {
                row.amount().setVisibility(custom ? View.VISIBLE : View.GONE);
                row.amount().setEnabled(custom && row.included().isChecked());
            });
            try {
                var draft = allocationChoice(includeExpense.isChecked(), method, payer, mode, rows, item);
                save.setEnabled(true);
                status.setText(custom ? "Custom shares fully allocated" : trip.shares(item, draft).size() + " travelers sharing");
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
            row.amount().addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) { validate.run(); }
                @Override public void afterTextChanged(Editable text) {}
            });
        });
        body.requestFocus();
        validate.run();
        save.setOnClickListener(view -> {
            try {
                var draft = allocationChoice(includeExpense.isChecked(), method, payer, mode, rows, item);
                var extras = trip.extras().equal(item.id(), mode.getSelectedItemPosition() == 1);
                save(trip.choose(item, draft).withExtras(extras), () -> {
                    dialog.dismiss();
                    render(true);
                    if (screen == Screen.SPLIT) flash("Split saved", "split");
                });
            } catch (ArithmeticException | IllegalArgumentException error) {
                validate.run();
            }
        });
    }

    private Trip.Choice allocationChoice(boolean included, Spinner method, Spinner payer, Spinner mode,
            Map<String, Allocation> rows, Trip.Entry item) {
        int selectedMethod = method.getSelectedItemPosition();
        int payerIndex = payer.getSelectedItemPosition();
        if (selectedMethod < 0 || payerIndex < 0) throw new IllegalArgumentException("Choose a payment method and payer.");
        var travelers = new ArrayList<String>();
        var custom = new LinkedHashMap<String, Long>();
        for (var entry : rows.entrySet()) {
            if (!entry.getValue().included().isChecked()) continue;
            travelers.add(entry.getKey());
            if (mode.getSelectedItemPosition() == 2) {
                String text = entry.getValue().amount().getText().toString().trim();
                if (!text.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException("Enter an amount for each selected traveler.");
                custom.put(entry.getKey(), CategorySplit.paise(new BigDecimal(text)));
            }
        }
        if (travelers.isEmpty()) throw new IllegalArgumentException("Select at least one traveler.");
        List<String> participants = travelers.size() == rows.size() && custom.isEmpty() ? Collections.emptyList() : travelers;
        var choice = new Trip.Choice(!included, selectedMethod == 0 ? null : Trip.Method.values()[selectedMethod - 1],
            trip.travelers().get(payerIndex), participants, custom);
        trip.shares(item, choice);
        return choice;
    }

    private void report(Trip.Summary summary) {
        text(page, "Report preview", 19, ink, true);
        var preview = text(card(page), trip.report(summary), 15, ink, false);
        preview.setTextIsSelectable(true);
    }

    private void copyReport(Button button, String report) {
        try {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Trip expense report", report));
            button.setText("Copied");
            icon(button, "copy", true);
            button.postDelayed(() -> button.setText("Copy report"), 1800);
            toast("Report copied");
        } catch (RuntimeException error) {
            toast("Could not copy this report.");
        }
    }

    private void flash(String label, String name) {
        var notice = button(page, label, name, false, () -> {});
        page.removeView(notice);
        root.addView(notice, 1);
        notice.setClickable(false);
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        icon(notice, name, true);
        notice.postDelayed(() -> {
            if (notice.getParent() instanceof LinearLayout container) container.removeView(notice);
        }, 1800);
    }

    private LinearLayout dialogFields() {
        var fields = column();
        fields.setPadding(dp(20), dp(4), dp(20), dp(12));
        fields.setFocusableInTouchMode(true);
        return fields;
    }

    private EditText input(String hint, String value, int type, int max) {
        var input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setInputType(type);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        input.setText(value);
        input.setMinHeight(dp(48));
        return input;
    }

    private Spinner spinner(LinearLayout body, String label, String[] values, int selected) {
        var spinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        var choices = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(choices);
        spinner.setSelection(selected);
        spinner.setContentDescription(label);
        body.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));
        return spinner;
    }

    private LinearLayout column() {
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card(LinearLayout host) {
        var panel = column();
        panel.setBackground(shape(surface));
        panel.setPadding(dp(12), dp(8), dp(12), dp(8));
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(6), 0, dp(6));
        host.addView(panel, params);
        return panel;
    }

    private GradientDrawable shape(int color) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(14));
        drawable.setStroke(dp(1), outline);
        return drawable;
    }

    private TextView text(LinearLayout host, String value, int size, int color, boolean strong) {
        var text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setPadding(0, dp(4), 0, dp(4));
        if (strong) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        host.addView(text);
        return text;
    }

    private Button action(LinearLayout host, String title, String image, boolean emphasized, Runnable run) {
        var button = button(host, title, image, emphasized, run);
        var params = (LinearLayout.LayoutParams) button.getLayoutParams();
        params.width = 0;
        params.weight = 1;
        button.setLayoutParams(params);
        return button;
    }

    private Button button(LinearLayout host, String title, String image, boolean emphasized, Runnable run) {
        var button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setStateListAnimator(null);
        button.setPadding(dp(9), dp(4), dp(9), dp(4));
        button.setTextColor(emphasized ? accent : ink);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(tint), shape(emphasized ? tint : surface), null));
        var params = new LinearLayout.LayoutParams(host.getOrientation() == LinearLayout.VERTICAL ? -1 : -2, -2);
        params.setMargins(dp(2), dp(4), dp(2), dp(4));
        host.addView(button, params);
        if (image != null) icon(button, image, false);
        button.setOnClickListener(view -> run.run());
        return button;
    }

    private void icon(Button button, String name, boolean animate) {
        boolean active = animate && android.animation.ValueAnimator.areAnimatorsEnabled();
        int id;
        switch (name) {
            case "date": id = R.drawable.trip_date; break;
            case "upi": id = R.drawable.trip_upi; break;
            case "card": id = R.drawable.trip_card; break;
            case "cash": id = R.drawable.trip_cash; break;
            case "edit": id = R.drawable.trip_edit; break;
            case "time": id = R.drawable.trip_time; break;
            case "people": id = R.drawable.trip_people; break;
            case "split": id = active ? R.drawable.split_branch_animated : R.drawable.split_branch; break;
            default: id = active ? R.drawable.trip_copy_animated : R.drawable.trip_copy; break;
        }
        var image = getDrawable(id).mutate();
        image.setTint(accent);
        image.setBounds(0, 0, dp(24), dp(24));
        button.setCompoundDrawablesRelative(image, null, null, null);
        button.setCompoundDrawablePadding(dp(6));
        if (active && image instanceof android.graphics.drawable.Animatable animation) button.post(animation::start);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    private interface Task<T> { T execute() throws Exception; }

    private <T> void run(Task<T> task, Consumer<T> done) {
        busy = true;
        worker.execute(() -> {
            try {
                T result = task.execute();
                runOnUiThread(() -> {
                    busy = false;
                    if (!isDestroyed()) done.accept(result);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    busy = false;
                    if (isDestroyed()) return;
                    new AlertDialog.Builder(this).setTitle("Could not update trips")
                        .setMessage(error instanceof java.io.IOException ? error.getMessage() : "Try again or check local storage.")
                        .setPositiveButton("Close", null).show();
                    if (ready) render(true);
                });
            }
        });
    }

    @Override protected void onDestroy() { worker.shutdown(); super.onDestroy(); }
}
