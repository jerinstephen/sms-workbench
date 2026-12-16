package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Map;

public final class MoneyWidgetConfigActivity extends GateActivity {
    private int id;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        if (!owns(id)) { finish(); return; }
        whenUnlocked(() -> {
            if (!AppTasks.execute(this::loadCards)) finish();
        });
    }

    private void loadCards() {
        try {
            var cards = WidgetStateLoader.moneyCards(this, new WorkbenchStore(this), null);
            runOnUiThread(() -> {
                if (!isDestroyed() && !isFinishing()) whenUnlocked(() -> showSettings(cards));
            });
        } catch (Exception failure) {
            runOnUiThread(() -> {
                Toast.makeText(this, "Could not load cards. Try again.", Toast.LENGTH_LONG).show();
                finish();
            });
        }
    }

    private boolean owns(int widgetId) {
        var info = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId);
        return info != null && info.provider.equals(new android.content.ComponentName(this, MoneyWidget.class));
    }

    private int dp(int size) { return ThemeAttrs.dp(this, size); }

    private void label(LinearLayout box, String text, int size) {
        var view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(themeTokens().ink());
        view.setPadding(0, dp(16), 0, dp(6));
        box.addView(view);
    }

    private EditText number(LinearLayout box, String hint, String value, boolean decimal) {
        var edit = new EditText(this);
        edit.setHint(hint);
        edit.setText(value);
        edit.setMinHeight(dp(48));
        edit.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        box.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
    }

    private static Long amount(EditText field) {
        try {
            String raw = field.getText().toString().trim();
            long value = raw.isEmpty() ? 0 : new BigDecimal(raw).movePointRight(2).longValueExact();
            if (value >= 0) return value;
        } catch (ArithmeticException | NumberFormatException invalid) {
            // Show the same validation message for malformed and out-of-range values.
        }
        field.setError("Enter a non-negative amount with up to two decimal places");
        return null;
    }

    private void showSettings(Map<CardAccounts.Id, Integer> cards) {
        var settings = MoneyWidget.settings(this, id);
        var scroll = new ScrollView(this);
        var box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(32), dp(24), dp(32));
        scroll.addView(box);
        label(box, "Money Widget", 26);
        label(box, "Credit Card", 16);
        var ids = new ArrayList<String>();
        var labels = new ArrayList<String>();
        ids.add("");
        labels.add("All Cards");
        for (var card : cards.keySet()) {
            ids.add(card.toString());
            labels.add(card.issuer() + " ••" + card.lastFour());
        }
        var picker = new Spinner(this);
        picker.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        if (!settings.selected().isEmpty() && !ids.contains(settings.selected())) {
            ids.add(settings.selected());
            labels.add("Unavailable Card");
        }
        picker.setSelection(ids.indexOf(settings.selected()));
        box.addView(picker, new LinearLayout.LayoutParams(-1, dp(48)));
        label(box, "Monthly Spending Limit (₹)", 16);
        var limit = number(box, "Leave blank for no limit", settings.limitPaise() == 0 ? "" :
            BigDecimal.valueOf(settings.limitPaise(), 2).stripTrailingZeros().toPlainString(), true);
        label(box, "Low Balance Alert Below (\u20b9)", 16);
        var alert = number(box, "Blank or zero turns alerts off",
            BigDecimal.valueOf(settings.alertPaise(), 2).stripTrailingZeros().toPlainString(), true);
        label(box, "Use 0 to turn off the combined bank balance alert.", 14);
        label(box, "Statement Day Override", 16);
        var day = number(box, "1–31 or leave blank for card settings",
            settings.closeOverride() == 0 ? "" : Integer.toString(settings.closeOverride()), false);
        label(box, "All Cards tracks card and UPI spending this calendar month. A single card tracks its statement cycle. Today always includes all cards and UPI.", 14);
        var save = new Button(this);
        save.setText("Save Widget");
        box.addView(save, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        save.setOnClickListener(v -> whenUnlocked(() -> {
            Long paise = amount(limit);
            Long threshold = amount(alert);
            if (paise == null || threshold == null) return;
            int close;
            try {
                String raw = day.getText().toString().trim();
                close = raw.isEmpty() ? 0 : Integer.parseInt(raw);
                if (!raw.isEmpty() && (close < 1 || close > 31)) throw new NumberFormatException();
            } catch (NumberFormatException invalid) {
                day.setError("Enter a day from 1 to 31");
                return;
            }
            if (!owns(id)) { finish(); return; }
            MoneyWidget.prefs(this).edit().putString("card:" + id, ids.get(picker.getSelectedItemPosition()))
                .putLong("alert:" + id, threshold).putLong("plan:" + id, paise).putInt("close:" + id, close).apply();
            WidgetUpdater.updateAll(this);
            setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
            finish();
        }));
        setContentView(scroll);
    }
}
