package app.smsworkbench;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.ClipData;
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
    private boolean inboxLoaded;
    private DailyLedger catalog = DailyLedger.EMPTY;
    private String attachingExpense;
    private android.net.Uri pendingReceipt;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH);
    private enum Screen { TRIPS, CREATE, OVERVIEW, REVIEW, SPLIT, SETTLE, REPORT }

    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<LocalDate> expanded = new HashSet<>();
    private Trip cachedTrip;
    private Trip.Scan cachedScan;
    private Trip.Summary cachedSummary;
    private boolean showCategoryTotals;
    private final Set<String> expenseDetails = new HashSet<>();
    private final Map<LocalDate, Integer> limits = new HashMap<>();
    private List<Trip> trips = Collections.emptyList();
    private List<Ledger.Message> inbox = Collections.emptyList();
    private Trip trip;
    private Trip.Scan scan;
    private Screen screen = Screen.TRIPS;
    private Trip.Method filter;
    private boolean ready, busy;
    private String draftName = "";
    private String draftTravelers = "";
    private int draftMode;
    private boolean draftFindSms = true;
    private EditText travelerNames;
    private Spinner defaultMode;
    private Switch findSms;
    private final Map<String, Trip.Summary> directorySummaries = new HashMap<>();
    private String editingTripId;
    private LocalDate startDate, endDate;
    private EditText tripName;
    private TextView createError;
    private Button createButton;
    private LinearLayout root;
    private LinearLayout page;
    private ScrollView scroll;
    private WorkbenchStore store;
    private int background, surface, ink, muted, accent, outline, tint;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        var theme = themeTokens();
        background = theme.background();
        surface = theme.surface();
        ink = theme.ink();
        muted = theme.muted();
        accent = theme.accent();
        outline = theme.border();
        tint = theme.tint();
        applyScreenshotPreference();
        store = new WorkbenchStore(this);
        attachingExpense = state == null ? null : state.getString("receipt");
        String active = state == null ? getIntent().getStringExtra("trip") : state.getString("trip");
        Screen restore = state == null ? active == null ? Screen.TRIPS : Screen.REVIEW : Screen.valueOf(state.getString("page", "TRIPS"));
        if (state != null && restore == Screen.CREATE) {
            draftName = state.getString("draftName", "");
            draftTravelers = state.getString("travelers", "");
            draftMode = state.getInt("defaultMode",0);
            draftFindSms = state.getBoolean("findSms",true);
            editingTripId = state.getString("editingTrip");
            startDate = LocalDate.ofEpochDay(state.getLong("tripStart"));
            endDate = LocalDate.ofEpochDay(state.getLong("tripEnd"));
        }
        render(false);
        run(() -> {
            ensureInbox();
            var directory = store.tripDirectory();
            for (var saved : directory) directorySummaries.put(saved.id(), saved.summarize(saved.scan(inbox).entries()));
            return directory;
        }, directory -> {
            trips = directory;
            ready = true;
            if (restore == Screen.CREATE) screen = Screen.CREATE;
            for (var candidate : trips) {
                if (candidate.id().equals(active) && restore != Screen.TRIPS) {
                    loadTrip(candidate, restore);
                    return;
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
        if (trip != null && screen != Screen.CREATE) state.putString("trip", trip.id());
        if (screen == Screen.CREATE) {
            state.putString("draftName", tripName.getText().toString());
            state.putString("travelers", travelerNames == null ? draftTravelers : travelerNames.getText().toString());
            state.putInt("defaultMode", defaultMode == null ? 0 : defaultMode.getSelectedItemPosition());
            state.putBoolean("findSms", findSms == null || findSms.isChecked());
            state.putString("editingTrip", editingTripId);
            state.putLong("tripStart", startDate.toEpochDay());
            state.putLong("tripEnd", endDate.toEpochDay());
        }
    }

    private record Initial(List<Trip> trips, List<Ledger.Message> inbox) {}

    private void ensureInbox() throws Exception {
        if (inboxLoaded) return;
        var data = store.readForTrip();
        catalog = data.daily();
        inbox = data.inbox().messages();
        inboxLoaded = true;
    }

    private void loadTrip(Trip chosen, Screen destination) {
        if (busy) return;
        run(() -> {
            ensureInbox();
            return chosen.scan(inbox);
        }, loaded -> {
            scan = loaded;
            trip = chosen;
            open(chosen);
            if (destination != Screen.OVERVIEW) move(destination);
            if (pendingReceipt != null) whenUnlocked(this::attachPendingReceipt);
        });
    }

    private List<Ledger.Message> readInbox(Archive.State state) throws Exception {
        if (!PhoneSmsConsent.canRead(this)) {
            return state.messages();
        }
        return Archive.merge(state.messages(), PhoneInbox.read(getContentResolver()), state.deleted());
    }

    private record SavedTrip(Initial data, Trip.Scan scan) {}

    private void save(Trip next, Runnable done) {
        if (busy) { toast("Please wait for the current change to finish."); return; }
        var previousTrip = trip;
        var previousScan = scan;
        run(() -> {
            ensureInbox();
            var discovered = inbox;
            var result = store.putTrip(next, discovered);
            List<Ledger.Message> review;
            try {
                review = store.tripHadCurrentSnapshot ? discovered : Archive.merge(result.inbox().messages(), discovered, result.inbox().deleted());
            } catch (java.io.IOException tooLarge) {
                review = Archive.excludeDeleted(discovered, result.inbox().deleted());
            }
            boolean reuse = previousScan != null && previousTrip != null && previousTrip.id().equals(next.id())
                && previousTrip.from().equals(next.from()) && previousTrip.through().equals(next.through())
                && previousTrip.zone().equals(next.zone()) && previousTrip.manual().equals(next.manual())
                && previousTrip.reconciliation().equals(next.reconciliation()) && discovered.equals(review);
            reuse = reuse && previousTrip.extras().findSms() == next.extras().findSms();
            return new SavedTrip(new Initial(result.trips(), review), reuse ? previousScan : next.scan(review));
        }, result -> {
            directorySummaries.put(next.id(), next.summarize(result.scan().entries()));
            trips = result.data().trips();
            inbox = result.data().inbox();
            trip = next;
            scan = result.scan();
            done.run();
        });
    }

    private void open(Trip chosen) {
        editingTripId = null;
        if (trip != chosen || scan == null) scan = chosen.scan(inbox);
        trip = chosen;
        screen = Screen.OVERVIEW;
        filter = null;
        showCategoryTotals = false;
        expanded.clear();
        expenseDetails.clear();
        limits.clear();
        for (var entry : scan.entries()) expanded.add(chosen.day(entry));
        render(false);
    }

    private void refresh() {
        if (busy) return;
        toast("Refreshing trip expenses…");
        Trip selected = trip;
        run(() -> {
            var data = store.readForTrip();
            catalog = data.daily();
            var found = readInbox(data.inbox());
            inboxLoaded = true;
            return new SavedTrip(new Initial(trips, found), selected.scan(found));
        }, refreshed -> {
            if (trip != selected) return;
            inbox = refreshed.data().inbox();
            scan = refreshed.scan();
            if (expanded.isEmpty() && !scan.entries().isEmpty()) expanded.add(trip.day(scan.entries().get(0)));
            render(true);
            toast(PhoneSmsConsent.canRead(this) ? "Trip expenses refreshed." : "Refreshed from saved messages.");
        });
    }

    private void render(boolean keepScroll) {
        int previousY = keepScroll && scroll != null ? scroll.getScrollY() : 0;
        root = column();
        root.setBackgroundColor(background);
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(surface);
        getWindow().getDecorView().setSystemUiVisibility(themeTokens().dark() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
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
        String title = screen == Screen.TRIPS ? "Trips" : screen == Screen.CREATE
            ? editingTripId == null ? "New trip" : "Edit trip dates" : trip.name();
        if (screen != Screen.TRIPS) iconAction(top, R.drawable.trip_back, "Back", false, this::onBackPressed);
        if (screen == Screen.REVIEW) title = "Review expenses";
        if (screen == Screen.SETTLE) title = "Settle up";
        if (screen == Screen.REPORT) title = "Trip report";
        var heading = text(top, title, 22, ink, true);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        if (screen == Screen.TRIPS) {
            iconAction(top, R.drawable.trip_add, "New trip", true, this::newTrip)
                .setEnabled(ready && trips.size() < Trip.MAX_TRIPS);
        } else if (screen == Screen.OVERVIEW) {
            iconAction(top,R.drawable.trip_edit,"Trip settings",false,()->new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_trip_settings_90aee0)
                .setItems(new String[]{"Edit dates","Refresh expenses","Default split",trip.extras().findSms()?"Stop matching SMS":"Enable SMS matching"},(d,which)-> {
                    if(which==0) editDates(); else if(which==1) refresh(); else if(which==2) shareDefaults();
                    else save(trip.withExtras(trip.extras().matching(!trip.extras().findSms())),()->render(false));
                }).setNegativeButton(R.string.ui_button_close_7d9eb7,null).show());
        } else if (screen == Screen.REVIEW) {
            iconAction(top, R.drawable.trip_add, "Add expense", true, () -> manualExpense(null));
        }
        boolean hasTrip = screen != Screen.TRIPS && screen != Screen.CREATE;
        if (hasTrip) text(header, trip.dateRange(), 14, muted, false);
        if (hasTrip && (cachedTrip != trip || cachedScan != scan)) {
            cachedSummary = trip.summarize(scan.entries());
            cachedTrip = trip;
            cachedScan = scan;
        }
        Trip.Summary summary = hasTrip ? cachedSummary : null;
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
            case CREATE: createForm(); break;
            case OVERVIEW: overview(summary); break;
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
            String back = screen == Screen.REPORT ? "Back to settle" : screen == Screen.SETTLE || screen == Screen.REVIEW ? "Back to overview"
                : screen == Screen.SPLIT || screen == Screen.CREATE && editingTripId != null ? "Back to expenses" : "Back to trips";
            iconAction(actions, R.drawable.trip_back, back, false, this::onBackPressed);
        }
        switch (screen) {
            case TRIPS:
                mainTabs(actions);
                break;
            case CREATE:
                createButton = action(actions, editingTripId == null ? "Create trip" : "Save dates", null, true, this::createTrip);
                createButton.setEnabled(!busy);
                break;
            case OVERVIEW:
                action(actions, "Review", null, false, () -> move(Screen.REVIEW));
                action(actions, "Add", null, false, () -> manualExpense(null));
                action(actions, "Settle", null, true, () -> move(Screen.SETTLE));
                break;
            case REVIEW:
                action(actions, "Confirm " + summary.included().size() + " expenses", null, true, this::confirmSelection).setEnabled(!busy);
                break;
            case SPLIT:
                action(actions, "Settle", "people", true, () -> move(Screen.SETTLE));
                break;
            case SETTLE:
                action(actions, "Preview report", "copy", true, () -> move(Screen.REPORT));
                break;
            case REPORT:
                var copy = action(actions, "Copy", "copy", false, () -> {});
                copy.setOnClickListener(view -> copyReport(copy, trip.report(summary, catalog)));
                action(actions, "Share report", "share", true, () -> shareReport(summary));
                break;
        }
        if (previousY > 0) scroll.post(() -> scroll.scrollTo(0, previousY));
    }

    private void move(Screen next) { screen = next; render(false); }

    @Override public void onBackPressed() {
        if (busy) return;
        switch (screen) {
            case REPORT: move(Screen.SETTLE); break;
            case SETTLE: move(Screen.OVERVIEW); break;
            case SPLIT: move(Screen.REVIEW); break;
            case CREATE:
                var previous = editingTrip();
                if (previous == null) move(Screen.TRIPS);
                else open(previous);
                break;
            case REVIEW: move(Screen.OVERVIEW); break;
            case OVERVIEW: move(Screen.TRIPS); break;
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
            text(empty, "No Trips Yet", 18, ink, true);
            text(empty, "Group SMS expenses around trip dates and split them fairly with travel companions.", 14, muted, false);
            button(empty, "Create a Trip", null, true, this::newTrip);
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
            clickableRow(row, saved.name() + ", open trip", () -> loadTrip(saved, Screen.OVERVIEW));
            var today = LocalDate.now(saved.zone());
            text(tile, today.isBefore(saved.from()) ? "Upcoming" : today.isAfter(saved.through()) ? "Past Trip" : "Active · Day " + (today.toEpochDay() - saved.from().toEpochDay() + 1), 12, accent, true);
            var totals = directorySummaries.get(saved.id());
            if (totals != null) {
                var totView = text(tile, Trip.money(totals.total()), 28, ink, true);
                totView.setFontFeatureSettings("tnum");
                var you = totals.balances().get(Trip.YOU);
                text(tile, "Total spend · Your share " + Trip.money(you.share()), 13, muted, false);
                var shortcuts = new LinearLayout(this);
                tile.addView(shortcuts);
                action(shortcuts, "Review", null, false, () -> loadTrip(saved, Screen.REVIEW));
                action(shortcuts, "Open", null, false, () -> loadTrip(saved, Screen.OVERVIEW));
                action(shortcuts, "Settle", null, true, () -> loadTrip(saved, Screen.SETTLE));
            }
        }
    }

    private void newTrip() {
        if (!ready || busy) return;
        editingTripId = null;
        startDate = endDate = LocalDate.now();
        draftName = "";
        draftTravelers = "";
        move(Screen.CREATE);
    }

    private void editDates() {
        if (busy) return;
        editingTripId = trip.id();
        draftName = trip.name();
        startDate = trip.from();
        endDate = trip.through();
        move(Screen.CREATE);
    }

    private Trip editingTrip() {
        if (editingTripId == null) return null;
        for (var candidate : trips) if (candidate.id().equals(editingTripId)) return candidate;
        return null;
    }

    private void createForm() {
        var fields = card(page);
        text(fields, "Trip name", 14, ink, true);
        tripName = input("e.g. Chennai weekend", draftName, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 64);
        tripName.setContentDescription("Trip name");
        tripName.setEnabled(editingTripId == null);
        fields.addView(tripName, new LinearLayout.LayoutParams(-1, dp(56)));
        tripName.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        tripName.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            hideTripKeyboard();
            return true;
        });
        var dates = card(page);
        text(dates, "Trip dates", 16, ink, true);
        var dateRow=new LinearLayout(this); dates.addView(dateRow);
        var from = action(dateRow, dateButton("Start", startDate), "date", false, () -> {});
        var through = action(dateRow, dateButton("End", endDate), "date", false, () -> {});
        from.setOnClickListener(view -> {
            if (busy) return;
            hideTripKeyboard();
            chooseDate(startDate, selected -> {
                startDate = selected;
                if (endDate.isBefore(selected)) endDate = selected;
                from.setText(dateButton("Start", startDate));
                through.setText(dateButton("End", endDate));
            });
        });
        through.setOnClickListener(view -> {
            if (busy) return;
            hideTripKeyboard();
            chooseDate(endDate, selected -> {
                endDate = selected;
                through.setText(dateButton("End", endDate));
            });
        });
        text(dates, "Both dates are included. Review detected expenses before settling.", 13, muted, false);
        if (editingTripId == null) {
            var people = card(page);
            text(people, "Travelers", 15, ink, true);
            text(people, "You are included. Add other names separated by commas.", 12, muted, false);
            travelerNames = input("e.g. Asha, Rahul", draftTravelers, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 1024);
            people.addView(travelerNames);
            text(people, "Default split", 14, ink, true);
            defaultMode = spinner(people, "Default split", new String[]{"Equal", "Weights", "Percent"}, draftMode);
            segmentPicker(people,defaultMode,new String[]{"Equal","Weights","Percent"});
            findSms = new Switch(this);
            findSms.setText(R.string.ui_text_find_expenses_from_sms_b05a6c);
            findSms.setTextColor(ink);
            findSms.setThumbTintList(android.content.res.ColorStateList.valueOf(accent));
            findSms.setChecked(draftFindSms);
            findSms.setMinHeight(dp(48));
            people.addView(findSms);
            text(people, "Matches trip dates. You can exclude or correct each expense.", 12, muted, false);
        }
        createError = text(page, "", 14, accent, true);
        createError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
    }

    private void createTrip() {
        if (busy) return;
        draftName = tripName.getText().toString();
        Trip draft;
        var existing = editingTrip();
        if (editingTripId != null && existing == null) {
            createError.setText(R.string.ui_text_this_trip_could_not_be_opened_8903ca);
            return;
        }
        try {
            draft = existing == null ? Trip.create(draftName, startDate, endDate, ZoneId.systemDefault())
                : existing.withDates(startDate, endDate);
            if (existing == null) {
                draftTravelers = travelerNames.getText().toString();
                for (String name : draftTravelers.split(",")) if (!name.trim().isEmpty()) draft = draft.addTraveler(name.trim());
                var mode = TripExtras.Mode.values()[defaultMode.getSelectedItemPosition()];
                var weights = new LinkedHashMap<String, Long>();
                for (int i = 0; i < draft.travelers().size(); i++) weights.put(draft.travelers().get(i),
                    mode == TripExtras.Mode.PERCENT ? 10000L / draft.travelers().size() + (i < 10000 % draft.travelers().size() ? 1 : 0) : 1L);
                draft = draft.withExtras(draft.extras().defaults(mode, weights));
                draft = draft.withExtras(draft.extras().matching(findSms.isChecked()));
            }
        } catch (IllegalArgumentException invalid) {
            createError.setText(endDate.isBefore(startDate) ? "End date must be on or after the start date." : invalid.getMessage());
            if (draftName.trim().isEmpty()) tripName.requestFocus();
            return;
        }
        hideTripKeyboard();
        createButton.setEnabled(false);
        tripName.setEnabled(false);
        createError.setText(existing == null ? "Creating trip…" : "Saving dates…");
        final Trip created = draft;
        save(created, () -> open(created));
    }

    private void hideTripKeyboard() {
        getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(
            getWindow().getDecorView().getWindowToken(), 0);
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
        text(fields,"Amount",14,muted,true);
        var amount = input("Amount in ₹", existing == null ? "" : priorRate != null ? priorRate.original().toPlainString()
            : CategorySplit.rupees(existing.amount()).toPlainString(),
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
        fields.addView(amount);
        var foreign = new CheckBox(this);
        foreign.setText(R.string.ui_text_foreign_currency_settle_in_inr_b213be);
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
        var conversion = text(fields,"",22,themeTokens().income(),true);
        Runnable showConversion = () -> {
            if (!foreign.isChecked()) { conversion.setText(""); return; }
            try {
                var value = new BigDecimal(amount.getText().toString()).multiply(new BigDecimal(rate.getText().toString()));
                conversion.setText("In rupees  " + NotificationFactory.money(value));
            } catch (NumberFormatException missing) { conversion.setText(R.string.ui_text_enter_amount_and_inr_rate_9f41f6); }
        };
        var conversionWatcher = new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) { showConversion.run(); }
            public void afterTextChanged(Editable e) {}
        };
        amount.addTextChangedListener(conversionWatcher); rate.addTextChangedListener(conversionWatcher);
        Runnable showCurrency = () -> {
            exchange.setVisibility(foreign.isChecked() ? View.VISIBLE : View.GONE);
            amount.setHint(foreign.isChecked() ? "Foreign amount" : "Amount in ₹");
            showConversion.run();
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
                status.setText(R.string.ui_text_choose_a_date_within_the_trip_e0ae1d);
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
        var category = categoryPicker(fields, existing == null ? null : existing.entry());
        text(fields,"Paid by",14,muted,true);
        var paidBy = spinner(fields,"Paid by",trip.travelers().toArray(new String[0]),existing == null ? 0 : trip.travelers().indexOf(trip.choice(existing.entry()).payer()));
        text(fields,"Split using trip defaults. You can change this expense’s shares after saving.",12,muted,false);
        if (existing != null && !trip.choice(existing.entry()).custom().isEmpty()) {
            text(fields, "Changing the amount resets this expense’s custom shares to equal.", 13, muted, false);
        }
        var builder = new AlertDialog.Builder(dialogContext()).setTitle(existing == null ? "Add expense" : "Edit expense")
            .setView(scrollForm(fields)).setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_save_1509f5, null);
        if (existing != null && trip.reconciliation().refundAmount(existing.id()) == 0) builder.setNeutralButton(R.string.ui_button_remove_c3812f, null);
        else if (existing == null) builder.setNeutralButton(R.string.ui_button_wait_before_buying_82986d, null);
        var dialog = builder.show();
        expandDialog(dialog);
        if (existing != null && dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
            new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_remove_expense_f2bb7b)
                .setMessage(existing.vendor() + " · " + Trip.money(existing.amount()))
                .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                .setPositiveButton(R.string.ui_button_remove_c3812f, (choice, which) -> save(trip.removeManual(existing.id()), () -> {
                    dialog.dismiss();
                    render(true);
                })).show());
        else if (existing == null && dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
            String raw = amount.getText().toString().trim();
            if (!raw.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) {
                status.setText(R.string.ui_text_enter_an_amount_before_adding_to_your_24_d54762);
                return;
            }
            long paise = CategorySplit.paise(new BigDecimal(raw));
            WaitListStore.add(this, vendor.getText().toString(), paise, System.currentTimeMillis());
            dialog.dismiss();
            toast("Added to 24-hour wait list.");
        });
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
                    status.setText(R.string.ui_text_choose_another_time_the_clock_skips_this_7ce07d);
                    return;
                }
                var instant = existing != null && LocalDateTime.ofInstant(existing.time(), trip.zone()).equals(timestamp[0])
                    ? existing.time() : timestamp[0].toInstant(offsets.get(0));
                var selected = Trip.Method.values()[method.getSelectedItemPosition()];
                String name = vendor.getText().toString();
                long pauseLimit = new NotificationPreferences(this).bigSpendPausePaise();
                Runnable commitSave = () -> {
                    var expense = existing == null ? Trip.ManualExpense.create(name, paise, instant, selected)
                        : new Trip.ManualExpense(existing.id(), name, paise, instant, selected);
                    var updated = trip.saveManual(expense);
                    var choice = updated.choice(expense.entry());
                    updated = updated.choose(expense.entry(),new Trip.Choice(choice.excluded(),choice.method(),trip.travelers().get(paidBy.getSelectedItemPosition()),choice.participants(),choice.custom(),choice.percentage()));
                    var extras = updated.extras().exchange(expense.id(), converted).category(expense.id(), selectedCategory(category));
                    save(updated.withExtras(extras), () -> {
                        dialog.dismiss();
                        filter = null;
                        expanded.add(trip.day(expense.entry()));
                        render(true);
                    });
                };
                if (existing == null && pauseLimit > 0 && paise >= pauseLimit) {
                    new AlertDialog.Builder(dialogContext())
                        .setTitle(R.string.ui_title_pause_before_a_big_spend_3d740a)
                        .setMessage(Trip.money(paise) + " is above your " + Trip.money(pauseLimit) + " pause threshold.")
                        .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                        .setNeutralButton(R.string.ui_button_wait_24h_88810d, (d, w) -> {
                            WaitListStore.add(this, name, paise, System.currentTimeMillis());
                            dialog.dismiss();
                            toast("Added to 24-hour wait list.");
                        })
                        .setPositiveButton(R.string.ui_button_save_anyway_7a12fd, (d, w) -> commitSave.run())
                        .show();
                    return;
                }
                commitSave.run();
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
            var label = text(tab, "Transactions".equals(name) ? "Activity" : name, 11, selected ? accent : muted, selected);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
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
        button.setColorFilter(primary ? ThemeTokens.accessible(0xFF21151E, accent, 4.5) : accent);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(outline), shape(primary ? accent : surface), null));
        var size = new LinearLayout.LayoutParams(dp(48), dp(48));
        size.setMargins(dp(3), dp(2), dp(3), dp(2));
        host.addView(button, size);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void overview(Trip.Summary summary) {
        var hero = card(page);
        text(hero, "Total spend", 14, muted, false);
        text(hero, Trip.money(summary.total()), 32, ink, true);
        text(hero, summary.included().size() + (summary.included().size()==1?" expense":" expenses") + " · Your share " + Trip.money(summary.balances().get(Trip.YOU).share()), 13, muted, false);
        var chart = card(page);
        text(chart, "Spend by day", 16, ink, true);
        var days = new TreeMap<LocalDate, BigInteger>();
        for (var entry : summary.included()) days.merge(trip.day(entry), BigInteger.valueOf(trip.netAmount(entry)), BigInteger::add);
        if (days.isEmpty()) text(chart, "No included expenses yet. Add an expense or review SMS matches.", 14, muted, false);
        else chart.addView(new TripSpendChart(this,days,themeTokens()),new LinearLayout.LayoutParams(-1,dp(135)));
        if(days.size()>7) text(chart,"Last 7 spending days",12,muted,false);
        var people = card(page);
        text(people, "Who paid", 16, ink, true);
        summary.balances().forEach((name, balance) -> text(people, name + "  ·  " + Trip.money(balance.paid()), 15, ink, false));
        long warnings = scan.entries().stream().filter(entry -> !entry.isManual() && !trip.choices().containsKey(entry.id())).count();
        if (warnings > 0) button(page, "⚠ " + warnings + (warnings==1?" expense":" expenses") + " to confirm", null, false, () -> move(Screen.REVIEW));
        button(page, "Split expenses and travelers", "split", false, () -> move(Screen.SPLIT));
        button(page, "Trip report", "copy", false, () -> move(Screen.REPORT));
    }

    private void confirmSelection() {
        if(busy) return;
        var next=trip;
        for(var entry:scan.entries()) {
            var choice=next.choice(entry);
            if(choice.method()==null) next=next.choose(entry,new Trip.Choice(choice.excluded(),entry.method(),choice.payer(),choice.participants(),choice.custom(),choice.percentage()));
        }
        save(next,()-> { move(Screen.OVERVIEW); toast("Expense selection saved"); });
    }

    private void requestUpi(Trip.Transfer transfer) {
        var prefs = getSharedPreferences("trip_requests", MODE_PRIVATE);
        var field = input("Your UPI ID", prefs.getString("vpa", ""), InputType.TYPE_CLASS_TEXT, 100);
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Request " + Trip.money(transfer.amount()) + " from " + transfer.from())
            .setMessage(R.string.ui_text_share_a_payment_link_confirm_the_repayme_91cc52)
            .setView(field).setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_share_request_b85933, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String vpa = field.getText().toString().trim();
            if (!vpa.matches("[a-zA-Z0-9._-]+@[a-zA-Z0-9.-]+")) { field.setError("Enter your UPI ID"); return; }
            prefs.edit().putString("vpa", vpa).apply();
            var uri = new android.net.Uri.Builder().scheme("upi").authority("pay").appendQueryParameter("pa", vpa)
                .appendQueryParameter("pn", "Trip settlement").appendQueryParameter("am", new BigDecimal(transfer.amount(), 2).toPlainString())
                .appendQueryParameter("cu", "INR").appendQueryParameter("tn", trip.name()).build();
            openReportShare(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
                transfer.from() + ", please pay " + Trip.money(transfer.amount()) + " for " + trip.name() + "\n" + uri));
            dialog.dismiss();
        });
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
        if (!summary.byCategory().isEmpty()) {
            var categories = card(page);
            button(categories, showCategoryTotals ? "Hide category totals" : "Spending by category", null, false, () -> {
                showCategoryTotals = !showCategoryTotals;
                render(true);
            });
            if (showCategoryTotals) {
                text(categories, "Included trip expenses · After refunds", 12, muted, false);
                summary.byCategory().forEach((name, amount) -> {
                    double share = summary.total().signum() > 0 ? amount.doubleValue() / summary.total().doubleValue() : 0;
                    String caption = catalog.displayName(name) + " · " + Trip.money(amount) + " · " + Math.round(share * 100) + "%";
                    var row = text(categories, caption, 14, ink, true);
                    clickableRow(row, caption + ", view expenses", () -> {
                        var items = summary.included().stream().filter(item -> trip.category(item).equals(name))
                            .map(item -> item.display() + " · " + Trip.money(trip.netAmount(item))).toArray(String[]::new);
                        new AlertDialog.Builder(dialogContext()).setTitle(catalog.displayName(name)).setItems(items, null)
                            .setPositiveButton(R.string.ui_button_close_7d9eb7, null).show();
                    });
                    categories.addView(new BreakdownBar(this, share, accent, tint),
                        new LinearLayout.LayoutParams(-1, dp(5)));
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
            method == Trip.Method.UPI ? "upi" : (method == Trip.Method.CARD || method == Trip.Method.DEBIT_CARD) ? "card" : method == Trip.Method.CASH ? "cash" : null, method == filter, () -> {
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
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(accent));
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
        String meta = trip.method(item).label + " · " + catalog.displayName(trip.category(item)) + (item.isManual() ? " · Manual" : "");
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
                new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_expense_details_409840).setView(scrollForm(fields)).setPositiveButton(R.string.ui_button_close_7d9eb7, null).show();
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
        button(details, "View spend location on map", null, false, () -> {
            for (var message : inbox) {
                if (message.fingerprint().equals(item.id())) { ExpenseLocation.openMap(this, message); return; }
            }
            ExpenseLocation.openMap(this, null);
        });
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
        new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_choose_an_alert_to_compare_2bd614)
            .setItems(labels, (dialog, index) -> compareAlerts(item, candidates.get(index)))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
    }

    private void compareAlerts(Trip.Entry item, Trip.Entry other) {
        var fields = dialogFields();
        text(fields, item.display() + " · " + trip.timestamp(item), 15, ink, true);
        text(fields, item.sms(), 14, muted, false);
        text(fields, other.display() + " · " + trip.timestamp(other), 15, ink, true);
        text(fields, other.sms(), 14, muted, false);
        new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_compare_alerts_b3b2dd).setView(scrollForm(fields))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setNeutralButton(R.string.ui_button_keep_both_38b99f, (dialog, which) -> updateReconciliation(trip.reconciliation().keep(item.id(), other.id())))
            .setPositiveButton(R.string.ui_button_link_as_one_670c66, (dialog, which) -> {
                var current = trip.choice(item);
                var secondary = trip.choice(other);
                var primary = current.equals(Trip.Choice.DEFAULT) && !secondary.equals(Trip.Choice.DEFAULT) ? other : item;
                var duplicate = primary == item ? other : item;
                new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_link_duplicate_alerts_a24264)
                    .setMessage("The expense will use the selections from " + primary.display() + " · " + trip.timestamp(primary)
                        + ". The other alert and its edits stay available if you undo the link.")
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_link_a6a32d, (confirm, ignored) -> {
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
        new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_select_refund_alert_6f93eb).setItems(labels, (dialog, index) -> {
            var sms = candidates.get(index);
            new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_confirm_refund_b26aa8).setMessage(sms.body)
                .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_link_a6a32d, (confirm, which) -> {
                    try { updateReconciliation(trip.reconciliation().refund(purchase, sms)); }
                    catch (IllegalArgumentException | ArithmeticException error) { toast(error.getMessage()); }
                }).show();
        }).setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
    }

    private void settle(Trip.Summary summary) {
        var balanceCard = card(page);
        var yours = summary.balances().get(Trip.YOU);
        text(balanceCard, yours.net().signum() >= 0 ? "You are owed" : "You owe", 14, muted, false);
        text(balanceCard, Trip.money(yours.net().abs()), 30, themeTokens().income(), true);
        text(balanceCard, "Balances update only when you confirm a repayment.", 12, muted, false);
        var transfers = card(page);
        text(transfers, "Who pays whom", 18, ink, true);
        if (summary.transfers().isEmpty()) text(transfers, "No outstanding transfers.", 14, muted, false);
        for (var item : summary.transfers()) {
            text(transfers, item.from() + " pays " + item.to() + " " + Trip.money(item.amount()), 15, ink, true);
            var transferActions = new LinearLayout(this);
            transfers.addView(transferActions);
            if (Trip.YOU.equals(item.to())) action(transferActions, "Request UPI", null, true, () -> requestUpi(item));
            action(transferActions, "Mark paid", null, false, () -> recordRepayment(item));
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
            button(tile, "Undo repayment", null, false, () -> new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_undo_repayment_91434c)
                .setMessage(R.string.ui_text_this_payment_will_be_removed_from_the_tr_cffea2)
                .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_undo_a8283a, (dialog, which) ->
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
                new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_confirm_repayment_sms_854074).setMessage(sms.body)
                    .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_confirm_eebdd2, (dialog, which) -> {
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle(item.from() + " pays " + item.to())
            .setView(scrollForm(fields)).setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_record_bfdd51, null).show();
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
            case DEBIT_CARD:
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
            button(page, item.display() + "  ·  " + Trip.money(item.amount()) + "\n" + catalog.displayName(trip.category(item)) + "  ·  Paid by " + trip.choice(item).payer(),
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_trip_share_defaults_74be17).setView(scrollForm(body))
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_save_1509f5, null).show();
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Receipt · " + expense.display()).setView(scrollForm(fields))
            .setNegativeButton(R.string.ui_button_close_7d9eb7, null).create();
        button(fields, receipt.image().length == 0 ? "Attach receipt photo" : "Replace photo", null, false, () -> {
            if (busy) return;
            dialog.dismiss();
            attachingExpense = expense.id();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), RECEIPT_IMAGE);
        });
        if (receipt.image().length != 0) button(fields, "Remove photo", null, false, () ->
            new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_remove_receipt_photo_f39e73)
                .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_remove_c3812f, (ask, which) ->
                    saveReceipt(expense, new TripExtras.Receipt(new byte[0], receipt.lines()), dialog)).show());
        BigInteger total = BigInteger.ZERO;
        for (int i = 0; i < receipt.lines().size(); i++) {
            var line = receipt.lines().get(i);
            total = total.add(BigInteger.valueOf(line.paise()));
            int index = i;
            button(fields, line.description() + " · " + Trip.money(line.paise()) + "\n" + (line.proRata()?"Tax / service · pro rata":line.participants().isEmpty()?"Assign travelers":android.text.TextUtils.join(", ",line.participants())), "edit", false,
                () -> editReceiptLine(expense, receipt, index, dialog));
        }
        text(fields, "Itemized " + Trip.money(total) + " · Purchase " + Trip.money(expense.amount()), 13, muted, true);
        try {
            var assigned = ReceiptSplits.shares(receipt.lines(),trip.travelers(),expense.amount());
            assigned.forEach((name,paise) -> text(fields,name + " · " + Trip.money(paise),14,ink,true));
        } catch (IllegalArgumentException | ArithmeticException incomplete) { text(fields,incomplete.getMessage(),12,muted,false); }
        button(fields,"Assign all equally",null,false,()-> {
            var lines = receipt.lines().stream().map(line -> new TripExtras.Line(line.description(),line.paise(),trip.travelers(),line.proRata()))
                .collect(java.util.stream.Collectors.toList());
            saveReceipt(expense,new TripExtras.Receipt(receipt.image(),lines),dialog);
        }).setEnabled(!receipt.lines().isEmpty());
        button(fields,"Save itemized split",null,true,()-> {
            try {
                var assigned=ReceiptSplits.shares(receipt.lines(),trip.travelers(),expense.amount());
                var before=trip.choice(expense);
                var choice=new Trip.Choice(before.excluded(),before.method(),before.payer(),new ArrayList<>(assigned.keySet()),assigned);
                save(trip.choose(expense,choice),()-> { dialog.dismiss(); render(true); toast("Itemized split saved"); });
            } catch (IllegalArgumentException | ArithmeticException invalid) { toast(invalid.getMessage()); }
        });
        button(fields, "Add item", null, false, () -> editReceiptLine(expense, receipt, -1, dialog))
            .setEnabled(receipt.lines().size() < 200);
        dialog.show();
        expandDialog(dialog);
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
        var proRata = new CheckBox(this);
        proRata.setText(R.string.ui_text_tax_or_service_distribute_pro_rata_f5c86f);
        proRata.setTextColor(ink); proRata.setChecked(line != null && line.proRata()); fields.addView(proRata);
        var participants = new LinkedHashMap<String, CheckBox>();
        text(fields,"Shared by",14,muted,true);
        for(String person:trip.travelers()) {
            var check=new CheckBox(this); check.setText(person); check.setTextColor(ink); check.setMinHeight(dp(48));
            check.setChecked(line != null && line.participants().contains(person)); fields.addView(check); participants.put(person,check);
        }
        var next = new ArrayList<>(receipt.lines());
        var builder = new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_receipt_item_c2dfc4).setView(fields).setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_1509f5, null);
        if (line != null) builder.setNeutralButton(R.string.ui_button_remove_c3812f, (dialog, which) -> {
            next.remove(index);
            saveReceipt(expense, new TripExtras.Receipt(receipt.image(), next), previous);
        });
        var dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String raw = amount.getText().toString().trim();
                if (!raw.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException("Enter a rupee amount.");
                var selected=participants.entrySet().stream().filter(e -> e.getValue().isChecked()).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toList());
                var item = new TripExtras.Line(name.getText().toString(), CategorySplit.paise(new BigDecimal(raw)), selected, proRata.isChecked());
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
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_add_traveler_a7d892).setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_add_9fd728, null).show();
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

    private record Allocation(CheckBox included, EditText amount, EditText percent) {}

    private void editExpense(Trip.Entry item) {
        var choice = trip.choice(item);
        var body = dialogFields();
        text(body, Trip.money(item.amount()) + "  ·  " + trip.timestamp(item), 14, muted, true);
        if (scan.possibleDuplicates().contains(item.id())) {
            text(body, "Possible duplicate. Compare with the other alerts in this trip before including it.", 14, accent, false);
        }
        var includeExpense = new CheckBox(this);
        includeExpense.setText(R.string.ui_text_include_in_trip_8c73c4);
        includeExpense.setChecked(!choice.excluded());
        includeExpense.setMinHeight(dp(48));
        body.addView(includeExpense);
        text(body, "Payment method", 14, muted, true);
        String[] methods = new String[Trip.Method.values().length + 1];
        methods[0] = (item.isManual() ? "Entered · " : "Detected · ") + item.method().label;
        for (var value : Trip.Method.values()) methods[value.ordinal() + 1] = value.label;
        var method = spinner(body, "Payment method", methods, choice.method() == null ? 0 : choice.method().ordinal() + 1);
        var category = categoryPicker(body, item);
        text(body, "Paid by", 14, muted, true);
        var payer = spinner(body, "Paid by", trip.travelers().toArray(new String[0]), trip.travelers().indexOf(choice.payer()));
        segmentPicker(body,payer,trip.travelers().toArray(new String[0]));
        var mode = spinner(body, "Share method", new String[]{"Trip defaults", "Equal for selected travelers", "Custom amounts", "Percentages"},
            choice.custom().isEmpty() ? trip.extras().equal().contains(item.id()) ? 1 : 0 : choice.percentage() ? 3 : 2);
        segmentPicker(body,mode,new String[]{"Defaults","Equal","Amount","Percent"});
        var status = text(body, "", 14, accent, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        var rows = new LinkedHashMap<String, Allocation>();
        var allocations = trip.shares(item, choice);
        for (String name : trip.travelers()) {
            var line = new LinearLayout(this);
            body.addView(line);
            var selected = new CheckBox(this);
            selected.setMinHeight(dp(48));
            selected.setTextColor(ink);
            selected.setButtonTintList(android.content.res.ColorStateList.valueOf(accent));
            selected.setText(name);
            selected.setChecked(allocations.containsKey(name));
            line.addView(selected, new LinearLayout.LayoutParams(0, -2, 1));
            Long initial = allocations.get(name);
            var amount = input("Amount in ₹", initial == null ? "" : CategorySplit.rupees(initial).toPlainString(),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 20);
            amount.setContentDescription("Share amount for " + name);
            line.addView(amount, new LinearLayout.LayoutParams(dp(118), -2));
            var percent = input("Share %", choice.percentage() && choice.custom().containsKey(name)
                ? BigDecimal.valueOf(choice.custom().get(name), 2).stripTrailingZeros().toPlainString() : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 6);
            percent.setContentDescription("Percentage for " + name);
            line.addView(percent, new LinearLayout.LayoutParams(dp(118), -2));
            rows.put(name, new Allocation(selected, amount, percent));
        }
        var scroller = new ScrollView(this);
        scroller.addView(body);
        var dialog = new AlertDialog.Builder(dialogContext()).setTitle(item.display()).setView(scroller)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_save_split_3c2a6a, null).show();
        expandDialog(dialog);
        button(body,"Itemize receipt",null,false,()-> { dialog.dismiss(); receipt(item); });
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
                var draft = allocationChoice(includeExpense.isChecked(), method, payer, mode, rows, item);
                save.setEnabled(true);
                status.setText(mode.getSelectedItemPosition() == 3 ? "100% allocated" : custom ? "Custom shares fully allocated" : trip.shares(item, draft).size() + " travelers sharing");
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
                var draft = allocationChoice(includeExpense.isChecked(), method, payer, mode, rows, item);
                var extras = trip.extras().equal(item.id(), mode.getSelectedItemPosition() == 1)
                    .category(item.id(), selectedCategory(category));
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
            if (mode.getSelectedItemPosition() == 3) {
                String value = entry.getValue().percent().getText().toString().trim();
                if (!value.matches("[0-9]{1,3}(?:[.][0-9]{1,2})?"))
                    throw new IllegalArgumentException("Enter a percentage for each selected traveler.");
                custom.put(entry.getKey(), new BigDecimal(value).movePointRight(2).longValueExact());
            } else if (mode.getSelectedItemPosition() == 2) {
                String text = entry.getValue().amount().getText().toString().trim();
                if (!text.matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException("Enter an amount for each selected traveler.");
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

    private void report(Trip.Summary summary) {
        var hero = card(page);
        text(hero, trip.name(), 20, ink, true);
        text(hero, trip.dateRange() + " · " + trip.travelers().size() + " travelers", 12, muted, false);
        text(hero, Trip.money(summary.total()), 30, ink, true);
        text(hero, "Total · Your share " + Trip.money(summary.balances().get(Trip.YOU).share()), 13, muted, false);
        var table = card(page);
        text(table, "Name       Paid       Share       Balance", 12, muted, true);
        for (var entry : summary.balances().entrySet()) {
            text(table, entry.getKey(), 15, ink, true);
            var balance = entry.getValue();
            text(table, Trip.money(balance.paid()) + "  ·  " + Trip.money(balance.share()) + "  ·  " + Trip.money(balance.net()), 13, muted, false);
        }
        var unequal = summary.included().stream().filter(item -> trip.shares(item, trip.choice(item)).size() != trip.travelers().size()
            || !trip.choice(item).custom().isEmpty()).collect(java.util.stream.Collectors.toList());
        if (!unequal.isEmpty()) {
            var warning = card(page);
            text(warning, "Unequal splits", 15, 0xFFE6C866, true);
            for (var item : unequal) text(warning, item.display() + " · shared by " + trip.shares(item, trip.choice(item)).size() + " of " + trip.travelers().size(), 13, muted, false);
        }
        text(page, "Generated from your SMS and manual entries", 12, muted, false);
        button(page, "Share on WhatsApp", null, false, () -> {
            var send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, trip.report(summary, catalog)).setPackage("com.whatsapp");
            try { startActivity(send); } catch (android.content.ActivityNotFoundException missing) { toast("WhatsApp is not installed."); }
        });
    }

    private TripReportBinder reportBinder() {
        return new TripReportBinder(this,
            (selected, summary, journal, ready) -> run(() -> TripReportFiles.generate(this, selected, summary, journal.get()), ready),
            this::toast, button -> icon(button, "copy", true));
    }

    private void shareReport(Trip.Summary summary) {
        if (busy) return;
        reportBinder().shareReport(trip, summary, () -> catalog);
    }

    private void openReportShare(Intent intent) { reportBinder().openReportShare(intent); }

    private void copyReport(Button button, String report) { reportBinder().copyReport(button, report); }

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
        input.setTextColor(ink);
        input.setHintTextColor(muted);
        input.setTextSize(15);
        input.setBackground(shape(ThemeTokens.blend(surface,ink,.07)));
        input.setPadding(dp(12),dp(8),dp(12),dp(8));
        input.setMinHeight(dp(48));
        return input;
    }

    private Spinner categoryPicker(LinearLayout body, Trip.Entry item) {
        text(body, "Expense category", 14, muted, true);
        String override = item == null ? null : trip.extras().categories().get(item.id());
        var labels = new ArrayList<String>();
        labels.add(item == null || item.isManual() ? "Auto from vendor" : "Auto · " + catalog.displayName(item.category()));
        var ids = catalog.categories();
        ids.forEach(id -> labels.add(catalog.displayName(id)));
        return spinner(body, "Expense category", labels.toArray(new String[0]), ids.indexOf(override) + 1);
    }

    private String selectedCategory(Spinner picker) {
        int option = picker.getSelectedItemPosition();
        return option <= 0 ? null : catalog.categories().get(option - 1);
    }

    private Spinner spinner(LinearLayout body, String label, String[] values, int selected) {
        var spinner = new OptionPicker(this, label, values, selected);
        body.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));
        return spinner;
    }

    private void segmentPicker(LinearLayout host, Spinner picker, String[] labels) {
        picker.setVisibility(View.GONE);
        var scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false); host.addView(scroll);
        var row = new LinearLayout(this); scroll.addView(row);
        var buttons = new ArrayList<Button>();
        for (int i=0;i<labels.length;i++) {
            final int index=i;
            buttons.add(button(row,labels[i],null,i==picker.getSelectedItemPosition(),()-> {
                picker.setSelection(index);
                for(int j=0;j<buttons.size();j++) {
                    var button=buttons.get(j); boolean active=j==index;
                    button.setBackground(shape(active?accent:tint));
                    button.setTextColor(active?ThemeTokens.accessible(0xFF21151E,accent,4.5):ink);
                    button.setSelected(active);
                }
            }));
        }
    }

    private void expandDialog(AlertDialog dialog) {
        var window=dialog.getWindow();
        if(window!=null) { window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(background)); window.setLayout(-1,-1); }
    }

    private LinearLayout column() {
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card(LinearLayout host) {
        var panel = column();
        var bg = shape(surface);
        bg.setStroke(dp(1), outline);
        panel.setBackground(bg);
        panel.setPadding(dp(16), dp(12), dp(16), dp(12));
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(6), 0, dp(6));
        host.addView(panel, params);
        return panel;
    }

    private GradientDrawable shape(int color) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(ThemeTokens.CARD_RADIUS));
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
        button.setTextColor(emphasized ? ThemeTokens.accessible(0xFF21151E, accent, 4.5) : ink);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(tint), shape(emphasized ? accent : ThemeTokens.blend(surface, ink, .07)), null));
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
            case "share": id = R.drawable.trip_share; break;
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
                    new AlertDialog.Builder(dialogContext()).setTitle(R.string.ui_title_could_not_update_trips_0bc38a)
                        .setMessage(error instanceof java.io.IOException ? error.getMessage() : "Try again or check local storage.")
                        .setPositiveButton(R.string.ui_button_close_7d9eb7, null).show();
                    if (screen == Screen.CREATE && createButton != null) {
                        createButton.setEnabled(true);
                        tripName.setEnabled(editingTripId == null);
                        createError.setText(editingTripId == null ? "The trip could not be saved. Try again." : "The dates could not be saved. Try again.");
                    } else if (ready) render(true);
                });
            }
        });
    }

    @Override protected void onDestroy() { worker.shutdown(); super.onDestroy(); }
}
