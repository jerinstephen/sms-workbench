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
    private static final int MEDIUM_HEIGHT = 112;
    private static final int CARD_HEIGHT = 218;
    private static final int DAILY_HEIGHT = 256;
    private static final int FULL_DAILY_WIDTH = 174;

    static void daily(Context context, AppWidgetManager manager, int[] ids, PendingIntent click,
            DailyWidgetTotals methods, WidgetSpendingInsights insights, int status) {
        boolean active = status == 0 && methods != null && insights != null;
        var compact = base(context, R.layout.widget_focus_compact, click, active, status);
        var wideCompact = base(context, R.layout.widget_compact_wide, click, active, status);
        var medium = base(context, R.layout.widget_daily_medium, click, active, status);
        var expanded = base(context, R.layout.widget_daily_focus, click, active, status);
        if (active) {
            String today = money(context, insights.today());
            String delta = comparison(context, insights.today(), insights.yesterday());
            var budget = budget(context, insights);
            for (var summary : new RemoteViews[]{compact, wideCompact}) {
                summary.setImageViewResource(R.id.focus_compact_icon, R.drawable.nav_spending);
                summary.setTextViewText(R.id.focus_title, context.getString(R.string.widget_daily_label));
                summary.setTextViewText(R.id.focus_amount, today);
                summary.setTextViewText(R.id.focus_badge, delta);
                summary.setTextViewText(R.id.focus_caption, context.getString(R.string.widget_vs_yesterday));
                if (!budget.isEmpty()) {
                    summary.setTextViewText(R.id.focus_caption, context.getString(R.string.widget_vs_yesterday) + " · !");
                    summary.setContentDescription(R.id.focus_caption, context.getString(R.string.widget_vs_yesterday) + ". " + budget);
                }
            }
            fillDaily(context, medium, today, methods, budget);
            fillDaily(context, expanded, today, methods, budget);
            medium.setViewVisibility(R.id.focus_comparison, View.GONE);
            medium.setViewVisibility(R.id.focus_categories, View.GONE);
            medium.setViewVisibility(R.id.focus_medium_delta, View.VISIBLE);
            medium.setTextViewText(R.id.focus_medium_delta, delta + " " + context.getString(R.string.widget_vs_yesterday));
            expanded.setViewVisibility(R.id.focus_medium_delta, View.GONE);
            expanded.setViewVisibility(R.id.focus_comparison, View.VISIBLE);
            expanded.setTextViewText(R.id.chart_today, today);
            expanded.setTextViewText(R.id.chart_yesterday, money(context, insights.yesterday()));
            expanded.setTextViewText(R.id.chart_average, money(context, insights.monthAverage()));
            expanded.setTextViewText(R.id.focus_delta_yesterday, delta);
            expanded.setTextViewText(R.id.focus_delta_average, comparison(context, insights.today(), insights.monthAverage()));
            expanded.setImageViewBitmap(R.id.focus_comparison_chart,
                WidgetComparisonChart.draw(context, insights.today(), insights.yesterday(), insights.monthAverage()));
            fillCategories(context, expanded, insights);
        }
        publish(manager, ids, compact, wideCompact, medium, expanded, FULL_DAILY_WIDTH, DAILY_HEIGHT);
    }

    private static void fillDaily(Context context, RemoteViews views, String today,
            DailyWidgetTotals methods, String budget) {
        views.setTextViewText(R.id.focus_amount, today);
        views.setTextViewText(R.id.focus_upi, "UPI " + money(context, methods.upi()));
        views.setTextViewText(R.id.focus_daily_card, "Credit card " + money(context, methods.card()));
        views.setTextViewText(R.id.focus_budget, budget);
        views.setViewVisibility(R.id.focus_budget, budget.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static void fillCategories(Context context, RemoteViews views, WidgetSpendingInsights insights) {
        var categories = insights.daily();
        var pie = WidgetCategoryChart.from(categories);
        views.setViewVisibility(R.id.focus_categories, pie == null ? View.GONE : View.VISIBLE);
        if (pie == null) return;
        views.setImageViewBitmap(R.id.focus_pie, pie.image());
        boolean one = categories.size() == 1;
        views.setTextViewText(R.id.focus_center, one ? "100%" : "");
        views.setTextViewText(R.id.focus_legend, one ? categories.get(0).name() : pie.legend());
        boolean unclear = categories.stream().anyMatch(category -> "Payments".equalsIgnoreCase(category.name()));
        views.setViewVisibility(R.id.focus_unclear, unclear ? View.VISIBLE : View.GONE);
        if (unclear) {
            var note = context.getString(R.string.widget_unclear);
            views.setTextViewText(R.id.focus_unclear, one ? note : "Payments: " + note.toLowerCase(java.util.Locale.ROOT));
        }
    }

    static void cards(Context context, AppWidgetManager manager, int[] ids, PendingIntent click,
            LocalDate today, CardWidgetSummary cards, int status) {
        boolean active = status == 0 && cards != null && cards.cards() > 0;
        var compact = base(context, R.layout.widget_focus_compact, click, active, status);
        var wideCompact = base(context, R.layout.widget_compact_wide, click, active, status);
        var medium = base(context, R.layout.widget_credit_medium, click, active, status);
        var expanded = base(context, R.layout.widget_credit_focus, click, active, status);
        if (active) {
            String payment = money(context, cards.remaining());
            String paymentLabel = cards.remaining() == null ? "Payment amount unavailable"
                : cards.rawBill() && !cards.quoted() ? "Latest bill amount" : "Estimated payment due";
            String deadline = cards.paymentDue() == null ? "" : countdown(today, cards.paymentDue());
            String cycle = money(context, cards.cycleSpend().negate());
            String cycleLabel = cards.scheduledCards() == 0 ? "Month spending"
                : cards.scheduledCards() < cards.cards() ? "Cycle and month spending" : "Current-cycle spending";
            String next = cards.nextBill() == null ? "" : countdown(today, cards.nextBill());
            String earliest = cards.cards() > 1 ? "Earliest statement" : "Next statement";
            for (var summary : new RemoteViews[]{compact, wideCompact}) {
                summary.setImageViewResource(R.id.focus_compact_icon, R.drawable.trip_card);
                summary.setTextViewText(R.id.focus_title, context.getString(R.string.widget_cc_label));
                summary.setTextViewText(R.id.focus_amount, payment);
                summary.setViewVisibility(R.id.focus_badge, View.GONE);
                summary.setViewVisibility(R.id.focus_due_chip, deadline.isEmpty() ? View.GONE : View.VISIBLE);
                summary.setTextViewText(R.id.focus_due_chip, deadline);
                summary.setTextViewText(R.id.focus_caption, paymentLabel);
            }
            for (var views : new RemoteViews[]{medium, expanded}) {
                views.setTextViewText(R.id.focus_primary_label, paymentLabel);
                views.setTextViewText(R.id.focus_amount, payment);
                views.setTextViewText(R.id.focus_badge, deadline);
                views.setViewVisibility(R.id.focus_badge, deadline.isEmpty() ? View.GONE : View.VISIBLE);
                views.setTextViewText(R.id.focus_cycle_label, cycleLabel);
                views.setTextViewText(R.id.focus_cycle_amount, cycle);
                views.setTextViewText(R.id.focus_statement_badge, next);
                views.setViewVisibility(R.id.focus_statement_badge, next.isEmpty() ? View.GONE : View.VISIBLE);
                views.setTextViewText(R.id.focus_statement_label, next.isEmpty() ? "" : earliest);
                views.setViewVisibility(R.id.focus_statement_label, next.isEmpty() ? View.GONE : View.VISIBLE);
            }
            expanded.setTextViewText(R.id.focus_card_today_value, money(context, cards.todaySpend()));
            String note = cards.quoted() ? "Includes an estimate from an EMI offer" : "";
            if (cards.bills() < cards.cards()) {
                note += (note.isEmpty() ? "" : " · ") + cards.bills() + "/" + cards.cards() + " cards with bills";
            }
            expanded.setTextViewText(R.id.focus_footnote, note);
            expanded.setViewVisibility(R.id.focus_footnote, note.isEmpty() ? View.GONE : View.VISIBLE);
        }
        publish(manager, ids, compact, wideCompact, medium, expanded, 100, CARD_HEIGHT);
    }

    private static RemoteViews base(Context context, int layout, PendingIntent click, boolean active, int status) {
        var views = new RemoteViews(context.getPackageName(), layout);
        views.setOnClickPendingIntent(R.id.widget_root, click);
        views.setViewVisibility(R.id.focus_status, active ? View.GONE : View.VISIBLE);
        views.setViewVisibility(R.id.focus_content, active ? View.VISIBLE : View.GONE);
        views.setTextViewText(R.id.focus_status, active ? "" : context.getString(status));
        return views;
    }

    private static void publish(AppWidgetManager manager, int[] ids, RemoteViews compact, RemoteViews wideCompact,
            RemoteViews medium, RemoteViews expanded, int fullWidth, int fullHeight) {
        if (Build.VERSION.SDK_INT >= 31) {
            manager.updateAppWidget(ids, new RemoteViews(Map.of(
                new SizeF(100, 32), compact,
                new SizeF(195, 60), wideCompact,
                new SizeF(100, MEDIUM_HEIGHT), medium,
                new SizeF(195, MEDIUM_HEIGHT), new RemoteViews(medium),
                new SizeF(195, fullHeight), new RemoteViews(expanded),
                new SizeF(fullWidth, fullHeight), expanded)));
            return;
        }
        for (int id : ids) {
            var options = manager.getAppWidgetOptions(id);
            var portrait = choose(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT), fullWidth, fullHeight, compact, wideCompact, medium, expanded);
            int maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH);
            var landscape = maxWidth == 0 ? portrait : choose(maxWidth,
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT), fullWidth, fullHeight, compact, wideCompact, medium, expanded);
            manager.updateAppWidget(id, portrait == landscape ? portrait : new RemoteViews(landscape, portrait));
        }
    }

    private static RemoteViews choose(int width, int height, int fullWidth, int fullHeight, RemoteViews compact, RemoteViews wideCompact,
            RemoteViews medium, RemoteViews expanded) {
        if (height > 0 && height < MEDIUM_HEIGHT) return width >= 195 && height >= 60 ? wideCompact : compact;
        return width >= fullWidth && height >= fullHeight ? expanded : medium;
    }

    private static String comparison(Context context, BigDecimal today, BigDecimal reference) {
        var delta = SpendingComparison.from(today, reference);
        String amount = (delta.change().signum() > 0 ? "+" : "") + money(context, delta.change());
        if (delta.percent() == null) {
            return delta.change().signum() == 0 ? amount : amount + " (₹0 baseline)";
        }
        String sign = delta.percent().signum() > 0 ? "+" : delta.percent().signum() < 0 ? "−" : "";
        return amount + " (" + sign + delta.percent().abs().toPlainString() + "%)";
    }

    private static String budget(Context context, WidgetSpendingInsights insights) {
        if (insights.overBudget().isEmpty()) return "";
        var top = insights.overBudget().get(0);
        int others = insights.overBudget().size() - 1;
        return top.name() + " over by " + money(context, top.amount()) + (others > 0 ? " · +" + others : "");
    }

    private static String countdown(LocalDate today, LocalDate date) {
        long days = ChronoUnit.DAYS.between(today, date);
        String unit = Math.abs(days) == 1 ? " day" : " days";
        if (days < 0) return Math.abs(days) + unit + " overdue";
        return days == 0 ? "Today" : "In " + days + unit;
    }

    private static String money(Context context, BigDecimal amount) {
        return SpendingWidget.money(context, amount);
    }

    private FocusWidgetLayouts() {}
}
