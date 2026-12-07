package app.smsworkbench;

import android.Manifest;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

/** Coordinates Appearance customization, Workbench settings, widget pinning, and alert permissions UI. */
final class SettingsDialogCoordinator {
    private SettingsDialogCoordinator() {}

    static void updateAppearance(MainActivity host, Runnable change) {
        change.run();
        host.renderedDestination = null;
        host.recreate();
    }

    static void appearanceScreen(MainActivity host) {
        var prefs = host.appearance();
        var preview = host.card(host.content, host.SURFACE);
        host.text(preview, "Dashboard Preview", 14, host.MUTED, true);
        var previewBal = host.text(preview, host.balanceHiddenPreview ? "₹ ••••••" : "₹72,324.11", 28, host.INK, true);
        previewBal.setFontFeatureSettings("tnum");
        var example = new LinearLayout(host);
        preview.addView(example);
        host.splitControl(example, host.balanceHiddenPreview ? "Show Balance" : "Hide Balance", false,
            () -> { host.balanceHiddenPreview = !host.balanceHiddenPreview; host.render(); });
        host.splitControl(example, host.previewWeekly ? "7 Days" : "30 Days", false,
            () -> { host.previewWeekly = !host.previewWeekly; host.render(); });
        var track = new View(host);
        track.setBackground(host.shape(host.theme.accentSurface(), 5));
        preview.addView(track, new LinearLayout.LayoutParams(host.dp(host.previewWeekly ? 112 : 196), host.dp(5)));

        var display = host.card(host.content, host.SURFACE);
        host.text(display, "Display Mode", ThemeTokens.HEADING, host.INK, true);
        String mode = prefs.mode();
        String modeLabel = switch (mode) {
            case "light" -> "Light";
            case "dark" -> "Dark";
            case "amoled" -> "AMOLED";
            default -> "System";
        };
        host.button(display, modeLabel + "  ▾", () -> {
            String[] keys = {"system", "light", "dark", "amoled"};
            PrivacyDialog.builder(host).setTitle(R.string.ui_title_display_mode_8ce318)
                .setSingleChoiceItems(new String[]{"System", "Light", "Dark", "AMOLED"}, Arrays.asList(keys).indexOf(mode),
                    (dialog, which) -> { dialog.dismiss(); updateAppearance(host, () -> prefs.setMode(keys[which])); })
                .setNegativeButton(R.string.ui_button_cancel_19766e, null).show();
        });
        host.rowsHeading(host.content, "Color Themes");
        var palettes = ThemePalette.values();
        for (int i = 0; i < palettes.length; i += 2) {
            var row = new LinearLayout(host);
            host.content.addView(row);
            for (int j = i; j < Math.min(i + 2, palettes.length); j++) {
                var palette = palettes[j];
                boolean selected = "preset".equals(prefs.source()) && prefs.palette() == palette;
                var tile = host.column();
                tile.setPadding(host.dp(14), host.dp(14), host.dp(14), host.dp(14));
                tile.setMinimumHeight(host.dp(92));
                var tileBg = host.shape(selected ? host.theme.surfaceRaised() : host.SURFACE, ThemeTokens.CARD_RADIUS);
                tileBg.setStroke(host.dp(selected ? 2 : 1), selected ? host.theme.accentSurface() : host.OUTLINE);
                tile.setBackground(new RippleDrawable(
                    ColorStateList.valueOf((host.PINE & 0x00FFFFFF) | 0x24000000), tileBg, null));
                var dimensions = new LinearLayout.LayoutParams(0, -2, 1);
                dimensions.setMargins(host.dp(4), host.dp(4), host.dp(4), host.dp(4));
                row.addView(tile, dimensions);
                var swatches = new LinearLayout(host);
                tile.addView(swatches);
                for (int color : new int[]{palette.primary, palette.secondary, palette.lightBackground}) {
                    var swatch = new View(host);
                    swatch.setBackground(host.shape(color, 8));
                    var size = new LinearLayout.LayoutParams(host.dp(20), host.dp(20));
                    size.setMarginEnd(host.dp(5));
                    swatches.addView(swatch, size);
                }
                host.text(tile, palette.label, 14, host.INK, true);
                if (selected) host.text(tile, "Selected", 12, host.theme.accentSurface(), true);
                tile.setSelected(selected);
                tile.setFocusable(true);
                tile.setContentDescription(palette.label + (selected ? ", selected" : ""));
                tile.setOnClickListener(view -> {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    updateAppearance(host, () -> prefs.setPalette(palette));
                });
            }
        }
        var extra = host.card(host.content, host.SURFACE);
        var wallpaper = new Switch(host.dialogContext());
        wallpaper.setText(R.string.ui_text_material_you_wallpaper_colors_d0525d);
        wallpaper.setTextColor(host.INK);
        wallpaper.setMinHeight(host.dp(ThemeTokens.TOUCH));
        wallpaper.setEnabled(Build.VERSION.SDK_INT >= 31);
        wallpaper.setChecked("dynamic".equals(prefs.source()) && wallpaper.isEnabled());
        extra.addView(wallpaper);
        if (!wallpaper.isEnabled()) host.text(extra, "Available on Android 12 and later", 12, host.MUTED, false);
        wallpaper.setOnCheckedChangeListener((view, checked) -> updateAppearance(host, () -> prefs.setDynamic(checked)));
        host.button(extra, "Custom Accent" + ("custom".equals(prefs.source()) ? " · Selected" : ""),
            () -> customAccent(host, prefs));
        host.button(extra, "Reset Appearance", () -> updateAppearance(host, prefs::reset));
    }

