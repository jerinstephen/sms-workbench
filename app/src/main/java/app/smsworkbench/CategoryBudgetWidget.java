package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

public final class CategoryBudgetWidget extends SpendingWidget {
    static void show(Context ctx, AppWidgetManager manager, int[] ids, PendingIntent open,
            LocalDate day, WidgetSpendingInsights data, BigDecimal income, int privacy) {
        show(ctx, manager, ids, open, day, data, income, privacy, 0L, 0L);
    }

    static void show(Context ctx, AppWidgetManager manager, int[] ids, PendingIntent open,
            LocalDate day, WidgetSpendingInsights data, BigDecimal income, int privacy, long goalPaise, long skippedPaise) {
        var tokens = WidgetTheme.tokens(ctx);
        var base = new RemoteViews(ctx.getPackageName(), R.layout.category_budget_widget);
        WidgetTheme.applySurface(ctx, base, tokens);
        base.setTextColor(R.id.focus_status, tokens.ink());
        base.setTextColor(R.id.cat_title, tokens.muted());
        base.setTextColor(R.id.income_prompt, tokens.ink());
        base.setTextColor(R.id.cat_legend, tokens.ink());
        if (privacy == 0 && goalPaise > 0) {
            base.setViewVisibility(R.id.cat_goal_slot, View.VISIBLE);
            base.setTextColor(R.id.cat_goal_slot, tokens.muted());
            base.setTextViewText(R.id.cat_goal_slot, "Goal: " + Trip.money(goalPaise));
            if (skippedPaise > 0) {
                base.setViewVisibility(R.id.cat_skipped_slot, View.VISIBLE);
                base.setTextColor(R.id.cat_skipped_slot, tokens.income());
                base.setTextViewText(R.id.cat_skipped_slot, "Skipped: " + Trip.money(skippedPaise));
            } else {
                base.setViewVisibility(R.id.cat_skipped_slot, View.GONE);
            }
        } else {
            base.setViewVisibility(R.id.cat_goal_slot, View.GONE);
            base.setViewVisibility(R.id.cat_skipped_slot, View.GONE);
        }
        base.setOnClickPendingIntent(R.id.widget_root, open);
        if (privacy != 0 || data == null || day == null) {
            base.setTextViewText(R.id.focus_status, ctx.getString(privacy == 0 ? R.string.widget_unavailable : privacy));
            base.setViewVisibility(R.id.focus_content, View.GONE);
            base.setViewVisibility(R.id.focus_status, View.VISIBLE);
            manager.updateAppWidget(ids, base);
            return;
        }
        base.setViewVisibility(R.id.focus_content, View.VISIBLE);
        base.setViewVisibility(R.id.focus_status, View.GONE);
        base.setTextViewText(R.id.cat_title, day.format(DateTimeFormatter.ofPattern("MMMM")));
        var total = data.monthly().stream().map(WidgetSpendingInsights.Category::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean known = income != null && income.signum() > 0;
        String compact = "Set monthly income";
        base.setViewVisibility(R.id.income_prompt, known ? View.GONE : View.VISIBLE);
        base.setViewVisibility(R.id.income_metrics, known ? View.VISIBLE : View.GONE);
        base.setViewVisibility(R.id.income_bar, known ? View.VISIBLE : View.GONE);
        if (known) {
            var percent = total.movePointRight(2).divide(income, 1, RoundingMode.HALF_UP);
            var hundred = BigDecimal.valueOf(100);
            var left = hundred.subtract(percent);
            String spent = percent.stripTrailingZeros().toPlainString() + "%";
            base.setTextViewText(R.id.income_spent, spent);
            base.setTextViewText(R.id.income_left, left.abs().stripTrailingZeros().toPlainString() + "%");
            base.setTextViewText(R.id.income_left_label, left.signum() < 0 ? "over income" : "remaining");
            base.setTextColor(R.id.income_left, left.signum() < 0 ? 0xffff919b : 0xff95e1bc);
            base.setProgressBar(R.id.income_bar, 1000, percent.min(hundred).movePointRight(1).intValue(), false);
            compact = spent + " of income spent";
        }
        var chart = WidgetCategoryChart.from(data.monthly());
        base.setViewVisibility(R.id.cat_pie, chart == null ? View.GONE : View.VISIBLE);
        if (chart != null) base.setImageViewBitmap(R.id.cat_pie, chart.image());
        base.setTextViewText(R.id.cat_legend, chart == null ? "No spending detected" : chart.legend());
        for (int id : ids) {
            var opts = manager.getAppWidgetOptions(id);
            boolean landscape = ctx.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            int height = opts.getInt(landscape ? AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT : AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
            int width = opts.getInt(landscape ? AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH : AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH);
            var view = new RemoteViews(base);
            view.setViewVisibility(R.id.share_content, height >= 188 && width >= 190 ? View.VISIBLE : View.GONE);
            if ((height > 0 && height < 92) || (width > 0 && width < 180)) {
                view.setViewVisibility(R.id.focus_content, View.GONE);
                view.setViewVisibility(R.id.focus_status, View.VISIBLE);
                view.setTextViewText(R.id.focus_status, compact);
                view.setTextViewTextSize(R.id.focus_status, TypedValue.COMPLEX_UNIT_SP, 13);
                view.setViewPadding(R.id.widget_root, 8, 2, 8, 2);
            }
            manager.updateAppWidget(id, view);
        }
    }
}
