package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;
import app.smsworkbench.core.logging.SafeLog;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Translucent bottom-sheet activity launched when adding or reconfiguring W6 Category Limit 2x2.
 */
public final class CategoryWidgetConfigActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private int appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setResult(RESULT_CANCELED);
        Intent intent = getIntent();
        if (intent != null) {
            appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        }
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }

        ThemeTokens theme = WidgetTheme.tokens(this);
        boolean hideAmounts = WidgetPrivacy.hideAmounts(this);

        var outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.BOTTOM);
        outer.setOnClickListener(v -> finish());

        var sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(ThemeAttrs.dp(this, 20), ThemeAttrs.dp(this, 18), ThemeAttrs.dp(this, 20), ThemeAttrs.dp(this, 24));
        var bg = new GradientDrawable();
        bg.setColor(theme.surface());
        float r = ThemeAttrs.dp(this, 24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        sheet.setBackground(bg);
        sheet.setOnClickListener(v -> {});

        var title = new TextView(this);
        title.setText("Choose Category");
        title.setTextSize(20);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(theme.ink());
        sheet.addView(title);

        var sub = new TextView(this);
        sub.setText("Select which monthly limit this 2x2 widget tracks.");
        sub.setTextSize(13);
        sub.setTextColor(theme.muted());
        sub.setPadding(0, ThemeAttrs.dp(this, 4), 0, ThemeAttrs.dp(this, 14));
        sheet.addView(sub);

        var list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        var scroll = new ScrollView(this);
        scroll.addView(list);
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, ThemeAttrs.dp(this, 320)));

        outer.addView(sheet, new LinearLayout.LayoutParams(-1, -2));
        setContentView(outer);

        worker.execute(() -> {
            record Entry(String id, String label, String detail) {}
            List<Entry> entries = new ArrayList<>();
            try {
                var store = new WorkbenchStore(this);
                var finance = store.readFinanceState();
                DailyLedger daily = finance != null && finance.data() != null && finance.data().daily() != null
                    ? finance.data().daily() : DailyLedger.EMPTY;
                YearMonth ym = YearMonth.from(LocalDate.now());
                for (String catId : daily.categories()) {
                    long limit = daily.budget(ym, catId);
                    String detail = limit > 0L
                        ? (hideAmounts ? "Monthly Limit Set" : MoneyFormat.wholePaise(limit) + " Limit")
                        : "No Limit Yet";
                    entries.add(new Entry(catId, daily.displayName(catId), detail));
                }
            } catch (Exception failure) { SafeLog.failure("CategoryWidgetConfigActivity-site-96", failure);
                for (String catId : Ledger.CATEGORIES) {
                    entries.add(new Entry(catId, catId, "No Limit Yet"));
                }
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                String current = WidgetPrivacy.categoryForWidget(this, appWidgetId);
                list.removeAllViews();
                for (var entry : entries) {
                    var row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setMinimumHeight(ThemeAttrs.dp(this, 52));
                    row.setPadding(ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 10), ThemeAttrs.dp(this, 14), ThemeAttrs.dp(this, 10));
                    var rowBg = new GradientDrawable();
                    boolean selected = entry.id().equals(current);
                    rowBg.setColor(selected ? theme.chip() : theme.surfaceRaised());
                    rowBg.setCornerRadius(ThemeAttrs.dp(this, 14));
                    row.setBackground(rowBg);
                    var lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.bottomMargin = ThemeAttrs.dp(this, 8);
                    row.setLayoutParams(lp);

                    var nameView = new TextView(this);
                    nameView.setText(entry.label());
                    nameView.setTextSize(15);
                    nameView.setTypeface(null, Typeface.BOLD);
                    nameView.setTextColor(theme.ink());
                    row.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1f));

                    var detailView = new TextView(this);
                    detailView.setText(entry.detail());
                    detailView.setTextSize(12);
                    detailView.setTextColor(theme.muted());
                    row.addView(detailView);

                    row.setOnClickListener(v -> {
                        WidgetPrivacy.setCategoryForWidget(this, appWidgetId, entry.id());
                        Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId);
                        setResult(RESULT_OK, result);
                        finish();
                    });
                    list.addView(row);
                }
            });
        });
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