    private static void customAccent(MainActivity host, ThemePreferences prefs) {
        var form = host.column();
        form.setPadding(host.dp(18), 0, host.dp(18), 0);
        var input = new EditText(host.dialogContext());
        input.setSingleLine(true);
        input.setHint(R.string.ui_text_rrggbb_7c13bc);
        input.setText(String.format(Locale.ROOT, "#%06X", prefs.custom() & 0xFFFFFF));
        form.addView(input);
        var swatches = new LinearLayout(host);
        form.addView(swatches);
        for (var palette : ThemePalette.values()) {
            var swatch = new View(host);
            swatch.setBackground(host.shape(palette.primary, 10));
            swatch.setContentDescription(palette.label);
            var params = new LinearLayout.LayoutParams(0, host.dp(ThemeTokens.TOUCH), 1);
            params.setMarginEnd(host.dp(2));
            swatches.addView(swatch, params);
            swatch.setOnClickListener(view -> input.setText(String.format(Locale.ROOT, "#%06X", palette.primary & 0xFFFFFF)));
        }
        var dialog = PrivacyDialog.builder(host).setTitle(R.string.ui_title_custom_accent_15b676).setView(form)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_apply_31e392, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String hex = input.getText().toString().trim();
            if (!hex.matches("#[0-9a-fA-F]{6}")) { input.setError("Enter a color like #2563EB"); return; }
            dialog.dismiss();
            updateAppearance(host, () -> prefs.setCustom(Color.parseColor(hex)));
        });
    }

    private static void addSpendingWidget(MainActivity host, Class<? extends AppWidgetProvider> provider, int title) {
        var manager = AppWidgetManager.getInstance(host);
        boolean pinned = manager != null && manager.isRequestPinAppWidgetSupported()
            && manager.requestPinAppWidget(new ComponentName(host, provider), null, null);
        if (!pinned) {
            PrivacyDialog.builder(host).setTitle(title)
                .setMessage(R.string.widget_add_instructions).setPositiveButton(android.R.string.ok, null).show();
        } else if (WidgetPrivacy.shouldShowFirstRunTip(host)) {
            host.toast("Tip: You Can Hide Widget Amounts Anytime in Settings > Widgets");
            WidgetPrivacy.dismissFirstRunTip(host);
        }
    }

    private static void editCashChipAmounts(MainActivity host) {
        int[] current = WidgetPrivacy.cashChips(host);
        var panel = host.column();
        panel.setPadding(host.dp(20), host.dp(12), host.dp(20), host.dp(8));
        var inputs = new EditText[3];
        for (int i = 0; i < 3; i++) {
            var field = new EditText(host.dialogContext());
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            field.setSingleLine(true);
            field.setHint("Preset " + (i + 1) + " (₹)");
            field.setText(Integer.toString(current[i]));
            field.setTextColor(host.INK);
            panel.addView(field);
            inputs[i] = field;
        }
        var dialog = PrivacyDialog.builder(host)
            .setTitle(R.string.ui_title_cash_quick_tap_amounts_1a980b)
            .setView(panel)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_1509f5, null)
            .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                int a = Integer.parseInt(inputs[0].getText().toString().trim());
                int b = Integer.parseInt(inputs[1].getText().toString().trim());
                int c = Integer.parseInt(inputs[2].getText().toString().trim());
                if (a <= 0 || b <= 0 || c <= 0) throw new IllegalArgumentException();
                WidgetPrivacy.setCashChips(host, a, b, c);
                host.toast("Saved Cash Quick-Tap Amounts");
                dialog.dismiss();
            } catch (Exception invalid) {
                host.toast("Enter Positive Rupee Amounts");
            }
        });
    }

    private static void settingsRow(
            MainActivity host,
            LinearLayout group,
            int iconRes,
            String title,
            String description,
            Runnable action
    ) {
        var row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(host.dim(R.dimen.settings_row_height));
        row.setPadding(0, host.dp(8), 0, host.dp(8));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> action.run());

        var icon = new ImageView(host);
        icon.setImageResource(iconRes);
        icon.setColorFilter(host.theme.accentSurface());
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var iconParams = new LinearLayout.LayoutParams(host.dp(22), host.dp(22));
        iconParams.setMarginEnd(host.dp(12));
        row.addView(icon, iconParams);

        var texts = host.column();
        host.text(texts, title, 15, host.INK, true);
        if (description != null && !description.isEmpty()) {
            var sub = host.text(texts, description, 12, host.MUTED, false);
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        var chevron = new ImageView(host);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(host.MUTED);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var chevLp = new LinearLayout.LayoutParams(host.dp(16), host.dp(16));
        chevLp.setMarginStart(host.dp(8));
        row.addView(chevron, chevLp);
        group.addView(row);
    }

    private static void settingsSwitchRow(
            MainActivity host,
            LinearLayout group,
            int iconRes,
            String title,
            String description,
            boolean checked,
            CompoundButton.OnCheckedChangeListener onChange
    ) {
        var row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(host.dim(R.dimen.settings_row_height));
        row.setPadding(0, host.dp(8), 0, host.dp(8));

        var icon = new ImageView(host);
        icon.setImageResource(iconRes);
        icon.setColorFilter(host.theme.accentSurface());
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var iconParams = new LinearLayout.LayoutParams(host.dp(22), host.dp(22));
        iconParams.setMarginEnd(host.dp(12));
        row.addView(icon, iconParams);

        var texts = host.column();
        host.text(texts, title, 15, host.INK, true);
        if (description != null && !description.isEmpty()) {
            var sub = host.text(texts, description, 12, host.MUTED, false);
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        var toggle = new Switch(host.dialogContext());
        toggle.setChecked(checked);
        toggle.setContentDescription(title);
        toggle.setOnCheckedChangeListener(onChange);
        row.addView(toggle);
        group.addView(row);
    }

    static void workbenchSettings(MainActivity host) {
        var accountGroup = host.card(host.content, host.SURFACE);
        host.text(accountGroup, "Data & Accounts", 16, host.theme.accentSurface(), true);
        if (BuildConfig.FINANCE_ONLY) {
            settingsRow(host, accountGroup, R.drawable.nav_accounts, "Workbench Pro",
                "Manage subscription and unlocked features.", () -> ProBilling.show(host));
        }
        settingsRow(host, accountGroup, R.drawable.nav_backup, "Backup & Restore",
            "Export or restore encrypted .swb archives.", () -> { host.page = "Backup"; host.render(); });
        settingsRow(host, accountGroup, R.drawable.nav_spending, "Manage Categories",
            "Create, rename, reassign, or merge spending categories.",
            host::openManageCategories);
        settingsRow(host, accountGroup, R.drawable.nav_inbox, "Source Messages (SMS Inbox)",
            BuildConfig.FINANCE_ONLY ? "Inspect imported bank SMS messages." : "Inspect raw imported SMS messages.",
            () -> host.openDestination("Inbox"));
        if (!BuildConfig.FINANCE_ONLY) {
            settingsRow(host, accountGroup, R.drawable.nav_inbox, "Promotional Offers SMS",
                "Browse offers and coupon messages separately from spending.",
                () -> host.openDestination("Offers"));
        }
        settingsRow(host, accountGroup, R.drawable.finance_search, "Search All Expenses",
            "Filter expenses across months, tags, amounts, and payment methods.",
            () -> host.withFullArchive(() -> host.dailyScreen().search()));
        settingsRow(host, accountGroup, R.drawable.nav_inbox, "Original Expense SMS",
            "Inspect source bank messages grouped by detected expense.",
            () -> host.withFullArchive(() -> host.dailyScreen().originalMessages()));
        if (BuildConfig.FINANCE_ONLY) {
            settingsRow(host, accountGroup, R.drawable.nav_inbox, "Clear Imported Bank SMS",
                "Remove imported bank alerts and alert history.", host::clearBankSms);
        }

        var appearanceGroup = host.card(host.content, host.SURFACE);
        host.text(appearanceGroup, "Appearance", 16, host.theme.accentSurface(), true);
        settingsRow(host, appearanceGroup, R.drawable.nav_settings, "Theme & Palette",
            "Choose System, Light, Dark, or AMOLED colors.", () -> { host.page = "Appearance"; host.render(); });
        settingsSwitchRow(host, appearanceGroup, R.drawable.balance_show, "Allow Screenshots",
            "Allow screenshots and screen sharing of visible content.", host.screenshotsAllowed(),
            (view, enabled) -> host.setScreenshotsAllowed(enabled));

        var mindfulGroup = host.card(host.content, host.SURFACE);
        host.text(mindfulGroup, "Mindful Spending", 16, host.theme.accentSurface(), true);
        if (BuildConfig.PHONE_SMS) {
            settingsRow(host, mindfulGroup, R.drawable.nav_spending, "Parsing Coverage",
                "Review masked bank SMS templates and teach future matches locally.",
                () -> host.startActivity(ParsingCoverageActivity.intent(host)));
        }
        settingsRow(host, mindfulGroup, R.drawable.nav_spending, "Price In Goal Terms",
            "Confirm work hours, income and review waiting purchases.",
            () -> host.startActivity(MindfulProgrammeActivity.intent(host)));
        var mindfulness = new NotificationPreferences(host);
        settingsRow(host, mindfulGroup, R.drawable.nav_spending, "Weekly Allowance",
            "Set a weekly limit and choose which spending categories count.", host::editWeeklyAllowance);
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_spending, "Weekly Amount Left on Debits",
            "Include the remaining weekly allowance on spending notifications.",
            mindfulness.feature("weekly_allowance", true),
            (v, enabled) -> mindfulness.featureSet("weekly_allowance", enabled));
        String[] levels = {"Gentle", "Balanced", "Strict"};
        settingsRow(host, mindfulGroup, R.drawable.nav_home, "Mindful Spending Level · " + levels[mindfulness.level()],
            "Gentle allows 1 smart prompt/day; Balanced and Strict allow up to 3.", () ->
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_mindful_spending_level_daabd5)
                    .setSingleChoiceItems(levels, mindfulness.level(), (dialog, which) -> {
                        mindfulness.level(which); dialog.dismiss(); host.render();
                    }).setNegativeButton(R.string.ui_button_close_7d9eb7, null).show());
        int[] thresholds = {75, 80, 85, 90};
        String[] thresholdLabels = {"75%", "80%", "85%", "90%"};
        settingsRow(host, mindfulGroup, R.drawable.nav_spending, "Budget Alert Threshold · " + mindfulness.budgetThreshold() + "%",
            "Notify and offer a weekly pledge when category spending hits this mark.", () ->
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_budget_alert_threshold_bb56ff)
                    .setItems(thresholdLabels, (dialog, which) -> {
                        mindfulness.budgetThreshold(thresholds[which]); host.render();
                    }).setNegativeButton(R.string.ui_button_close_7d9eb7, null).show());
        long pausePaise = mindfulness.bigSpendPausePaise();
        settingsRow(host, mindfulGroup, R.drawable.nav_trips,
            "Big-Spend Pause · " + (pausePaise > 0 ? Trip.money(pausePaise) : "Off"),
            "Show a brief pause before large purchases in Check Before You Buy.", () -> {
                var input = new EditText(host.dialogContext());
                input.setInputType(InputType.TYPE_CLASS_NUMBER);
                if (pausePaise > 0) input.setText(Long.toString(pausePaise / 100));
                PrivacyDialog.builder(host).setTitle(R.string.ui_title_pause_before_a_big_spend_03b301)
                    .setMessage(R.string.ui_text_show_a_brief_pause_inside_check_before_y_c7c74b)
                    .setView(input).setNegativeButton(R.string.ui_button_cancel_19766e, null)
                    .setPositiveButton(R.string.ui_button_save_1509f5, (d, w) -> {
                        BigDecimal val = PaydayPlan.amount(input.getText().toString().trim());
                        mindfulness.bigSpendPausePaise(val.signum() > 0 ? CategorySplit.paise(val) : 0L);
                        host.render();
                    }).show();
            });
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_spending, "Days & Work Hours on Alerts",
            "Show spending in days of daily pace and work hours.", mindfulness.feature("comparison", true),
            (v, enabled) -> mindfulness.feature("comparison", enabled));
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_accounts, "Bill Reminders",
            "Remind ahead of upcoming credit card and EMI due dates.",
            mindfulness.feature("reminders", FinanceAlerts.optedIn(host, false)),
            (v, enabled) -> mindfulness.feature("reminders", enabled));
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_accounts, "Bill & EMI Shortfall Alerts",
            "Warn when bank balance is below upcoming bills or EMIs.", mindfulness.feature("shortfall", true),
            (v, enabled) -> mindfulness.feature("shortfall", enabled));
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_inbox, "Bulk Category Review",
            "Show label prompts for unlabelled spending on Today and Insights.", mindfulness.feature("review", true),
            (v, enabled) -> { mindfulness.feature("review", enabled); host.render(); });
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_inbox, "Auto-Categorize",
            "Automatically categorize common Indian merchants and UPI debits on-device.",
            mindfulness.feature("auto_categorize", true),
            (v, enabled) -> {
                mindfulness.feature("auto_categorize", enabled);
                host.ensureParsedIndexIfNeeded();
                host.render();
            });
        settingsRow(host, mindfulGroup, R.drawable.nav_inbox, "Reset Auto Categories",
            "Clear automatic categories while preserving your manual edits.", () -> {
                if (host.busy || host.store == null) return;
                host.worker.execute(() -> {
                    host.store.clearAutoCategories();
                    host.runOnUiThread(() -> {
                        host.toast("Cleared automatic categories.");
                        host.ensureParsedIndexIfNeeded();
                        host.render();
                    });
                });
            });
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_inbox, "Learn Repeated Categories",
            "Offer to remember merchant category rules automatically.", mindfulness.feature("learn", true),
            (v, enabled) -> mindfulness.feature("learn", enabled));
        settingsRow(host, mindfulGroup, R.drawable.nav_settings, "My Names and UPI IDs",
            host.daily.get("self_ids").trim().isEmpty()
                ? "Exclude transfers to your own accounts or UPI IDs."
                : "Configured · " + host.daily.get("self_ids").trim(),
            () -> configureSelfIds(host));
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_home, "Pace Card on Today",
            "Show today's daily pace card at the top of Today.", mindfulness.feature("home", true),
            (v, enabled) -> { mindfulness.feature("home", enabled); host.render(); });
        settingsSwitchRow(host, mindfulGroup, R.drawable.nav_spending, "Monthly Category Total on Debits",
            "Include adjusted category totals on debit notifications.", mindfulness.feature("totals", true),
            (v, enabled) -> mindfulness.feature("totals", enabled));
        settingsRow(host, mindfulGroup, R.drawable.nav_inbox, "Notification Settings",
            "Configure transaction, OTP, trip, and quiet-hours channels.", () ->
                host.startActivity(new Intent(host, AlertsActivity.class).putExtra(AlertsActivity.SETTINGS, true)));
        settingsRow(host, mindfulGroup, R.drawable.nav_inbox, "Alert Center",
            "View 30-day device-local alert history.",
            () -> host.startActivity(new Intent(host, AlertsActivity.class)));

        var privacyGroup = host.card(host.content, host.SURFACE);
        host.text(privacyGroup, "Privacy & Security", 16, host.theme.accentSurface(), true);
        settingsRow(host, privacyGroup, R.drawable.balance_hide, "Workbench PIN Lock",
            GateActivity.pinEnabled(host) ? "6-digit PIN enabled; widgets and OTPs protected."
                : "Protect app launch, widgets, and OTP copy with a PIN.",
            host::configureLock);
        settingsSwitchRow(host, privacyGroup, R.drawable.nav_inbox, "Styled Transaction & OTP Cards",
            "Off follows your phone's notification style. On uses Workbench cards.",
            mindfulness.feature("cards", false),
            (v, enabled) -> mindfulness.featureSet("cards", enabled));
        if (!BuildConfig.PRIVACY_POLICY_URL.isEmpty()) {
            settingsRow(host, privacyGroup, R.drawable.nav_settings, "Privacy Policy",
                "Read how Workbench keeps data on your device.", () -> {
                    try { host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.PRIVACY_POLICY_URL))); }
                    catch (ActivityNotFoundException missing) { host.toast("No browser is available."); }
                });
        }
        if (!BuildConfig.FINANCE_ONLY) locationSettings(host);

        var widgetGroup = host.card(host.content, host.SURFACE);
        host.text(widgetGroup, "Widgets", 16, host.theme.accentSurface(), true);
        if (WidgetPrivacy.shouldShowFirstRunTip(host)) {
            var tipRow = host.card(widgetGroup, host.theme.surfaceRaised());
            host.text(tipRow, "Privacy Tip", 13, host.theme.attention(), true);
            host.text(tipRow, "Widgets show today's pace and amounts by default. Turn on Hide Amounts Below If Others See Your Home Screen.",
                13, host.MUTED, false);
            var tipBtn = host.button(tipRow, "Got It", () -> {
                WidgetPrivacy.dismissFirstRunTip(host);
                host.render();
            });
            tipBtn.setTextSize(13);
        }
        settingsSwitchRow(host, widgetGroup, R.drawable.nav_spending, host.getString(R.string.widget_hide_amounts),
            host.getString(R.string.widget_hide_amounts_summary), WidgetPrivacy.hideAmountsSetting(host),
            (view, enabled) -> {
                WidgetPrivacy.setHideAmounts(host, enabled);
                host.toast(enabled ? "Amounts Hidden" : "Amounts Shown");
                host.render();
            });
        settingsRow(host, widgetGroup, R.drawable.nav_home, host.getString(R.string.payday_label),
            "Add Daily Pace 4x2 widget.", () -> addSpendingWidget(host, PaydayWidget.class, R.string.payday_label));
        settingsRow(host, widgetGroup, R.drawable.nav_home, host.getString(R.string.widget_pace_ring_label),
            host.getString(R.string.widget_pace_ring_description),
            () -> addSpendingWidget(host, PaceRingWidget.class, R.string.widget_pace_ring_label));
        settingsRow(host, widgetGroup, R.drawable.nav_home, host.getString(R.string.widget_quick_pace_label),
            host.getString(R.string.widget_quick_pace_description),
            () -> addSpendingWidget(host, QuickPaceWidget.class, R.string.widget_quick_pace_label));
        settingsRow(host, widgetGroup, R.drawable.nav_inbox, host.getString(R.string.widget_needs_you_label),
            host.getString(R.string.widget_needs_you_description),
            () -> addSpendingWidget(host, NeedsYouWidget.class, R.string.widget_needs_you_label));
        settingsRow(host, widgetGroup, R.drawable.nav_home, host.getString(R.string.widget_pause_label),
            host.getString(R.string.widget_pause_description),
            () -> addSpendingWidget(host, PauseWidget.class, R.string.widget_pause_label));
        settingsRow(host, widgetGroup, R.drawable.nav_plan, host.getString(R.string.widget_waiting_label),
            host.getString(R.string.widget_waiting_description),
            () -> addSpendingWidget(host, WaitingListWidget.class, R.string.widget_waiting_label));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, host.getString(R.string.widget_saved_label),
            host.getString(R.string.widget_saved_description),
            () -> addSpendingWidget(host, SavedByWaitingWidget.class, R.string.widget_saved_label));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, host.getString(R.string.widget_add),
            host.getString(R.string.widget_description),
            () -> addSpendingWidget(host, SpendingWidget.class, R.string.widget_label));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, host.getString(R.string.widget_daily_add),
            host.getString(R.string.widget_daily_description),
            () -> addSpendingWidget(host, DailySpendingWidget.class, R.string.widget_daily_label));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, "Add Category Limit Widget",
            host.getString(R.string.widget_category_description),
            () -> addSpendingWidget(host, CategoryBudgetWidget.class, R.string.widget_category_label));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, host.getString(R.string.widget_label_spending_label),
            host.getString(R.string.widget_label_spending_description),
            () -> addSpendingWidget(host, LabelSpendingWidget.class, R.string.widget_label_spending_label));
        settingsRow(host, widgetGroup, R.drawable.nav_activity, host.getString(R.string.widget_week_streak_label),
            host.getString(R.string.widget_week_streak_description),
            () -> addSpendingWidget(host, WeekStreakWidget.class, R.string.widget_week_streak_label));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, host.getString(R.string.widget_log_cash_label),
            host.getString(R.string.widget_log_cash_description),
            () -> addSpendingWidget(host, LogCashWidget.class, R.string.widget_log_cash_label));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, "Cash Quick-Tap Amounts",
            "Customize ₹50, ₹100, ₹200 preset chips on the Log Cash widget.",
            () -> editCashChipAmounts(host));
        settingsRow(host, widgetGroup, R.drawable.nav_spending, "Add Balance After Commitments Widget",
            host.getString(R.string.widget_outlook_description),
            () -> addSpendingWidget(host, MonthlyOutlookWidget.class, R.string.widget_outlook_label));
        settingsRow(host, widgetGroup, R.drawable.nav_plan, host.getString(R.string.widget_coming_up_label),
            host.getString(R.string.widget_coming_up_description),
            () -> addSpendingWidget(host, ComingUpWidget.class, R.string.widget_coming_up_label));
        settingsRow(host, widgetGroup, R.drawable.nav_plan, host.getString(R.string.widget_countdown_label),
            host.getString(R.string.widget_countdown_description),
            () -> addSpendingWidget(host, PaydayCountdownWidget.class, R.string.widget_countdown_label));
        settingsRow(host, widgetGroup, R.drawable.nav_accounts, host.getString(R.string.widget_cc_add),
            host.getString(R.string.widget_cc_description),
            () -> addSpendingWidget(host, CreditCardWidget.class, R.string.widget_cc_label));

        var advancedGroup = host.card(host.content, host.SURFACE);
        host.text(advancedGroup, "Advanced", 16, host.theme.accentSurface(), true);
        if (!BuildConfig.FINANCE_ONLY) {
            settingsRow(host, advancedGroup, R.drawable.nav_home, "Buy Me a Coffee",
                "Support independent SMS Workbench development.", host::openCoffee);
            settingsRow(host, advancedGroup, R.drawable.nav_accounts, "UPI Support",
                "Support via UPI.", host::openUpiSupport);
            var preferences = host.supportPreferences();
            settingsSwitchRow(host, advancedGroup, R.drawable.nav_inbox, "Occasional Support Reminders",
                "Show an occasional support prompt on Home.", preferences.getBoolean("enabled", true),
                (view, enabled) -> preferences.edit().putBoolean("enabled", enabled).remove("visible_until").apply());
        }
        if (BuildConfig.DEBUG) {
            settingsRow(host, advancedGroup, R.drawable.nav_settings, "Widget Gallery (Debug)",
                "Preview all 15 Home Widgets across states, sizes, and 130% text scale.", () ->
                    host.startActivity(new Intent().setClassName(host, "app.smsworkbench.WidgetGalleryActivity")));
            settingsRow(host, advancedGroup, R.drawable.nav_settings, "Rebuild Derived Index",
                "Recompute indexed transactions table from stored SMS.", () -> {
                    if (host.busy || !host.archiveReady || host.store == null) return;
                    host.run("Rebuilding Derived Index...", () -> {
                        long start = System.nanoTime();
                        int count = host.store.rebuildParsedIndex(host.messages, host.daily, host.adjustments, host.zone);
                        long ms = Math.round((System.nanoTime() - start) / 1e6);
                        return "Indexed " + count + " messages in " + ms + " ms";
                    }, host::toast);
                });
        }

        var about = host.card(host.content, host.SURFACE);
        host.text(about, "About", 16, host.MINT_INK, true);
        host.text(about, host.getString(R.string.app_name), 15, host.INK, true);
        host.text(about, installedVersion(host), 13, host.MUTED, false);
    }

    private static void locationSettings(MainActivity host) {
        var location = host.card(host.content, host.SURFACE);
        host.text(location, "Expense location", 19, host.INK, true);
        host.text(location, "Save an approximate phone location when a new expense SMS arrives. View it in the message details.",
            14, host.MUTED, false);
        boolean enabled = ExpenseLocation.enabled(host);
        host.text(location, ExpenseLocation.status(host), 14, host.MUTED, true);
        host.button(location, enabled ? "Turn off expense location" : "Enable expense location", () -> {
            ExpenseLocation.enable(host, !enabled);
            if (!enabled && !ExpenseLocation.allowed(host)) {
                host.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, 901);
            }
            host.render();
        });
        if (enabled && (!ExpenseLocation.allowed(host) || !FinanceAlerts.canReceive(host)
                || Build.VERSION.SDK_INT >= 29
                && host.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED)) {
            host.text(location, "Allow SMS and Location in Android settings. Choose Allow all the time for background capture.",
                14, host.MUTED, false);
            host.button(location, "Open app permissions", () -> host.startActivity(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", host.getPackageName(), null))));
        }
    }

    private static String installedVersion(MainActivity host) {
        try {
            var info = host.getPackageManager().getPackageInfo(host.getPackageName(), 0);
            long build = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return "Version " + info.versionName + "  ·  Build " + build;
        } catch (PackageManager.NameNotFoundException error) {
            return "Version unavailable";
        }
    }

    private static void configureSelfIds(MainActivity host) {
        var fields = host.column();
        fields.setPadding(host.dp(20), host.dp(8), host.dp(20), 0);
        var input = new EditText(host);
        input.setHint(R.string.ui_text_comma_or_line_separated_names_and_upi_id_379cbc);
        input.setText(host.daily.get("self_ids"));
        input.setMinLines(3);
        input.setMaxLines(6);
        input.setGravity(Gravity.TOP | Gravity.START);
        fields.addView(input);
        host.text(fields, "Transfers matching your own names or UPI IDs are treated as own transfers and excluded from spending.",
            13, host.MUTED, false);
        PrivacyDialog.builder(host)
            .setTitle(R.string.ui_title_my_names_and_upi_ids_f999af)
            .setView(fields)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null)
            .setPositiveButton(R.string.ui_button_save_1509f5, (d, w) -> {
                String cleaned = input.getText().toString().trim();
                host.saveDaily(s -> s.with("self_ids", cleaned), () -> {
                    host.toast(cleaned.isEmpty() ? "Cleared own names and UPI IDs." : "Saved own names and UPI IDs.");
                    host.render();
                });
            })
            .show();
    }

    static void enableNotificationDelivery(MainActivity host, boolean otp) {
        FinanceAlerts.setOptIn(host, otp, true);
        FinanceAlerts.createChannel(host, otp);
        if (Build.VERSION.SDK_INT >= 33
                && host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            host.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                otp ? MainActivity.OTP_NOTIFICATIONS : MainActivity.ALERT_NOTIFICATIONS);
        } else {
            finishEnablingAlerts(host, otp);
        }
    }

    static void finishEnablingAlerts(MainActivity host, boolean otp) {
        host.render();
        if (FinanceAlerts.canNotify(host, otp)) return;
        PrivacyDialog.builder(host).setTitle(R.string.ui_title_notification_permission_unavailable_c9f061)
            .setMessage(R.string.ui_text_enable_notifications_in_android_settings_465ef0)
            .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
            .setPositiveButton(R.string.ui_button_settings_74a883, (dialog, choice) -> openNotificationSettings(host, otp))
            .show();
    }

    private static void openNotificationSettings(MainActivity host, boolean otp) {
        FinanceAlerts.createChannel(host, otp);
        boolean appNotifications = FinanceAlerts.appNotificationsEnabled(host);
        var intent = new Intent(appNotifications ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
            : Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, host.getPackageName());
        if (appNotifications) intent.putExtra(Settings.EXTRA_CHANNEL_ID, FinanceAlerts.channel(otp));
        host.startActivity(intent);
    }
}
