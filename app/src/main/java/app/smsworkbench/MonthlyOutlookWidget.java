package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.widget.RemoteViews;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

public final class MonthlyOutlookWidget extends SpendingWidget {
    private static final int MINT = 0xffa2e6be;
    private static final BigDecimal EXAMPLE_STEP = BigDecimal.valueOf(10_000);

    static void show(Context context, AppWidgetManager manager, int[] ids, PendingIntent open, LocalDate day,
            MonthlyOutlook data, int privacy) {
        show(context, manager, ids, open, day, data, privacy, 0L, 0L);
    }

    static void show(Context context, AppWidgetManager manager, int[] ids, PendingIntent open, LocalDate day,
            MonthlyOutlook data, int privacy, long goalPaise, long skippedPaise) {
        var tokens = WidgetTheme.tokens(context);
        var views = new RemoteViews(context.getPackageName(), R.layout.monthly_outlook_widget);
        WidgetTheme.applySurface(context, views, tokens);
        views.setTextColor(R.id.focus_status, tokens.ink());
        views.setTextColor(R.id.outlook_title, tokens.ink());
        views.setTextColor(R.id.outlook_result_label, tokens.muted());
        views.setTextColor(R.id.outlook_caption, tokens.muted());
        if (privacy == 0 && goalPaise > 0) {
            views.setViewVisibility(R.id.outlook_goal_slot, View.VISIBLE);
            views.setTextColor(R.id.outlook_goal_slot, tokens.muted());
            views.setTextViewText(R.id.outlook_goal_slot, "Goal: " + Trip.money(goalPaise));
            if (skippedPaise > 0) {
                views.setViewVisibility(R.id.outlook_skipped_slot, View.VISIBLE);
                views.setTextColor(R.id.outlook_skipped_slot, tokens.income());
                views.setTextViewText(R.id.outlook_skipped_slot, "Skipped: " + Trip.money(skippedPaise));
            } else {
                views.setViewVisibility(R.id.outlook_skipped_slot, View.GONE);
            }
        } else {
            views.setViewVisibility(R.id.outlook_goal_slot, View.GONE);
            views.setViewVisibility(R.id.outlook_skipped_slot, View.GONE);
        }
        views.setOnClickPendingIntent(R.id.widget_root, open);
        boolean active = data != null && day != null && privacy == 0;
        views.setViewVisibility(R.id.focus_content, active ? View.VISIBLE : View.GONE);
        views.setViewVisibility(R.id.focus_status, active ? View.GONE : View.VISIBLE);
        if (!active) {
            views.setTextViewText(R.id.focus_status, context.getString(privacy == 0 ? R.string.widget_unavailable : privacy));
            manager.updateAppWidget(ids, views);
            return;
        }

        String month = day.plusMonths(1).format(DateTimeFormatter.ofPattern("MMMM"));
        views.setTextViewText(R.id.outlook_title, month + " outlook");
        BigDecimal savings = data.nextSavings();
        boolean shortfall = savings != null && savings.signum() < 0;
        views.setTextViewText(R.id.outlook_result_label, shortfall ? "Forecast shortfall" : "Projected savings");
        views.setTextViewText(R.id.outlook_result, savings == null ? "Forecast pending" : money(context, savings.abs()));
        views.setTextColor(R.id.outlook_result, shortfall ? FocusWidgetLayouts.SPENT_RED : savings == null ? 0xffeeeeee : MINT);
        views.setTextViewText(R.id.outlook_caption, shortfall ? "No savings at current pace" : "At your current spending pace");
        views.setViewVisibility(R.id.outlook_caption, savings == null ? View.GONE : View.VISIBLE);

        BigDecimal fixed = data.emi() == null || data.bills() == null || data.utilities() == null
            ? null : data.emi().add(data.bills()).add(data.utilities());
        views.setTextViewText(R.id.outlook_income, amount(context, data.nextSalary()));
        views.setTextViewText(R.id.outlook_fixed, amount(context, fixed));
        views.setTextViewText(R.id.outlook_spend, amount(context, data.everydayForecast()));
        renderSpendingLimit(context, views, fixed, data.nextSalary());
        views.setOnClickPendingIntent(R.id.outlook_review, open);

        String current = data.available() == null ? ""
            : "This month after reserves: " + money(context, data.available());
        if (data.observed()) {
            current += (current.isEmpty() ? "" : "\n") + data.points() + " pts · days with no detected spend";
        }
        views.setTextViewText(R.id.outlook_current, current);
        views.setTextViewText(R.id.outlook_commitments, "EMIs " + amount(context, data.emi())
            + " · Bills " + amount(context, data.bills()) + " · Utilities " + amount(context, data.utilities()));
        views.setViewVisibility(R.id.outlook_commitments, fixed == null ? View.GONE : View.VISIBLE);
        views.setTextViewText(R.id.outlook_note, data.inferredFixed()
            ? "Unplanned bills use last month’s detected spending" : "Based on your plan and detected spending");

        boolean landscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        for (int id : ids) {
            var options = manager.getAppWidgetOptions(id);
            int height = options.getInt(landscape ? AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                : AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
            var sized = new RemoteViews(views);
            if (height > 0 && height < 270) {
                sized.setViewVisibility(R.id.outlook_caption, View.GONE);
                sized.setViewVisibility(R.id.outlook_where, View.GONE);
            }
            sized.setViewVisibility(R.id.outlook_current, height >= 320 && !current.isEmpty() ? View.VISIBLE : View.GONE);
            sized.setViewVisibility(R.id.outlook_extra, height >= 360 ? View.VISIBLE : View.GONE);
            manager.updateAppWidget(id, sized);
        }
    }

    private static void renderSpendingLimit(Context context, RemoteViews views, BigDecimal fixed, BigDecimal income) {
        BigDecimal room = fixed == null || income == null ? null : income.subtract(fixed);
        String limit;
        String example = "";
        if (room == null) {
            limit = "Set income and bills in Savings plan";
        } else if (room.signum() < 0) {
            limit = "Fixed costs are " + money(context, room.abs()) + " over income";
        } else if (room.signum() == 0) {
            limit = "Fixed costs use all your income";
        } else {
            limit = "Spend under " + money(context, room) + " to save";
            BigDecimal spend = room.compareTo(EXAMPLE_STEP) > 0
                ? room.setScale(-4, RoundingMode.DOWN) : room.divide(BigDecimal.valueOf(2), 0, RoundingMode.DOWN);
            if (spend.compareTo(room) == 0) spend = spend.subtract(EXAMPLE_STEP);
            if (spend.signum() > 0) example = "Spend " + money(context, spend) + " → Save " + money(context, room.subtract(spend));
        }
        views.setTextViewText(R.id.outlook_limit, limit);
        views.setTextViewText(R.id.outlook_example, example);
        views.setViewVisibility(R.id.outlook_example, example.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static String amount(Context context, BigDecimal value) {
        return value == null ? "—" : money(context, value);
    }
}
