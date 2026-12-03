package app.smsworkbench;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Alert center and unified preferences, backed by the same settings used at delivery. */
public final class AlertsActivity extends GateActivity {
    static final String SETTINGS = "settings";
    private ThemeTokens colors;
    private NotificationPreferences preferences;
    private LinearLayout page;
    private boolean settings;
    private String filter = "All", pendingType;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        applyScreenshotPreference();
        colors = themeTokens();
        preferences = new NotificationPreferences(this);
        settings = state == null ? getIntent().getBooleanExtra(SETTINGS, false) : state.getBoolean(SETTINGS);
        if (state != null) { filter = state.getString("filter", "All"); pendingType = state.getString("pending"); }
        render();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(SETTINGS, settings); state.putString("filter", filter); state.putString("pending", pendingType);
    }
    @Override protected void onResume() { super.onResume(); if (page != null) render(); }
    private void render() {
        var root = column();
        root.setBackgroundColor(colors.background());
        root.setPadding(dp(18), 0, dp(18), 0);
        getWindow().setStatusBarColor(colors.background()); getWindow().setNavigationBarColor(colors.background());
        getWindow().getDecorView().setSystemUiVisibility(colors.dark() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(bars.left + dp(18), bars.top, bars.right + dp(18), bars.bottom); return insets;
        });
        setContentView(root);
        var header = row(root);
        button(header, "‹", false, this::onBackPressed).setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        var title = text(header, settings ? "Notifications" : "Alerts", 24, colors.ink(), true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (settings) button(header, "Alerts", false, () -> { settings = false; render(); });
        else button(header, "⚙", false, () -> { settings = true; render(); });
        var scroll = new ScrollView(this); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        page = column(); page.setPadding(0, dp(8), 0, dp(24)); scroll.addView(page);
        if (settings) settings(); else history();
    }
    private void history() {
        button(page, "Mark All Read", false, () -> { AlertHistory.mark(this, null); render(); });
        var scroll = new HorizontalScrollView(this); scroll.setHorizontalScrollBarEnabled(false); page.addView(scroll);
        var chips = new LinearLayout(this); scroll.addView(chips);
        for (String value : new String[]{"All", "Money", "OTP", "Smart", "Trips"}) button(chips, value, filter.equals(value), () -> { filter = value; render(); });
        var entries = AlertHistory.read(this);
        String day = ""; int count = 0;
        for (var entry : entries) {
            if (!filter.equals("All") && !filter.equals(entry.type())) continue;
            count++;
            var date = Instant.ofEpochMilli(entry.time()).atZone(ZoneId.systemDefault()).toLocalDate();
            String label = date.equals(LocalDate.now()) ? "Today" : date.equals(LocalDate.now().minusDays(1)) ? "Yesterday" : date.format(DateTimeFormatter.ofPattern("d MMM"));
            if (!label.equals(day)) { text(page, label, 12, colors.muted(), false); day = label; }
            var card = card(page);
            text(card, (entry.read() ? "" : "●  ") + entry.title(), 16, entry.read() ? colors.ink() : colors.accent(), true);
            boolean expiredOtp = "OTP".equals(entry.type()) && "OTP received".equals(entry.title())
                && System.currentTimeMillis() - entry.time() >= 60_000;
            text(card, expiredOtp ? "Copy action expired · Request a new code from the sender" : entry.detail(),
                13, colors.muted(), false);
            card.setMinimumHeight(dp(64)); card.setFocusable(true);
            card.setOnClickListener(v -> whenUnlocked(() -> {
                AlertHistory.mark(this, entry.id());
                if ("Trips".equals(entry.type())) startActivity(new Intent(this, TripActivity.class).putExtra("trip",entry.target().replace("trip:","")));
                else if (!entry.target().isEmpty()) startActivity(new Intent(this, MainActivity.class).setAction(FinanceAlerts.OPEN_SPENDING)
                    .setData(android.net.Uri.parse("workbench://notice/details/" + entry.target())));
                else if (!"OTP".equals(entry.type())) startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.TAB_EXTRA, "Insights"));
                else Toast.makeText(this, "Verification codes are available only in the live notification.", Toast.LENGTH_SHORT).show();
                render();
            }));
        }
        if (count == 0) { var card = card(page); text(card, "No Alerts Yet", 20, colors.ink(), true); text(card, "New enabled alerts will appear here. You can manage delivery in Notifications.", 14, colors.muted(), false); }
        text(page, "Alerts are kept for 30 days on this phone. Verification codes are never saved here.", 12, colors.muted(), false);
    }
    private void settings() {
        var status = card(page);
        boolean allowed = FinanceAlerts.appNotificationsEnabled(this);
        text(status, allowed ? "✓  Notifications Allowed" : "Notifications Are Off", 16, colors.ink(), true);
        button(status, allowed ? "Android Notification Settings" : "Allow Notifications", false, () -> startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())));
        text(page, "Alert Types", 13, colors.muted(), true);
        var types = card(page);
        if (BuildConfig.PHONE_SMS) toggle(types, "Transactions", "Every recognized bank or card SMS", FinanceAlerts.optedIn(this, false), enabled -> enable("Money", enabled));
        if (!BuildConfig.FINANCE_ONLY && BuildConfig.PHONE_SMS) toggle(types, "OTP", "Unlock to copy a verification code", FinanceAlerts.optedIn(this, true), enabled -> enable("OTP", enabled));
        if (!BuildConfig.FINANCE_ONLY && BuildConfig.PHONE_SMS) toggle(types,
            "Show OTP when unlocked", "Codes are always hidden on the lock screen", preferences.feature("otp_visible", true),
            value -> preferences.featureSet("otp_visible", value));
        toggle(types, "Smart alerts", "Budget and unusual debit alerts", preferences.enabled("Smart"), enabled -> enable("Smart", enabled));
        if (preferences.enabled("Smart")) {
            button(types, "Low-balance threshold · " + (preferences.lowBalancePaise() == 0 ? "Not set" : Trip.money(preferences.lowBalancePaise())), false, () -> {
                var amount = new EditText(this);
                amount.setSingleLine();
                amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
                amount.setText(java.math.BigDecimal.valueOf(preferences.lowBalancePaise(), 2).toPlainString());
                var dialog = new AlertDialog.Builder(dialogContext()).setTitle("Low Bank Balance (₹)")
                    .setMessage("Alert when the combined SMS-estimated bank balance falls below this amount. Zero turns it off.")
                    .setView(amount).setNegativeButton("Cancel", null).setPositiveButton("Save", null).show();
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                    try {
                        long value = new java.math.BigDecimal(amount.getText().toString()).movePointRight(2).longValueExact();
                        if (value < 0) throw new IllegalArgumentException();
                        preferences.lowBalancePaise(value);
                        dialog.dismiss(); render(); SmartAlerts.refresh(this);
                    } catch (RuntimeException invalid) { amount.setError("Enter a nonnegative amount with up to two decimal places"); }
                });
            });
            toggle(types,"Bill and EMI shortfalls","When the estimated balance is below the upcoming payment",preferences.feature("shortfall",true),v -> preferences.featureSet("shortfall",v));
            toggle(types,"Category budgets","Monthly budget usage based on SMS detected",preferences.feature("budget",true),v -> preferences.featureSet("budget",v));
            toggle(types,"Unusual debits","Compares with recent purchases",preferences.feature("unusual",true),v -> preferences.featureSet("unusual",v));
        }
        toggle(types, "Trips", "Prompts for expenses within active trip dates", preferences.enabled("Trips"), enabled -> enable("Trips", enabled));
        toggle(types, "Weekly recap", "Sunday from 9 am · Android may delay delivery", preferences.enabled("Weekly"), enabled -> enable("Weekly", enabled));
        text(page, "Lock Screen", 13, colors.muted(), true);
        var privacy = row(card(page));
        for (var mode : new String[][]{{"Show", "show"}, {"Hide Amounts", "amounts"}, {"Hide All", "all"}}) {
            var choice = button(privacy, mode[0], preferences.privacy().equals(mode[1]), () -> {
                preferences.privacy(mode[1]); FinanceAlerts.refreshPrivacy(this); render();
            }); choice.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        }
        text(page, "OTP codes stay private in every mode. Android may apply stricter lock-screen settings.", 12, colors.muted(), false);
        var quiet = card(page);
        toggle(quiet, "Quiet Hours", time(preferences.start()) + " to " + time(preferences.end()), preferences.enabled("quiet"), value -> { preferences.enabled("quiet", value); render(); });
        button(quiet, "Change Quiet Hours", false, this::quietHours);
        button(page, "Send Test Notification", true, () -> {
            FinanceAlerts.createChannel(this, false);
            if (!FinanceAlerts.appNotificationsEnabled(this)) { Toast.makeText(this, "Allow notifications in Android settings first.", Toast.LENGTH_LONG).show(); return; }
            var intent = PendingIntent.getActivity(this, 906, new Intent(this, AlertsActivity.class), PendingIntent.FLAG_IMMUTABLE);
            var notice = new Notification.Builder(this, FinanceAlerts.FINANCE_CHANNEL).setSmallIcon(R.drawable.nav_spending)
                .setContentTitle("SMS Workbench · Test notification").setContentText("Your notification system is ready.").setContentIntent(intent).setAutoCancel(true);
            NotificationFactory.privacy(this, notice, "Test notification", false);
            getSystemService(NotificationManager.class).notify("test", 906, notice.build());
        });
    }
    private void enable(String type, boolean enabled) {
        if (!enabled) {
            if ("Money".equals(type) || "OTP".equals(type)) FinanceAlerts.setOptIn(this, "OTP".equals(type), false);
            else {
                preferences.enabled(type, false);
                var manager=getSystemService(NotificationManager.class);
                for(var notice:manager.getActiveNotifications()) if(("smart:"+("Weekly".equals(type)?"Smart":type)).equals(notice.getTag())) manager.cancel(notice.getTag(),notice.getId());
            }
            SmartAlertJob.schedule(this);
            render(); return;
        }
        pendingType = type;
        if ("Money".equals(type) || "OTP".equals(type)) {
            new AlertDialog.Builder(dialogContext()).setTitle("Enable " + type + " alerts?")
                .setMessage("Recognize supported incoming SMS on this phone. Analysis stays on this device.")
                .setNegativeButton("Cancel", (d,w) -> { pendingType = null; render(); }).setPositiveButton("Continue", (d,w) -> permissions()).show();
        } else permissions();
    }
    private void permissions() {
        var missing = new ArrayList<String>();
        if (("Money".equals(pendingType) || "OTP".equals(pendingType)) && !FinanceAlerts.canReceive(this)) missing.add(Manifest.permission.RECEIVE_SMS);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!missing.isEmpty()) { requestPermissions(missing.toArray(new String[0]), 90); return; }
        if ("Money".equals(pendingType) || "OTP".equals(pendingType)) {
            boolean otp = "OTP".equals(pendingType); FinanceAlerts.createChannel(this, otp); FinanceAlerts.setOptIn(this, otp, true);
        } else if (pendingType != null) preferences.enabled(pendingType, true);
        pendingType = null; render();
        SmartAlerts.refresh(this);
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != 90) return;
        if (grants.length > 0 && java.util.Arrays.stream(grants).allMatch(g -> g == PackageManager.PERMISSION_GRANTED)) permissions();
        else { pendingType = null; render(); Toast.makeText(this, "Permission is needed to deliver these alerts.", Toast.LENGTH_LONG).show(); }
    }
    private void quietHours() {
        new TimePickerDialog(this, (v,h,m) -> {
            int start = h * 60 + m;
            new TimePickerDialog(this, (endView,eh,em) -> {
                preferences.prefs.edit().putInt("quiet_start", start).putInt("quiet_end", eh * 60 + em).putBoolean("quiet", true).apply(); render();
            }, preferences.end()/60, preferences.end()%60, true).show();
        }, preferences.start()/60, preferences.start()%60, true).show();
    }
    private String time(int minutes) { return String.format(Locale.ROOT, "%02d:%02d", minutes/60, minutes%60); }
    private void toggle(LinearLayout host, String title, String detail, boolean checked, java.util.function.Consumer<Boolean> action) {
        var row = row(host); var labels = column(); row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        text(labels, title, 16, colors.ink(), false); text(labels, detail, 12, colors.muted(), false);
        var toggle = new Switch(this); toggle.setContentDescription(title); toggle.setChecked(checked); toggle.setMinHeight(dp(52));
        toggle.setThumbTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{colors.accent(), colors.muted()}));
        row.addView(toggle); toggle.setOnCheckedChangeListener((v,on) -> action.accept(on));
    }
    private LinearLayout column() { var result = new LinearLayout(this); result.setOrientation(LinearLayout.VERTICAL); return result; }
    private LinearLayout row(LinearLayout host) { var result = new LinearLayout(this); result.setGravity(Gravity.CENTER_VERTICAL); host.addView(result, new LinearLayout.LayoutParams(-1,-2)); return result; }
    private LinearLayout card(LinearLayout host) { var result = column(); result.setPadding(dp(16),dp(12),dp(16),dp(12)); var d = shape(colors.surface(), ThemeTokens.CARD_RADIUS); d.setStroke(dp(1), colors.border()); result.setBackground(d); var lp = new LinearLayout.LayoutParams(-1,-2); lp.setMargins(0,dp(6),0,dp(6)); host.addView(result,lp); return result; }
    private GradientDrawable shape(int color, int radiusDp) { var shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(radiusDp)); return shape; }
    private TextView text(LinearLayout host, String value, int size, int color, boolean bold) { var label = new TextView(this); label.setText(value); label.setTextColor(color); label.setTextSize(size); label.setPadding(0,dp(5),0,dp(5)); if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD); host.addView(label); return label; }
    private Button button(LinearLayout host, String label, boolean primary, Runnable action) { var button = new Button(this); button.setText(label); button.setAllCaps(false); button.setTextSize(14); button.setMinHeight(dp(ThemeTokens.TOUCH)); button.setMinimumHeight(dp(ThemeTokens.TOUCH)); button.setPadding(dp(14),dp(6),dp(14),dp(6)); button.setStateListAnimator(null); if (primary) button.setTypeface(Typeface.DEFAULT, Typeface.BOLD); button.setTextColor(primary ? colors.textOnAccent() : colors.ink()); button.setBackground(shape(primary ? colors.accentSurface() : colors.chip(), ThemeTokens.CHIP_RADIUS)); var lp = new LinearLayout.LayoutParams(host.getOrientation() == LinearLayout.VERTICAL ? -1 : -2,-2); lp.setMargins(dp(3),dp(4),dp(3),dp(4)); host.addView(button,lp); button.setOnClickListener(v -> action.run()); return button; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    @Override public void onBackPressed() { if (settings && !getIntent().getBooleanExtra(SETTINGS,false)) { settings=false; render(); } else super.onBackPressed(); }
}
