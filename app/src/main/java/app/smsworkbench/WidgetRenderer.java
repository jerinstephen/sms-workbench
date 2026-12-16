package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.RemoteViews;


/** Money Widget rendering and explicit tap destinations. */
final class WidgetRenderer {
    static final String ACTION_WIDGET_LINK = "app.smsworkbench.ACTION_WIDGET_LINK";
    static final String EXTRA_WIDGET_ROUTE = "widget_route";

    private WidgetRenderer() {}

    static void publishMoney(Context context, AppWidgetManager manager, int[] ids) {
        var theme = WidgetTheme.tokens(context);
        try {
            var states = WidgetStateLoader.loadMoney(context, ids);
            for (int id : ids) {
                var state = states.get(id);
                if (!state.locked() && WidgetPrivacy.hideAmounts(context)) {
                    manager.updateAppWidget(id, new RemoteViews(context.getPackageName(), R.layout.widget_money));
                    WidgetUpdater.updateAll(context);
                    continue;
                }
                manager.updateAppWidget(id, money(context, theme, state, id));
            }
        } catch (Exception failure) {
            app.smsworkbench.core.logging.SafeLog.failure("MoneyWidget", failure);
            var fallback = new RemoteViews(context.getPackageName(), R.layout.widget_money);
            applyStandardSurfaceAndTap(context, fallback, theme,
                deepLink(context, WidgetType.ROUTE_TODAY, 4120));
            fallback.setTextViewText(R.id.money_limit, "Open To Refresh");
            manager.updateAppWidget(ids, fallback);
        }
    }

    private static int amountColor(ThemeTokens theme, String amount) {
        return MoneyWidgetState.ZERO.equals(amount) || MoneyWidgetState.MASK.equals(amount)
            ? theme.ink() : theme.debtRed();
    }

    private static CharSequence coloredAmounts(ThemeTokens theme, String text, String... amounts) {
        var styled = new android.text.SpannableString(text);
        int from = 0;
        for (String amount : amounts) {
            int start = text.indexOf(amount, from);
            from = start + amount.length();
            styled.setSpan(new android.text.style.ForegroundColorSpan(amountColor(theme, amount)),
                start, from, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return styled;
    }

    static RemoteViews money(Context c, ThemeTokens theme, MoneyWidgetState s, int id) {
        var views = new RemoteViews(c.getPackageName(), R.layout.widget_money);
        var today = deepLink(c, WidgetType.ROUTE_TODAY, 4120);
        var config = activityLink(c, MoneyWidgetConfigActivity.class, "money_config", 4121, id);
        applyStandardSurfaceAndTap(c, views, theme, today);
        for (int field : new int[]{R.id.money_header, R.id.money_pill, R.id.money_split, R.id.money_limit,
                R.id.money_bill, R.id.money_bank, R.id.money_bill_label, R.id.money_bank_label, R.id.money_since}) views.setTextColor(field, theme.ink());
        views.setInt(R.id.money_rule, "setBackgroundColor", theme.divider());
        views.setInt(R.id.money_footer_rule, "setBackgroundColor", theme.divider());
        for (int label : new int[]{R.id.money_since, R.id.money_bill_label, R.id.money_bank_label})
            views.setTextColor(label, theme.muted());
        views.setTextViewText(R.id.money_header, s.header());
        views.setTextViewText(R.id.money_pill, s.pill());
        views.setInt(R.id.money_pill, "setBackgroundResource", WidgetTheme.chipDrawable(c, theme));
        views.setTextViewText(R.id.money_today, s.spent());
        views.setContentDescription(R.id.money_today, "Spent Today " + s.spent());
        views.setTextColor(R.id.money_today, amountColor(theme, s.spent()));
        views.setTextViewText(R.id.money_split, coloredAmounts(theme,
            s.card() + " Card \u00b7 " + s.upi() + " UPI", s.card(), s.upi()));
        views.setTextViewText(R.id.money_unbilled, s.hasCard() ? s.unbilled() : "");
        views.setTextColor(R.id.money_unbilled, amountColor(theme, s.unbilled()));
        views.setTextViewText(R.id.money_since, s.since());
        views.setContentDescription(R.id.money_unbilled, s.hasCard() ? "Unbilled Card Spending " + s.unbilled() : "");
        views.setTextViewText(R.id.money_limit, s.hasLimit() ? coloredAmounts(theme,
            s.period() + " of " + s.limit() + " \u00b7 " + s.left(), s.period()) :
            coloredAmounts(theme, s.period() + " Spent \u00b7 Set Monthly Limit", s.period()));
        views.setViewVisibility(R.id.money_track, s.hasLimit() && !s.locked() ? 0 : 8);
        views.setViewVisibility(R.id.money_tick, s.over() ? 0 : 8);
        views.setInt(R.id.money_tick, "setBackgroundColor", theme.ink());
        int color = s.over() ? theme.debtRed() : ThemeTokens.blend(theme.surface(), theme.debtRed(),
            s.fraction() >= .70f ? .83 : .57);
        views.setImageViewBitmap(R.id.money_bar, MoneyWidgetGraphics.progressBar(c, s.fraction(), color,
            WidgetTheme.trackColor(theme)));
        views.setTextViewText(R.id.money_bill_label, s.bill().endsWith("Days") ? "Bill In" : "Next Bill");
        views.setTextViewText(R.id.money_bill, s.bill());
        views.setTextViewText(R.id.money_bank, s.bank());
        views.setTextViewText(R.id.money_bank_label, s.lowBalance() ? "Low Balance" : "Bank Balance");
        views.removeAllViews(R.id.money_alert);
        views.setViewVisibility(R.id.money_alert, s.lowBalance() ? 0 : 8);
        if (s.lowBalance()) {
            var dot = new RemoteViews(c.getPackageName(), R.layout.money_alert_dot);
            dot.setTextColor(R.id.alert_bright, theme.debtRed());
            dot.setTextColor(R.id.alert_dim, theme.debtRed());
            views.addView(R.id.money_alert, dot);
        }
        views.setOnClickPendingIntent(R.id.money_progress, s.hasLimit()
            ? deepLink(c, WidgetType.ROUTE_PLAN, 4122) : config);
        return views;
    }

    static PendingIntent deepLink(Context context, String route, int requestCode) {
        Uri.Builder uri = new Uri.Builder()
            .scheme("workbench")
            .authority("widget")
            .appendPath(route);
        Intent intent = new Intent(context, MainActivity.class)
            .setAction(ACTION_WIDGET_LINK)
            .setData(uri.build())
            .putExtra(EXTRA_WIDGET_ROUTE, route)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent activityLink(Context context, Class<?> activityClass, String route, int requestCode, int appWidgetId) {
        Uri uri = new Uri.Builder()
            .scheme("workbench")
            .authority("widget")
            .appendPath(route)
            .appendQueryParameter("id", Integer.toString(appWidgetId))
            .build();
        Intent intent = new Intent(context, activityClass)
            .setAction(ACTION_WIDGET_LINK)
            .setData(uri)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void applyStandardSurfaceAndTap(Context context, RemoteViews views, ThemeTokens tokens, PendingIntent bodyTap) {
        WidgetTheme.applySurface(context, views, tokens);
        views.setOnClickPendingIntent(R.id.widget_root, bodyTap);
    }
}
