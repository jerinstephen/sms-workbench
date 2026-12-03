package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.Set;

/** Maps Plan (4x2), Coming Up (W4 4x2), and Payday Countdown (W9 2x1) states to RemoteViews. */
final class PlanWidgetRenderer {
    private PlanWidgetRenderer() {}

    static void updatePlanFamily(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.AllWidgetStates states,
            Set<WidgetType> filter
    ) {
        if (manager == null || states == null) return;
        ThemeTokens tokens = WidgetTheme.tokens(context);

        if (filter.contains(WidgetType.PLAN_4X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, MonthlyOutlookWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildPlan(context, states.plan(), tokens));
            }
        }

        if (filter.contains(WidgetType.COMING_UP_4X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, ComingUpWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildComingUp(context, states.comingUp(), tokens));
            }
        }

        if (filter.contains(WidgetType.PAYDAY_COUNTDOWN_2X1)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, PaydayCountdownWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildCountdown(context, states.countdown(), tokens));
            }
        }
    }

    static RemoteViews buildPlan(
            Context context,
            WidgetStateRepository.PlanState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_plan);
        String route = state.configured() ? WidgetType.ROUTE_PLAN : WidgetType.ROUTE_SET_PACE;
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.PLAN_4X2, route, WidgetType.PLAN_4X2.requestCode, null));

        views.setTextColor(R.id.plan_eyebrow, tokens.muted());
        if (state.configured()) {
            String dayUnit = state.daysLeft() == 1 ? "day" : "days";
            views.setTextViewText(R.id.plan_countdown, state.daysLeft() + " " + dayUnit + " · " + state.paydayDateLabel());
        } else {
            views.setTextViewText(R.id.plan_countdown, "Not set up");
        }
        views.setTextColor(R.id.plan_countdown, tokens.muted());

        var segs = new ArrayList<WidgetBitmaps.Segment>(3);
        if (state.billsPaise() > 0L) segs.add(new WidgetBitmaps.Segment(state.billsPaise(), WidgetTheme.lavenderColor(tokens)));
        if (state.freePaise() > 0L) segs.add(new WidgetBitmaps.Segment(state.freePaise(), WidgetTheme.okColor(tokens)));
        if (state.savedPaise() > 0L) segs.add(new WidgetBitmaps.Segment(state.savedPaise(), WidgetTheme.roseColor(tokens)));
        views.setImageViewBitmap(R.id.plan_stacked_bar,
            WidgetBitmaps.stackedBar(context, 220, 12, segs, false, tokens));

        boolean hidden = state.hidden();
        views.setTextViewText(R.id.plan_bills_label, "Bills " + WidgetStateRepository.formatMoney(state.billsPaise(), hidden));
        views.setTextColor(R.id.plan_bills_label, tokens.ink());
        views.setTextViewText(R.id.plan_free_label, "Free " + WidgetStateRepository.formatMoney(state.freePaise(), hidden));
        views.setTextColor(R.id.plan_free_label, tokens.ink());

        if (state.configured()) {
            views.setTextViewText(R.id.plan_pace_footer,
                WidgetStateRepository.formatMoney(state.dailyPacePaise(), hidden) + " a day");
        } else {
            views.setTextViewText(R.id.plan_pace_footer, "Set your payday");
        }
        views.setTextColor(R.id.plan_pace_footer, tokens.ink());

        if (state.nextBillSummary().isEmpty()) {
            views.setViewVisibility(R.id.plan_next_bill, View.GONE);
        } else {
            views.setViewVisibility(R.id.plan_next_bill, View.VISIBLE);
            views.setTextViewText(R.id.plan_next_bill, state.nextBillSummary());
            views.setTextColor(R.id.plan_next_bill,
                state.nextBillCovered() ? WidgetTheme.okColor(tokens) : WidgetTheme.amberText(tokens));
        }
        return views;
    }

    static RemoteViews buildComingUp(
            Context context,
            WidgetStateRepository.ComingUpState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_coming_up);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.COMING_UP_4X2, WidgetType.ROUTE_PLAN,
                WidgetType.COMING_UP_4X2.requestCode, null));

        views.setTextColor(R.id.coming_eyebrow, tokens.muted());
        views.setTextColor(R.id.coming_horizon, tokens.muted());

        if (!state.hasBills()) {
            views.setViewVisibility(R.id.coming_empty_box, View.VISIBLE);
            views.setTextColor(R.id.coming_empty_title, tokens.ink());
            views.setTextColor(R.id.coming_empty_sub, tokens.muted());
            views.setViewVisibility(R.id.coming_rows_container, View.GONE);
            views.setViewVisibility(R.id.coming_more_label, View.GONE);
            return views;
        }

        views.setViewVisibility(R.id.coming_empty_box, View.GONE);
        views.setViewVisibility(R.id.coming_rows_container, View.VISIBLE);
        var bills = state.bills();
        bindComingRow(views, bills, 0, state.hidden(), tokens, R.id.coming_row_1,
            R.id.coming_row_1_date, R.id.coming_row_1_title, R.id.coming_row_1_amount, R.id.coming_row_1_status);
        bindComingRow(views, bills, 1, state.hidden(), tokens, R.id.coming_row_2,
            R.id.coming_row_2_date, R.id.coming_row_2_title, R.id.coming_row_2_amount, R.id.coming_row_2_status);
        bindComingRow(views, bills, 2, state.hidden(), tokens, R.id.coming_row_3,
            R.id.coming_row_3_date, R.id.coming_row_3_title, R.id.coming_row_3_amount, R.id.coming_row_3_status);

        if (state.hiddenMoreCount() > 0) {
            views.setViewVisibility(R.id.coming_more_label, View.VISIBLE);
            views.setTextViewText(R.id.coming_more_label, "+" + state.hiddenMoreCount() + " more upcoming");
            views.setTextColor(R.id.coming_more_label, tokens.muted());
        } else {
            views.setViewVisibility(R.id.coming_more_label, View.GONE);
        }
        return views;
    }

    private static void bindComingRow(
            RemoteViews views,
            java.util.List<WidgetStateRepository.ComingUpRow> bills,
            int index,
            boolean hidden,
            ThemeTokens tokens,
            int rowId,
            int dateId,
            int titleId,
            int amountId,
            int statusId
    ) {
        if (index >= bills.size()) {
            views.setViewVisibility(rowId, View.GONE);
            return;
        }
        var row = bills.get(index);
        views.setViewVisibility(rowId, View.VISIBLE);
        views.setTextViewText(dateId, row.dateLabel());
        views.setTextColor(dateId, tokens.muted());
        views.setTextViewText(titleId, row.title());
        views.setTextColor(titleId, tokens.ink());
        views.setTextViewText(amountId, WidgetStateRepository.formatMoney(row.amountPaise(), hidden));
        views.setTextColor(amountId, tokens.ink());
        views.setTextViewText(statusId, row.covered() ? "✓" : "○");
        views.setTextColor(statusId, row.covered() ? WidgetTheme.okColor(tokens) : WidgetTheme.amberText(tokens));
    }

    static RemoteViews buildCountdown(
            Context context,
            WidgetStateRepository.CountdownState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_countdown);
        String route = state.configured() ? WidgetType.ROUTE_PLAN : WidgetType.ROUTE_SET_PACE;
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.PAYDAY_COUNTDOWN_2X1, route,
                WidgetType.PAYDAY_COUNTDOWN_2X1.requestCode, null));

        if (!state.configured()) {
            views.setTextViewText(R.id.countdown_days, "Set payday");
            views.setTextColor(R.id.countdown_days, tokens.ink());
            views.setTextViewText(R.id.countdown_sub, "Tap to set date");
            views.setTextColor(R.id.countdown_sub, tokens.muted());
            return views;
        }
        String dayWord = state.daysLeft() == 1 ? "day" : "days";
        views.setTextViewText(R.id.countdown_days, state.daysLeft() + " " + dayWord);
        views.setTextColor(R.id.countdown_days, tokens.ink());
        views.setTextViewText(R.id.countdown_sub, "to payday · " + state.paydayDateLabel());
        views.setTextColor(R.id.countdown_sub, tokens.muted());
        return views;
    }
}
