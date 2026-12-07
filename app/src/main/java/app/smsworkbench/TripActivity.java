package app.smsworkbench;
import app.smsworkbench.core.executors.AppExecutors;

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
import java.util.function.Consumer;

public final class TripActivity extends GateActivity {
    static final int PAGE_SIZE = 40;
    static final int RECEIPT_IMAGE = 408;
    private boolean inboxLoaded;
    DailyLedger catalog = DailyLedger.EMPTY;
    String attachingExpense;
    android.net.Uri pendingReceipt;
    enum Screen { TRIPS, CREATE, OVERVIEW, REVIEW, SPLIT, SETTLE, REPORT }

    private final AppExecutors.Scope executors = AppExecutors.newScope();
    private final AppExecutors.Lane worker = executors.serial();
    final Set<LocalDate> expanded = new HashSet<>();
    private Trip cachedTrip;
    private Trip.Scan cachedScan;
    private Trip.Summary cachedSummary;
    boolean showCategoryTotals;
    final Set<String> expenseDetails = new HashSet<>();
    final Map<LocalDate, Integer> limits = new HashMap<>();
    List<Trip> trips = Collections.emptyList();
    List<Ledger.Message> inbox = Collections.emptyList();
    Trip trip;
    Trip.Scan scan;
    Screen screen = Screen.TRIPS;
    Trip.Method filter;
    private boolean ready;
    boolean busy;
    private String draftName = "";
    private String draftTravelers = "";
    private int draftMode;
    private boolean draftFindSms = true;
    private EditText travelerNames;
    private Spinner defaultMode;
    private Switch findSms;
    final Map<String, Trip.Summary> directorySummaries = new HashMap<>();
    private String editingTripId;
    private LocalDate startDate, endDate;
    private EditText tripName;
    private TextView createError;
    private Button createButton;
    private LinearLayout root;
    private LinearLayout page;
    private ScrollView scroll;
    private WorkbenchStore store;
    int background, surface, ink, muted, accent, outline, tint;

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

