package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;

public class SpendingWidget extends AppWidgetProvider {
    static final String OPEN = "app.smsworkbench.OPEN_SPENDING_WIDGET";
    private static final String PREFS = "spending_widget";
    private static final String SHOW_AMOUNTS = "show_amounts";
    private static final String SHOW_CARD_AMOUNTS = "show_card_amounts";
    private static final int WIDE_WIDTH = 196;
    private static final int TALL_HEIGHT = 196;
    private static final int LARGE_WIDTH = 300;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.Executor WORKER = Executors.newSingleThreadExecutor();
    private static volatile long refreshId;

    static boolean showAmounts(Context context, boolean cards) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(cards ? SHOW_CARD_AMOUNTS : SHOW_AMOUNTS, false);
    }

    static void setShowAmounts(Context context, boolean cards, boolean show) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(cards ? SHOW_CARD_AMOUNTS : SHOW_AMOUNTS, show).apply();
        refresh(context);
    }

    static boolean pin(Context context, Class<? extends SpendingWidget> provider) {
        var manager = AppWidgetManager.getInstance(context);
        return manager.isRequestPinAppWidgetSupported()
            && manager.requestPinAppWidget(new ComponentName(context, provider), null, null);
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        refreshFromBroadcast(context);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        if (Build.VERSION.SDK_INT < 31) refreshFromBroadcast(context);
    }

    private void refreshFromBroadcast(Context context) {
        var pending = goAsync();
        refreshOnMain(context.getApplicationContext(), pending == null ? () -> {} : pending::finish);
    }

    static void refresh(Context context) {
        var app = context.getApplicationContext();
        if (Looper.myLooper() == Looper.getMainLooper()) refreshOnMain(app, () -> {});
        else MAIN.post(() -> refreshOnMain(app, () -> {}));
    }

    private record Hosts(AppWidgetManager manager, int[] monthly, int[] daily, int[] card) {
        static Hosts of(Context context) {
            var manager = AppWidgetManager.getInstance(context);
            return new Hosts(manager,
                manager.getAppWidgetIds(new ComponentName(context, SpendingWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, DailySpendingWidget.class)),
                manager.getAppWidgetIds(new ComponentName(context, CreditCardWidget.class)));
        }
    }

    private record Snapshot(LocalDate day, MonthAnalytics monthly, DailyWidgetTotals daily, CardWidgetSummary card,
            WidgetSpendingInsights insights, ExpenseForecast forecast) {}

    private static void refreshOnMain(Context context, Runnable finished) {
        long request = ++refreshId;
        var hosts = Hosts.of(context);
        int spendingPrivacy = hiddenMessage(context, false);
        int cardPrivacy = hiddenMessage(context, true);
        if (spendingPrivacy != 0 || cardPrivacy != 0) {
            try {
                publish(context, hosts, null, spendingPrivacy, cardPrivacy);
            } catch (RuntimeException error) {
                finished.run();
                throw error;
            }
        }
        boolean readMonthly = spendingPrivacy == 0 && hosts.monthly().length > 0;
        boolean readDaily = spendingPrivacy == 0 && hosts.daily().length > 0;
        boolean readCards = cardPrivacy == 0 && hosts.card().length > 0;
        if (!readMonthly && !readDaily && !readCards) {
            finished.run();
            return;
        }
        WORKER.execute(() -> {
            if (request != refreshId) {
                finished.run();
                return;
            }
            Snapshot result = readSnapshot(context, readMonthly, readDaily, readCards);
            MAIN.post(() -> {
                try {
                    if (request == refreshId) {
                        publish(context, hosts, result, hiddenMessage(context, false), hiddenMessage(context, true));
                    }
                } finally {
                    finished.run();
                }
            });
        });
    }

    private static Snapshot readSnapshot(Context context, boolean monthly, boolean daily, boolean cards) {
        try {
            var zone = ZoneId.systemDefault();
            var day = LocalDate.now(zone);
            var data = new WorkbenchStore(context).read();
            var adjustments = data.adjustments();
            var messages = data.inbox().messages();
            CardWidgetSummary cardTotals = null;
            if (cards) {
                var settings = context.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
                var summary = new CardWidgetSummary.Builder();
                for (var card : CardAccounts.index(messages, zone, adjustments)) {
                    var id = card.id();
                    if (!card.credit() || settings.getBoolean("hidden:" + id, false)) continue;
                    boolean configured = settings.contains("close:" + id);
                    summary.add(card, CardBillingSummary.from(card, day, zone, configured,
                        settings.getInt("close:" + id, 19), settings.getInt("due:" + id, 8)), day);
                }
                cardTotals = summary.build();
            }
            return new Snapshot(day,
                monthly ? MonthAnalytics.index(messages, zone, adjustments).get(YearMonth.from(day)) : null,
                daily ? DailyWidgetTotals.from(data, day, zone, adjustments) : null, cardTotals,
                monthly || daily ? WidgetSpendingInsights.from(data, adjustments, day, zone) : null,
                daily ? ExpenseForecast.from(messages, data.daily(), adjustments, day, zone,
                    context.getSharedPreferences("expense_forecast", Context.MODE_PRIVATE).getString("model", "")) : null);
        } catch (Exception unavailable) {
            return new Snapshot(null, null, null, null, null, null);
        }
    }

    private static int hiddenMessage(Context context, boolean cards) {
        if (GateActivity.pinEnabled(context)) return R.string.widget_pin_hidden;
        if (showAmounts(context, cards)) return 0;
        return cards ? R.string.widget_card_hidden : R.string.widget_amounts_hidden;
    }

    private record Figure(String label, BigDecimal amount, int color) {}

    private record Details(String trend, WidgetCategoryChart chart, String budget) {}

    private static Details spendingDetails(Context context, WidgetSpendingInsights insights) {
        if (insights == null) return null;
        String trend = "Today " + money(context, insights.today())
            + "  ·  Yesterday " + money(context, insights.yesterday())
            + "\n" + comparison(context, insights.today(), insights.yesterday(), "vs yesterday")
            + "\nMTD avg/day " + money(context, insights.monthAverage())
            + "\n" + comparison(context, insights.today(), insights.monthAverage(), "vs MTD avg");
        String budget = "";
        if (!insights.overBudget().isEmpty()) {
            var top = insights.overBudget().get(0);
            int others = insights.overBudget().size() - 1;
            budget = top.name() + " over by " + money(context, top.amount()) + (others > 0 ? " · +" + others : "");
        }
        return new Details(trend, WidgetCategoryChart.from(insights.monthly()), budget);
    }

    private static String comparison(Context context, BigDecimal today, BigDecimal base, String label) {
        var difference = today.subtract(base);
        if (difference.signum() == 0) return "No change " + label;
        return (difference.signum() > 0 ? "↑ +" : "↓ −") + money(context, difference.abs()) + " " + label;
    }

    private static void publish(Context context, Hosts hosts, Snapshot result, int spendingPrivacy, int cardPrivacy) {
        LocalDate day = result == null ? null : result.day();
        if (hosts.monthly().length > 0 && (result != null || spendingPrivacy != 0)) {
            var stats = day == null ? null : result.monthly();
            String title = day == null || spendingPrivacy != 0 ? context.getString(R.string.widget_label)
                : day.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()));
            boolean active = stats != null && (stats.expenseCount > 0 || stats.incomeCount > 0);
            var figures = active ? List.of(
                new Figure(context.getString(R.string.widget_spending_label), stats.total.expenses, R.color.widget_spending),
                new Figure(context.getString(R.string.widget_income_label), stats.total.income, R.color.widget_income)
            ) : java.util.Collections.<Figure>emptyList();
            render(context, hosts.manager(), hosts.monthly(), OPEN, title, "", spendingPrivacy, figures,
                day == null ? R.string.widget_unavailable : R.string.widget_no_activity,
                spendingPrivacy == 0 && result != null ? spendingDetails(context, result.insights()) : null);
        }
        if (hosts.daily().length > 0 && (result != null || spendingPrivacy != 0)) {
            var daily = day == null ? null : result.daily();
            var insights = day == null ? null : result.insights();
            int status = spendingPrivacy != 0 ? spendingPrivacy
                : daily == null || insights == null ? R.string.widget_unavailable : 0;
            FocusWidgetLayouts.daily(context, hosts.manager(), hosts.daily(),
                click(context, DailySpendingWidget.OPEN), daily, insights, day, day == null ? null : result.forecast(), status);
        }
        if (hosts.card().length > 0 && (result != null || cardPrivacy != 0)) {
            var cards = day == null ? null : result.card();
            int status = cardPrivacy != 0 ? cardPrivacy : cards == null ? R.string.widget_unavailable
                : cards.cards() == 0 ? R.string.widget_no_cards : 0;
            FocusWidgetLayouts.cards(context, hosts.manager(), hosts.card(),
                click(context, CreditCardWidget.OPEN), day, cards, status);
        }
    }

    private static PendingIntent click(Context context, String action) {
        var intent = new Intent(context, MainActivity.class).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void render(Context context, AppWidgetManager manager, int[] ids, String action, String title,
            String date, int privacy, List<Figure> figures, int status, Details details) {
        var click = click(context, action);
        var visibleFigures = privacy == 0 ? figures : java.util.Collections.<Figure>emptyList();
        String visibleDate = privacy == 0 ? date : "";
        int message = privacy == 0 ? status : privacy;
        Details visibleDetails = privacy == 0 ? details : null;
        var compact = widget(context, R.layout.resizable_widget_one_row, click, title, "", visibleFigures, message, visibleDetails);
        var compactNarrow = new RemoteViews(compact);
        var tall = widget(context, R.layout.resizable_widget_tall, click, title, visibleDate, visibleFigures, message, null);
        var wide = widget(context, R.layout.resizable_widget_wide, click, title, visibleDate, visibleFigures, message, null);
        var tallDetails = widget(context, R.layout.resizable_widget_tall, click, title, visibleDate, visibleFigures, message, visibleDetails);
        var wideDetails = widget(context, R.layout.resizable_widget_wide, click, title, visibleDate, visibleFigures, message, visibleDetails);
        var roomy = widget(context, R.layout.widget_month_roomy, click, title, visibleDate, visibleFigures, message, visibleDetails);
        if (Build.VERSION.SDK_INT >= 31) {
            manager.updateAppWidget(ids, new RemoteViews(Map.of(
                new SizeF(260, 250), roomy,
                new SizeF(100, 32), compactNarrow,
                new SizeF(WIDE_WIDTH, 32), compact,
                new SizeF(100, 96), tall,
                new SizeF(WIDE_WIDTH, 96), wide,
                new SizeF(WIDE_WIDTH, 172), wideDetails,
                new SizeF(100, TALL_HEIGHT), tallDetails,
                new SizeF(WIDE_WIDTH, TALL_HEIGHT), new RemoteViews(tallDetails),
                new SizeF(LARGE_WIDTH, TALL_HEIGHT), new RemoteViews(wideDetails))));
        } else {
            for (int id : ids) {
                var options = manager.getAppWidgetOptions(id);
                int minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH);
                int maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH);
                int minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT);
                int maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
                var portrait = minWidth >= 260 && maxHeight >= 250 ? roomy : choose(minWidth, maxHeight, compact, compactNarrow, tall, wide, tallDetails, wideDetails);
                var landscape = maxWidth == 0 ? portrait
                    : choose(maxWidth, minHeight, compact, compactNarrow, tall, wide, tallDetails, wideDetails);
                manager.updateAppWidget(id, portrait == landscape ? portrait : new RemoteViews(landscape, portrait));
            }
        }
    }

    private static RemoteViews choose(int width, int height, RemoteViews compact, RemoteViews compactNarrow,
            RemoteViews tall, RemoteViews wide, RemoteViews tallDetails, RemoteViews wideDetails) {
        if (height > 0 && height < 96) return width > 0 && width < WIDE_WIDTH ? compactNarrow : compact;
        if (stacked(width, height)) return height >= TALL_HEIGHT ? tallDetails : tall;
        return height >= 172 ? wideDetails : wide;
    }

    private static boolean stacked(int width, int height) {
        return width > 0 && (width < WIDE_WIDTH || width < LARGE_WIDTH && height >= TALL_HEIGHT);
    }

    private static RemoteViews widget(Context context, int layout, PendingIntent click, String title, String date,
            List<Figure> figures, int message, Details details) {
        var views = new RemoteViews(context.getPackageName(), layout);
        views.setOnClickPendingIntent(R.id.widget_root, click);
        if (layout == R.layout.resizable_widget_one_row) {
            String alert = details == null ? "" : details.budget();
            views.setViewVisibility(R.id.widget_budget_mark, alert.isEmpty() ? View.GONE : View.VISIBLE);
            views.setContentDescription(R.id.widget_budget_mark, alert);
        } else {
            views.setTextViewText(R.id.widget_title, title);
            views.setTextViewText(R.id.widget_date, date);
            views.setViewVisibility(R.id.widget_date, date.isEmpty() ? View.GONE : View.VISIBLE);
            views.setViewVisibility(R.id.widget_details, details == null ? View.GONE : View.VISIBLE);
            views.setViewVisibility(R.id.widget_category_section, details != null && details.chart() != null ? View.VISIBLE : View.GONE);
            views.setTextViewText(R.id.widget_trend, details == null ? "" : details.trend());
            String budget = details == null ? "" : details.budget();
            views.setTextViewText(R.id.widget_budget_alert, budget);
            views.setViewVisibility(R.id.widget_budget_alert, budget.isEmpty() ? View.GONE : View.VISIBLE);
            views.setImageViewBitmap(R.id.widget_pie, details == null || details.chart() == null ? null : details.chart().image());
            views.setTextViewText(R.id.widget_legend, details == null || details.chart() == null ? "" : details.chart().legend());
        }
        views.setViewVisibility(R.id.widget_metrics, figures.isEmpty() ? View.GONE : View.VISIBLE);
        views.setViewVisibility(R.id.widget_status, figures.isEmpty() ? View.VISIBLE : View.GONE);
        views.setTextViewText(R.id.widget_status, figures.isEmpty() ? context.getString(message) : "");
        int[] tiles = {R.id.widget_tile_one, R.id.widget_tile_two, R.id.widget_tile_three};
        int[] labels = {R.id.widget_label_one, R.id.widget_label_two, R.id.widget_label_three};
        int[] amounts = {R.id.widget_amount_one, R.id.widget_amount_two, R.id.widget_amount_three};
        for (int i = 0; i < tiles.length; i++) {
            var figure = i < figures.size() ? figures.get(i) : null;
            views.setViewVisibility(tiles[i], figure == null ? View.GONE : View.VISIBLE);
            views.setTextViewText(labels[i], figure == null ? "" : figure.label());
            views.setTextViewText(amounts[i], figure == null ? "" : money(context, figure.amount()));
            if (figure != null) views.setTextColor(amounts[i], context.getColor(figure.color()));
        }
        return views;
    }

    static String money(Context context, BigDecimal amount) {
        if (amount == null) return context.getString(R.string.widget_preview_placeholder);
        var format = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        format.setMaximumFractionDigits(2);
        if (amount.stripTrailingZeros().scale() > 0) format.setMinimumFractionDigits(2);
        return (amount.signum() < 0 ? "−" : "") + "₹" + format.format(amount.abs());
    }
}
