package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Build;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;

final class FocusWidgetLayouts {
    static final int SPENT_RED = 0xFFF2C26B;

    static CharSequence spent(Context context, BigDecimal amount) {
        if (amount == null || amount.signum() == 0) return money(context, amount);
        var text = new android.text.SpannableString(money(context, amount.abs().negate()));
        text.setSpan(new android.text.style.ForegroundColorSpan(SPENT_RED), 0, text.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    static void daily(Context context, AppWidgetManager manager, int[] ids, PendingIntent click,
            DailyWidgetTotals methods, WidgetSpendingInsights insights, LocalDate day, ExpenseForecast forecast, int status) {
        daily(context, manager, ids, click, methods, insights, day, forecast, status, -1);
    }

    static void daily(Context context, AppWidgetManager manager, int[] ids, PendingIntent click,
            DailyWidgetTotals methods, WidgetSpendingInsights insights, LocalDate day, ExpenseForecast forecast, int status, int streakDays) {
        var summary = buildDailyView(context, click, methods, insights, day, forecast, status, streakDays, true, true, false);
        var small = buildDailyView(context, click, methods, insights, day, forecast, status, streakDays, false, true, false);
        var tiny = buildDailyView(context, click, methods, insights, day, forecast, status, streakDays, false, false, false);
        var expanded = buildDailyView(context, click, methods, insights, day, forecast, status, streakDays, true, true, true);
        publishSizes(manager, ids, tiny, small, summary, expanded);
    }

    private static RemoteViews buildDailyView(
            Context context,
            PendingIntent click,
            DailyWidgetTotals methods,
            WidgetSpendingInsights insights,
            LocalDate day,
            ExpenseForecast forecast,
            int status,
            int streakDays,
            boolean showReference,
            boolean showMethods,
            boolean showExpanded
    ) {
        boolean active = status == 0 && methods != null && insights != null;
        var tokens = WidgetTheme.tokens(context);
        var views = base(context, R.layout.daily_spending_widget, click, active, status);
        WidgetTheme.applySurface(context, views, tokens);
        views.setTextColor(R.id.focus_amount, tokens.ink());
        views.setTextColor(R.id.daily_yesterday, tokens.ink());
        views.setTextColor(R.id.daily_methods, tokens.muted());
        if (active && streakDays >= 0) {
            views.setViewVisibility(R.id.daily_streak_slot, View.VISIBLE);
            views.setTextColor(R.id.daily_streak_slot, tokens.income());
            views.setTextViewText(R.id.daily_streak_slot, "No-Spend Streak: " + streakDays + (streakDays == 1 ? " Day" : " Days"));
        } else {
            views.setViewVisibility(R.id.daily_streak_slot, View.GONE);
        }
        if (showMethods) {
            if (Build.VERSION.SDK_INT >= 31) {
                float density = context.getResources().getDisplayMetrics().density;
                int horizontal = Math.round(14 * density);
                int vertical = Math.round(8 * density);
                views.setViewPadding(R.id.widget_root, horizontal, vertical, horizontal, vertical);
            }
        } else {
            if (Build.VERSION.SDK_INT >= 31) {
                views.setViewPadding(R.id.widget_root, 0, 0, 0, 0);
            }
        }
        views.setViewVisibility(R.id.daily_reference, showReference ? View.VISIBLE : View.GONE);
        views.setViewVisibility(R.id.daily_methods, showMethods ? View.VISIBLE : View.GONE);
        views.setViewVisibility(R.id.daily_forecast, showExpanded && active ? View.VISIBLE : View.GONE);
        if (active) {
            views.setTextViewText(R.id.focus_amount, spent(context, insights.today()));
            views.setTextViewText(R.id.daily_yesterday, spent(context, insights.yesterday()));
            var other = insights.today().subtract(methods.card()).subtract(methods.upi());
            views.setTextViewText(R.id.daily_methods, android.text.TextUtils.concat("UPI ", spent(context, methods.upi()),
                " · Credit card ", spent(context, methods.card()), other.signum() > 0 ? " · Other " + spent(context, other) : ""));
            var comparison = SpendingComparison.from(insights.today(), insights.yesterday());
            var percent = comparison.percent();
            String change = comparison.change().signum() == 0 ? "Same So Far" : percent == null
                ? "Yesterday ₹0" : percent.abs().stripTrailingZeros().toPlainString()
                    + (comparison.change().signum() < 0 ? "% Lower So Far" : "% Higher So Far");
            views.setTextViewText(R.id.daily_change, change);
            views.setTextColor(R.id.daily_change, comparison.change().signum() < 0 ? 0xff8ce0c6 : comparison.change().signum() > 0 ? SPENT_RED : 0xffc4c8ca);
            if (showExpanded) {
                String label = "Monthly daily average   ";
                var footer = new android.text.SpannableString(android.text.TextUtils.concat(label, spent(context, insights.monthAverage())));
                footer.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), label.length(), footer.length(), 0);
                views.setTextViewText(R.id.daily_average, footer);
                WidgetComparisonChart.bind(context, views, day, forecast);
            }
        }
        return views;
    }

