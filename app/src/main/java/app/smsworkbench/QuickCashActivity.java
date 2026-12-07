package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.logging.SafeLog;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small translucent bottom-sheet Activity for entering custom cash spend from W8 Log Cash widget. */
public final class QuickCashActivity extends GateActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // GateActivity applies the app theme; retain the widget's translucent sheet window.
        setTheme(R.style.WidgetSheetTheme);
        applyScreenshotPreference();
        ThemeTokens theme = WidgetTheme.tokens(this);

        var outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.BOTTOM);
        outer.setOnClickListener(v -> finish());

        var sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(ThemeAttrs.dp(this, 20), ThemeAttrs.dp(this, 20), ThemeAttrs.dp(this, 20), ThemeAttrs.dp(this, 24));
        var bg = new GradientDrawable();
        bg.setColor(theme.surface());
        float r = ThemeAttrs.dp(this, 24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        sheet.setBackground(bg);
        sheet.setOnClickListener(v -> {});

        var title = new TextView(this);
        title.setText("Log Cash Spend");
        title.setTextSize(20);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(theme.ink());
        sheet.addView(title);

        var sub = new TextView(this);
        sub.setText("Saved on-device alongside bank spending with source MANUAL.");
        sub.setTextSize(13);
        sub.setTextColor(theme.muted());
        sub.setPadding(0, ThemeAttrs.dp(this, 4), 0, ThemeAttrs.dp(this, 14));
        sheet.addView(sub);

        var amountInput = new EditText(this);
        amountInput.setHint("Amount (₹)");
        amountInput.setHintTextColor(theme.muted());
        amountInput.setTextColor(theme.ink());
        amountInput.setTextSize(22);
        amountInput.setTypeface(null, Typeface.BOLD);
        amountInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amountInput.setSingleLine(true);
        amountInput.setMinimumHeight(ThemeAttrs.dp(this, 52));
        amountInput.setPadding(ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 10), ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 10));
        var inputBg = new GradientDrawable();
        inputBg.setColor(theme.surfaceRaised());
        inputBg.setCornerRadius(ThemeAttrs.dp(this, 14));
        amountInput.setBackground(inputBg);
        sheet.addView(amountInput);

        var catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        var catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catScroll.addView(catRow);
        var catLp = new LinearLayout.LayoutParams(-1, -2);
        catLp.topMargin = ThemeAttrs.dp(this, 12);
        catScroll.setLayoutParams(catLp);
        sheet.addView(catScroll);

        String[] categories = {"Cash", "Food", "Groceries", "Transport", "Shopping", "Other"};
        String[] chosenCat = {ManualCash.DEFAULT_CATEGORY};
        List<TextView> chips = new ArrayList<>();
        Runnable refreshChips = () -> {
            for (var c : chips) {
                boolean active = chosenCat[0].equals(c.getTag());
                var cBg = new GradientDrawable();
                cBg.setCornerRadius(ThemeAttrs.dp(this, 22));
                cBg.setColor(active ? WidgetTheme.roseColor(theme) : theme.chip());
                c.setBackground(cBg);
                c.setTextColor(active ? WidgetTheme.onRoseColor(theme) : theme.ink());
            }
        };
        for (String cat : categories) {
            var chip = new TextView(this);
            chip.setTag(cat);
            chip.setText(cat);
            chip.setTextSize(13);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setMinimumHeight(ThemeAttrs.dp(this, 48));
            chip.setPadding(ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 8), ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 8));
            var lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(ThemeAttrs.dp(this, 8));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                chosenCat[0] = cat;
                refreshChips.run();
            });
            chips.add(chip);
            catRow.addView(chip);
        }
        refreshChips.run();

        var noteInput = new EditText(this);
        noteInput.setHint("Note (optional)");
        noteInput.setHintTextColor(theme.muted());
        noteInput.setTextColor(theme.ink());
        noteInput.setTextSize(14);
        noteInput.setSingleLine(true);
        noteInput.setMinimumHeight(ThemeAttrs.dp(this, 48));
        noteInput.setPadding(ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 10), ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 10));
        var noteBg = new GradientDrawable();
        noteBg.setColor(theme.surfaceRaised());
        noteBg.setCornerRadius(ThemeAttrs.dp(this, 14));
        noteInput.setBackground(noteBg);
        var noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = ThemeAttrs.dp(this, 12);
        noteInput.setLayoutParams(noteLp);
        sheet.addView(noteInput);

        var saveBtn = new Button(this);
        saveBtn.setText("Save Cash Entry");
        saveBtn.setAllCaps(false);
        saveBtn.setTextSize(15);
        saveBtn.setTypeface(null, Typeface.BOLD);
        saveBtn.setTextColor(WidgetTheme.onRoseColor(theme));
        saveBtn.setMinimumHeight(ThemeAttrs.dp(this, 48));
        var btnBg = new GradientDrawable();
        btnBg.setCornerRadius(ThemeAttrs.dp(this, 24));
        btnBg.setColor(WidgetTheme.roseColor(theme));
        saveBtn.setBackground(btnBg);
        var btnLp = new LinearLayout.LayoutParams(-1, -2);
        btnLp.topMargin = ThemeAttrs.dp(this, 16);
        saveBtn.setLayoutParams(btnLp);
        sheet.addView(saveBtn);

        saveBtn.setOnClickListener(v -> whenUnlocked(() -> {
            String raw = amountInput.getText().toString().trim();
            long paise;
            try {
                BigDecimal val = new BigDecimal(raw);
                paise = CategorySplit.paise(val);
            } catch (Exception invalid) {
                paise = 0L;
            }
            if (paise <= 0L) {
                amountInput.setError("Enter a valid rupee amount");
                return;
            }
            saveBtn.setEnabled(false);
            String note = noteInput.getText().toString().trim();
            long finalPaise = paise;
            String cat = chosenCat[0];
            worker.execute(() -> {
                boolean ok = false;
                try {
                    new WorkbenchStore(getApplicationContext())
                        .addManualCashExpense(finalPaise, cat, note, ZoneId.systemDefault());
                    ok = true;
                } catch (Exception failure) { SafeLog.failure("QuickCashActivity-site-175", failure);}
                boolean saved = ok;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    if (saved) {
                        WidgetUpdater.updateAll(getApplicationContext());
                        Toast.makeText(getApplicationContext(),
                            "Logged " + MoneyFormat.wholePaise(finalPaise) + " Cash", Toast.LENGTH_SHORT).show();
                        finish();
                    } else {
                        saveBtn.setEnabled(true);
                        Toast.makeText(this, "Could Not Save Cash Entry", Toast.LENGTH_SHORT).show();
                    }
                });
            });
        }));

        outer.addView(sheet, new LinearLayout.LayoutParams(-1, -2));
        setContentView(outer);
        amountInput.requestFocus();
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
