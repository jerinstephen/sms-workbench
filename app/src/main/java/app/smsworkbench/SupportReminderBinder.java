package app.smsworkbench;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.ViewGroup;
import android.widget.*;

/** Optional sideload reminder; the persisted eligibility also survives redesigns and process restarts. */
final class SupportReminderBinder {
    static void bind(MainActivity host, LinearLayout parent, ThemeTokens theme, Runnable refresh) {
        if (BuildConfig.FINANCE_ONLY) return;
        var prefs = host.getSharedPreferences("support_reminders", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("enabled", true)) return;
        long now = System.currentTimeMillis();
        if (!prefs.contains("eligible_at")) {
            prefs.edit().putLong("eligible_at", now + 7L * 86_400_000).commit();
            return;
        }
        if (now < prefs.getLong("eligible_at", Long.MAX_VALUE)) return;
        var card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        int padding = ThemeAttrs.dp(host, 16);
        card.setPadding(padding, padding, padding, padding);
        var background = new GradientDrawable();
        background.setColor(theme.surface());
        background.setCornerRadius(ThemeAttrs.dp(host, 18));
        background.setStroke(ThemeAttrs.dp(host, 1), theme.border());
        card.setBackground(background);
        var params = new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = ThemeAttrs.dp(host, 12);
        parent.addView(card, params);
        var title = new TextView(host);
        title.setText(R.string.support_reminder_title);
        title.setTextColor(theme.ink());
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        card.addView(title);
        var detail = new TextView(host);
        detail.setText(R.string.support_reminder_detail);
        detail.setTextColor(theme.muted());
        card.addView(detail);
        var support = new Button(host);
        support.setAllCaps(false);
        support.setText(R.string.support_reminder_coffee);
        support.setOnClickListener(view -> {
            if (prefs.edit().putLong("eligible_at", System.currentTimeMillis() + 30L * 86_400_000).commit()) refresh.run();
            host.openCoffee();
        });
        card.addView(support);
        var later = new Button(host);
        later.setAllCaps(false);
        later.setText(R.string.support_reminder_later);
        later.setOnClickListener(view -> {
            if (prefs.edit().putLong("eligible_at", System.currentTimeMillis() + 30L * 86_400_000).commit()) refresh.run();
            else Toast.makeText(host, R.string.support_reminder_save_failed, Toast.LENGTH_SHORT).show();
        });
        card.addView(later);
    }
}