    private static void publishSizes(AppWidgetManager manager, int[] ids, RemoteViews tiny,
            RemoteViews small, RemoteViews summary, RemoteViews expanded) {
        if (Build.VERSION.SDK_INT >= 31) {
            manager.updateAppWidget(ids, new RemoteViews(Map.of(new SizeF(100, 48), tiny,
                new SizeF(100, 90), small, new SizeF(240, 90), summary, new SizeF(240, 232), expanded)));
            return;
        }
        for (int id : ids) {
            var options = manager.getAppWidgetOptions(id);
            var portrait = dailySize(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT), tiny, small, summary, expanded);
            int width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH);
            var landscape = width == 0 ? portrait : dailySize(width,
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT), tiny, small, summary, expanded);
            manager.updateAppWidget(id, portrait == landscape ? portrait : new RemoteViews(landscape, portrait));
        }
    }

    private static RemoteViews dailySize(int width, int height, RemoteViews tiny, RemoteViews small,
            RemoteViews summary, RemoteViews expanded) {
        if (height < 90) return tiny;
        if (width < 240) return small;
        return height >= 232 ? expanded : summary;
    }

    static void cards(Context context, AppWidgetManager manager, int[] ids, PendingIntent click,
            LocalDate today, CardWidgetSummary cards, CardComparison forecast, int status) {
        boolean active = status == 0 && cards != null && cards.cards() > 0;
        var summary = buildCardSummaryView(context, click, today, cards, forecast, active, status, true, true);
        var small = buildCardSummaryView(context, click, today, cards, forecast, active, status, false, true);
        var tiny = buildCardSummaryView(context, click, today, cards, forecast, active, status, false, false);
        var expanded = base(context, R.layout.cc_comparison, click, active, status);
        if (active) {
            String suffix = forecast.suffix();
            String identity = cards.cards() > 1 ? cards.cards() + " cards" :
                suffix != null && suffix.matches("[0-9]{4}") ? "•••• " + suffix : "";
            expanded.setTextViewText(R.id.cc_identity, identity);
            String label = cards.remaining() == null ? "Payment Due Unavailable" : cards.quoted() ? "Estimated Due · EMI Offer" : cards.rawBill() ? "Latest Bill Amount" : "Statement Due";
            if (cards.bills() < cards.cards()) label += " · " + cards.bills() + "/" + cards.cards() + " bills";
            expanded.setTextViewText(R.id.cc_due_label, label);
            expanded.setTextViewText(R.id.focus_amount, money(context, cards.remaining()));
            expanded.setTextViewText(R.id.cc_date, cards.paymentDue() == null ? "Due date unavailable"
                : (cards.cards() > 1 ? "Earliest due " : "Due ") + cards.paymentDue().format(java.time.format.DateTimeFormatter.ofPattern("d MMM")));
            var spending = forecast.postStatement();
            expanded.setTextViewText(R.id.cc_post_statement, android.text.TextUtils.concat(spending.label(cards.cards()), "   ",
                spending.amount() == null ? "Bill date unavailable" : spent(context, spending.amount())));
            forecast.bind(context, expanded, today);
        }
        publishSizes(manager, ids, tiny, small, summary, expanded);
    }

    private static RemoteViews buildCardSummaryView(
            Context context,
            PendingIntent click,
            LocalDate today,
            CardWidgetSummary cards,
            CardComparison forecast,
            boolean active,
            int status,
            boolean showReference,
            boolean showMethods
    ) {
        var tokens = WidgetTheme.tokens(context);
        var views = base(context, R.layout.credit_card_widget_initial, click, active, status);
        WidgetTheme.applySurface(context, views, tokens);
        views.setTextColor(R.id.focus_amount, tokens.ink());
        views.setTextColor(R.id.daily_methods, tokens.muted());
        views.setTextColor(R.id.daily_yesterday, tokens.ink());
        views.setTextColor(R.id.daily_change, tokens.muted());
        if (!showReference) views.setViewVisibility(R.id.daily_reference, View.GONE);
        if (!showMethods) {
            views.setViewVisibility(R.id.daily_methods, View.GONE);
            if (Build.VERSION.SDK_INT >= 31) {
                views.setViewPadding(R.id.widget_root, 0, 0, 0, 0);
            }
        }
        if (active) {
            String dueLabel = cards.remaining() == null ? "Payment Due Unavailable"
                : cards.rawBill() && !cards.quoted() ? "Latest Bill Amount" : "Estimated Payment Due";
            views.setTextViewText(R.id.cc_due_label, dueLabel);
            views.setTextViewText(R.id.focus_amount, money(context, cards.remaining()));
            views.setTextViewText(R.id.daily_methods, cards.paymentDue() == null ? "Due Date Unavailable"
                : "Due · " + countdown(today, cards.paymentDue()));
            var spending = forecast.postStatement();
            views.setTextViewText(R.id.cc_cycle_label, spending.label(cards.cards()));
            views.setTextViewText(R.id.daily_yesterday, spent(context, spending.amount()));
            String statement = cards.cards() > 1 ? "Earliest Statement" : "Next Statement";
            views.setTextViewText(R.id.daily_change, cards.nextBill() == null ? "Statement Date Unavailable"
                : statement + " · " + countdown(today, cards.nextBill()));
        }
        return views;
    }

    private static RemoteViews base(Context context, int layout, PendingIntent click, boolean active, int status) {
        var views = new RemoteViews(context.getPackageName(), layout);
        views.setOnClickPendingIntent(R.id.widget_root, click);
        views.setViewVisibility(R.id.focus_status, active ? View.GONE : View.VISIBLE);
        views.setViewVisibility(R.id.focus_content, active ? View.VISIBLE : View.GONE);
        views.setTextViewText(R.id.focus_status, active ? "" : context.getString(status));
        return views;
    }

    private static String countdown(LocalDate today, LocalDate date) {
        long days = ChronoUnit.DAYS.between(today, date);
        String unit = Math.abs(days) == 1 ? " Day" : " Days";
        if (days < 0) return Math.abs(days) + unit + " Overdue";
        return days == 0 ? "Today" : "In " + days + unit;
    }

    private static String money(Context context, BigDecimal amount) {
        return SpendingWidget.money(context, amount);
    }

    private FocusWidgetLayouts() {}
}
