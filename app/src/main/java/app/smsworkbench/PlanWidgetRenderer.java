package app.smsworkbench;
import app.smsworkbench.core.format.MoneyFormat;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;

/** Maps Balance After Commitments (expanded + compact), Coming Up (W4 4x2), and Payday Countdown (W9 2x1) states to RemoteViews. */
final class PlanWidgetRenderer {
    private static final int RC_PLAN_DEDUCTIONS = 4210;
    private static final int RC_PLAN_REFRESH = 4211;
    private static final DateTimeFormatter TIME_HM = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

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
            updateBalanceWidget(context, manager, states.commitments(), tokens);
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

    static void updateBalanceWidget(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.BalanceAfterCommitmentsState state
    ) {
        updateBalanceWidget(context, manager, state, WidgetTheme.tokens(context));
    }

    static void updateBalanceWidget(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.BalanceAfterCommitmentsState state,
            ThemeTokens tokens
    ) {
        if (manager == null || state == null) return;
        int[] ids = WidgetUpdater.widgetIds(manager, context, MonthlyOutlookWidget.class);
        if (ids.length == 0) return;

        if (Build.VERSION.SDK_INT >= 31) {
            RemoteViews compact = buildBalanceCompact(context, state, tokens);
            RemoteViews expanded = buildBalanceExpanded(context, state, tokens);
            var map = new LinkedHashMap<SizeF, RemoteViews>(4);
            map.put(new SizeF(110f, 90f), compact);
            map.put(new SizeF(250f, 110f), compact);
            map.put(new SizeF(250f, 195f), compact);
            map.put(new SizeF(250f, 245f), expanded);
            manager.updateAppWidget(ids, new RemoteViews(map));
            return;
        }
        for (int id : ids) {
            Bundle opts = manager.getAppWidgetOptions(id);
            int minW = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250) : 250;
            int minH = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 245) : 245;
            boolean compact = minW < 230 || minH < 235;
            manager.updateAppWidget(id, compact ? buildBalanceCompact(context, state, tokens) : buildBalanceExpanded(context, state, tokens));
        }
    }

    static RemoteViews buildBalanceExpanded(
            Context context,
            WidgetStateRepository.BalanceAfterCommitmentsState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_plan);
        PendingIntent openDeductions = WidgetRenderer.deepLink(
            context, WidgetType.PLAN_4X2, WidgetType.ROUTE_DEDUCTIONS, RC_PLAN_DEDUCTIONS, null);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens, openDeductions);

        PendingIntent refreshTap = PendingIntent.getBroadcast(
            context,
            RC_PLAN_REFRESH,
            new Intent(context, WidgetActionReceiver.class)
                .setAction(WidgetActionReceiver.ACTION_REFRESH_COMMITMENTS),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        views.setOnClickPendingIntent(R.id.plan_refresh_btn, refreshTap);
        views.setOnClickPendingIntent(R.id.plan_view_deductions_btn, openDeductions);

        views.setInt(R.id.plan_refresh_label, "setBackgroundResource", WidgetTheme.chipDrawable(context, tokens));
        views.setTextColor(R.id.plan_refresh_label, tokens.ink());
        views.setTextColor(R.id.plan_app_title, tokens.muted());
        views.setTextColor(R.id.plan_eyebrow, tokens.ink());
        views.setTextColor(R.id.plan_view_deductions_label, WidgetTheme.roseColor(tokens));

        boolean hidden = state.hidden();
        if (hidden) {
            views.setTextViewText(R.id.plan_hero_balance, WidgetStateRepository.MASKED);
            views.setTextColor(R.id.plan_hero_balance, tokens.ink());
            views.setTextViewText(R.id.plan_hero_sub, "Amounts Hidden In Workbench Privacy");
            views.setTextColor(R.id.plan_hero_sub, tokens.muted());
        } else if (!state.hasBankBalance()) {
            views.setTextViewText(R.id.plan_hero_balance, "—");
            views.setTextColor(R.id.plan_hero_balance, WidgetTheme.amberText(tokens));
            views.setTextViewText(R.id.plan_hero_sub, "Balance Not Reported Yet");
            views.setTextColor(R.id.plan_hero_sub, WidgetTheme.amberText(tokens));
        } else {
            views.setTextViewText(R.id.plan_hero_balance, MoneyFormat.wholePaise(state.availablePaise()));
            views.setTextColor(R.id.plan_hero_balance, state.shortfall() ? WidgetTheme.amberText(tokens) : tokens.ink());
            views.setTextViewText(R.id.plan_hero_sub, state.shortfall() ? "Shortfall After Unpaid Bills" : "Available After Unpaid Bills");
            views.setTextColor(R.id.plan_hero_sub, state.shortfall() ? WidgetTheme.amberText(tokens) : tokens.muted());
        }

        views.setTextColor(R.id.plan_row_bank_label, tokens.muted());
        views.setTextColor(R.id.plan_row_emi_label, tokens.muted());
        views.setTextColor(R.id.plan_row_card_label, tokens.muted());
        views.setTextColor(R.id.plan_row_util_label, tokens.muted());
        views.setTextColor(R.id.plan_row_sub_label, tokens.muted());

        String bankVal = hidden ? WidgetStateRepository.MASKED
            : (!state.hasBankBalance() ? "—" : MoneyFormat.wholePaise(state.bankBalancePaise()));
        views.setTextViewText(R.id.plan_row_bank_val, bankVal);
        views.setTextColor(R.id.plan_row_bank_val, !hidden && !state.hasBankBalance() ? WidgetTheme.amberText(tokens) : tokens.ink());

        bindDeductionValue(views, R.id.plan_row_emi_val, state.emiLoanPaise(), hidden, tokens);
        bindDeductionValue(views, R.id.plan_row_card_val, state.cardOutstandingPaise(), hidden, tokens);
        bindDeductionValue(views, R.id.plan_row_util_val, state.utilitiesPaise(), hidden, tokens);
        bindDeductionValue(views, R.id.plan_row_sub_val, state.subscriptionsPaise(), hidden, tokens);

        views.setTextViewText(R.id.plan_updated_text, formatUpdatedText(state));
        views.setTextColor(R.id.plan_updated_text, state.refreshFailed() ? WidgetTheme.amberText(tokens) : tokens.muted());
        return views;
    }

    static RemoteViews buildBalanceCompact(
            Context context,
            WidgetStateRepository.BalanceAfterCommitmentsState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_plan_compact);
        PendingIntent openDeductions = WidgetRenderer.deepLink(
            context, WidgetType.PLAN_4X2, WidgetType.ROUTE_DEDUCTIONS, RC_PLAN_DEDUCTIONS, null);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens, openDeductions);
        views.setOnClickPendingIntent(R.id.plan_view_deductions_btn, openDeductions);

        views.setTextColor(R.id.plan_compact_eyebrow, tokens.muted());
        views.setTextColor(R.id.plan_view_deductions_label, WidgetTheme.roseColor(tokens));

        if (state.hidden()) {
            views.setTextViewText(R.id.plan_compact_hero, WidgetStateRepository.MASKED);
            views.setTextColor(R.id.plan_compact_hero, tokens.ink());
            views.setTextViewText(R.id.plan_compact_updated, "Amounts Hidden");
            views.setTextColor(R.id.plan_compact_updated, tokens.muted());
        } else if (!state.hasBankBalance()) {
            views.setTextViewText(R.id.plan_compact_hero, "—");
            views.setTextColor(R.id.plan_compact_hero, WidgetTheme.amberText(tokens));
            views.setTextViewText(R.id.plan_compact_updated, "Balance Not Reported");
            views.setTextColor(R.id.plan_compact_updated, WidgetTheme.amberText(tokens));
        } else {
            views.setTextViewText(R.id.plan_compact_hero, MoneyFormat.wholePaise(state.availablePaise()));
            views.setTextColor(R.id.plan_compact_hero, state.shortfall() ? WidgetTheme.amberText(tokens) : tokens.ink());
            views.setTextViewText(R.id.plan_compact_updated, formatUpdatedText(state));
            views.setTextColor(R.id.plan_compact_updated, state.refreshFailed() ? WidgetTheme.amberText(tokens) : tokens.muted());
        }
        return views;
    }

    private static void bindDeductionValue(
            RemoteViews views,
            int viewId,
            long paise,
            boolean hidden,
            ThemeTokens tokens
    ) {
        if (hidden) {
            views.setTextViewText(viewId, WidgetStateRepository.MASKED);
        } else if (paise <= 0L) {
            views.setTextViewText(viewId, MoneyFormat.wholePaise(0L));
        } else {
            views.setTextViewText(viewId, "−" + MoneyFormat.wholePaise(paise));
        }
        views.setTextColor(viewId, tokens.ink());
    }

    private static String formatUpdatedText(WidgetStateRepository.BalanceAfterCommitmentsState state) {
        if (state.updatedAtMs() <= 0L) {
            return "Updated From SMS";
        }
        String timeStr = TIME_HM.format(Instant.ofEpochMilli(state.updatedAtMs()).atZone(ZoneId.systemDefault()));
        if (state.refreshFailed()) {
            return "Saved · " + timeStr;
        }
        return "Updated From SMS · " + timeStr;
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