    void loadTrip(Trip chosen, Screen destination) {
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

    void save(Trip next, Runnable done) {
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

    void render(boolean keepScroll) {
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
            iconAction(top,R.drawable.trip_edit,"Trip settings",false,()->PrivacyDialog.builder(this).setTitle(R.string.ui_title_trip_settings_90aee0)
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
            case TRIPS: TripListBinder.bind(this, page, ready, trips, directorySummaries); break;
            case CREATE: createForm(); break;
            case OVERVIEW: TripOverviewBinder.bind(this, page, trip, scan, summary); break;
            case REVIEW: TripReviewBinder.bind(this, page, trip, scan, catalog, summary, filter, showCategoryTotals, expanded, expenseDetails, limits, trips, inbox, PAGE_SIZE); break;
            case SPLIT: TripSplitBinder.bind(this, page, trip, catalog, summary); break;
            case SETTLE: TripSettleBinder.bind(this, page, trip, trips, inbox, summary); break;
            case REPORT: TripReportBinder.bindScreen(this, page, trip, summary, catalog); break;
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

    void move(Screen next) { screen = next; render(false); }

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

    void newTrip() {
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

    String dateButton(String prefix, LocalDate day) {
        return prefix + "\n" + day.format(DateTimeFormatter.ofPattern("dd MMM yy", Locale.ENGLISH));
    }

    void chooseDate(LocalDate date, Consumer<LocalDate> selected) {
        new DatePickerDialog(this, (view, year, month, day) -> selected.accept(LocalDate.of(year, month + 1, day)),
            date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth()).show();
    }

    void openManualExpense(Trip.ManualExpense existing) { manualExpense(existing); }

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
        var builder = PrivacyDialog.builder(this).setTitle(existing == null ? "Add expense" : "Edit expense")
            .setView(scrollForm(fields)).setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_save_1509f5, null);
        if (existing != null && trip.reconciliation().refundAmount(existing.id()) == 0) builder.setNeutralButton(R.string.ui_button_remove_c3812f, null);
        else if (existing == null) builder.setNeutralButton(R.string.ui_button_wait_before_buying_82986d, null);
        var dialog = builder.show();
        expandDialog(dialog);
        if (existing != null && dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
            PrivacyDialog.builder(this).setTitle(R.string.ui_title_remove_expense_f2bb7b)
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
            addToWaitListAsync(vendor.getText().toString(), paise, dialog);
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
                    PrivacyDialog.builder(this)
                        .setTitle(R.string.ui_title_pause_before_a_big_spend_3d740a)
                        .setMessage(Trip.money(paise) + " is above your " + Trip.money(pauseLimit) + " pause threshold.")
                        .setNegativeButton(R.string.ui_button_cancel_19766e, null)
                        .setNeutralButton(R.string.ui_button_wait_24h_88810d, (d, w) -> addToWaitListAsync(name, paise, dialog))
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

    String timeButton(LocalTime time) {
        String pattern = android.text.format.DateFormat.is24HourFormat(this) ? "HH:mm" : "h:mm a";
        return time.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()));
    }

    ScrollView scrollForm(LinearLayout fields) {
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

    void clickableRow(View row, String description, Runnable action) {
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

    void glyph(LinearLayout target, int resource) {
        var image = new ImageView(this);
        image.setImageResource(resource);
        image.setColorFilter(accent);
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var params = new LinearLayout.LayoutParams(dp(24), dp(24));
        if (target.getOrientation() == LinearLayout.HORIZONTAL) params.setMarginEnd(dp(8));
        target.addView(image, params);
    }

    ImageButton iconAction(LinearLayout host, int resource, String label, boolean primary, Runnable action) {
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

    private void confirmSelection() {
        if(busy) return;
        var next=trip;
        for(var entry:scan.entries()) {
            var choice=next.choice(entry);
            if(choice.method()==null) next=next.choose(entry,new Trip.Choice(choice.excluded(),entry.method(),choice.payer(),choice.participants(),choice.custom(),choice.percentage()));
        }
        save(next,()-> { move(Screen.OVERVIEW); toast("Expense selection saved"); });
    }

    void updateReconciliation(TripReconciliation reconciliation) {
        save(trip.reconciled(reconciliation), () -> render(true));
    }

    String dateTime(java.time.Instant time) {
        return DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm", Locale.ENGLISH).format(time.atZone(trip.zone()));
    }

    int methodIcon(Trip.Method method) {
        switch (method) {
            case DEBIT_CARD:
            case CARD: return R.drawable.trip_card;
            case UPI: return R.drawable.trip_upi;
            case CASH: return R.drawable.trip_cash;
            default: return R.drawable.trip_unknown;
        }
    }

    private void shareDefaults() { TripSplitBinder.shareDefaults(this, trip); }

    void receipt(Trip.Entry expense) { TripSplitBinder.receipt(this, trip, expense); }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request != RECEIPT_IMAGE || result != RESULT_OK || intent == null || intent.getData() == null) return;
        pendingReceipt = intent.getData();
        whenUnlocked(this::attachPendingReceipt);
    }

    private void attachPendingReceipt() { TripSplitBinder.attachPendingReceipt(this); }

    void editExpense(Trip.Entry item) { TripSplitBinder.editExpense(this, trip, scan, item); }

    private TripReportBinder reportBinder() {
        return new TripReportBinder(this,
            (selected, summary, journal, ready) -> run(() -> TripReportFiles.generate(this, selected, summary, journal.get()), ready),
            this::toast, button -> icon(button, "copy", true));
    }

    private void shareReport(Trip.Summary summary) {
        if (busy) return;
        reportBinder().shareReport(trip, summary, () -> catalog);
    }

    void openReportShare(Intent intent) { reportBinder().openReportShare(intent); }

    private void copyReport(Button button, String report) { reportBinder().copyReport(button, report); }

    void flash(String label, String name) {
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

    LinearLayout dialogFields() {
        var fields = column();
        fields.setPadding(dp(20), dp(4), dp(20), dp(12));
        fields.setFocusableInTouchMode(true);
        return fields;
    }

    EditText input(String hint, String value, int type, int max) {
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

    Spinner categoryPicker(LinearLayout body, Trip.Entry item) {
        text(body, "Expense category", 14, muted, true);
        String override = item == null ? null : trip.extras().categories().get(item.id());
        var labels = new ArrayList<String>();
        labels.add(item == null || item.isManual() ? "Auto from vendor" : "Auto · " + catalog.displayName(item.category()));
        var ids = catalog.categories();
        ids.forEach(id -> labels.add(catalog.displayName(id)));
        return spinner(body, "Expense category", labels.toArray(new String[0]), ids.indexOf(override) + 1);
    }

    String selectedCategory(Spinner picker) {
        int option = picker.getSelectedItemPosition();
        return option <= 0 ? null : catalog.categories().get(option - 1);
    }

    Spinner spinner(LinearLayout body, String label, String[] values, int selected) {
        var spinner = new OptionPicker(this, label, values, selected);
        body.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));
        return spinner;
    }

    void segmentPicker(LinearLayout host, Spinner picker, String[] labels) {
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

    void expandDialog(AlertDialog dialog) {
        var window=dialog.getWindow();
        if(window!=null) { window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(background)); window.setLayout(-1,-1); }
    }

    LinearLayout column() {
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout card(LinearLayout host) {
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

    GradientDrawable shape(int color) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(ThemeTokens.CARD_RADIUS));
        return drawable;
    }

    TextView text(LinearLayout host, String value, int size, int color, boolean strong) {
        var text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setPadding(0, dp(4), 0, dp(4));
        if (strong) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        host.addView(text);
        return text;
    }

    Button action(LinearLayout host, String title, String image, boolean emphasized, Runnable run) {
        var button = button(host, title, image, emphasized, run);
        var params = (LinearLayout.LayoutParams) button.getLayoutParams();
        params.width = 0;
        params.weight = 1;
        button.setLayoutParams(params);
        return button;
    }

    Button button(LinearLayout host, String title, String image, boolean emphasized, Runnable run) {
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

    private void addToWaitListAsync(String name, long paise, AlertDialog dialogToDismiss) {
        if (busy) return;
        run(() -> {
            WaitListStore.add(TripActivity.this, name, paise, System.currentTimeMillis());
            return null;
        }, unused -> {
            if (dialogToDismiss != null && dialogToDismiss.isShowing()) dialogToDismiss.dismiss();
            toast("Added to 24-Hour Wait List.");
        });
    }

    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    interface Task<T> { T execute() throws Exception; }

    <T> void run(Task<T> task, Consumer<T> done) {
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
                    PrivacyDialog.builder(this).setTitle(R.string.ui_title_could_not_update_trips_0bc38a)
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
