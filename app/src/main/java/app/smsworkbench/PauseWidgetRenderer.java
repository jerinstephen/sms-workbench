package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Set;

/** Maps Pause, Waiting List (W3), and Saved by Waiting (W2) states to RemoteViews. */
final class PauseWidgetRenderer {
    private static final int RC_WAIT_ADD = 4401;
    private static final int RC_WAIT_ROW1_SKIP = 4402;
    private static final int RC_WAIT_ROW1_BOUGHT = 4403;
    private static final int RC_WAIT_ROW2_SKIP = 4404;
    private static final int RC_WAIT_ROW2_BOUGHT = 4405;

    private PauseWidgetRenderer() {}

    static void updatePauseFamily(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.AllWidgetStates states,
            Set<WidgetType> filter
    ) {
        if (manager == null || states == null) return;
        ThemeTokens tokens = WidgetTheme.tokens(context);

        if (filter.contains(WidgetType.PAUSE_2X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, PauseWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildPause(context));
            }
        }

        if (filter.contains(WidgetType.WAITING_LIST_4X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, WaitingListWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildWaitingList(context, states.waitingList(), tokens));
            }
        }

        if (filter.contains(WidgetType.SAVED_BY_WAITING_2X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, SavedByWaitingWidget.class);
            if (ids.length > 0) {
                manager.updateAppWidget(ids, buildSavedByWaiting(context, states.savedByWaiting(), tokens));
            }
        }
    }

    static RemoteViews buildPause(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pause);
        WidgetTheme.applyRoseSurface(views);
        views.setOnClickPendingIntent(R.id.widget_root,
            WidgetRenderer.deepLink(context, WidgetType.PAUSE_2X2, WidgetType.ROUTE_PAUSE,
                WidgetType.PAUSE_2X2.requestCode, null));
        return views;
    }

    static RemoteViews buildWaitingList(
            Context context,
            WidgetStateRepository.WaitingListState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_waiting_list);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.WAITING_LIST_4X2, WidgetType.ROUTE_WAITING,
                WidgetType.WAITING_LIST_4X2.requestCode, null));

        views.setTextViewText(R.id.wait_header,
            state.totalWaitingCount() > 0 ? "Waiting · " + state.totalWaitingCount() : "Waiting");
        views.setTextColor(R.id.wait_header, tokens.muted());
        views.setTextColor(R.id.wait_add_btn, WidgetTheme.roseColor(tokens));
        views.setOnClickPendingIntent(R.id.wait_add_btn,
            WidgetRenderer.deepLink(context, WidgetType.WAITING_LIST_4X2, WidgetType.ROUTE_PAUSE, RC_WAIT_ADD, null));

        var rows = state.rows();
        if (rows.isEmpty()) {
            views.setViewVisibility(R.id.wait_empty_box, View.VISIBLE);
            views.setTextColor(R.id.wait_empty_title, tokens.ink());
            views.setTextColor(R.id.wait_empty_sub, tokens.muted());
            views.setViewVisibility(R.id.wait_row_1, View.GONE);
            views.setViewVisibility(R.id.wait_divider, View.GONE);
            views.setViewVisibility(R.id.wait_row_2, View.GONE);
            views.setViewVisibility(R.id.wait_more_label, View.GONE);
            return views;
        }

        views.setViewVisibility(R.id.wait_empty_box, View.GONE);
        views.setViewVisibility(R.id.wait_row_1, View.VISIBLE);
        bindRow(context, views, rows.get(0), state.hidden(), tokens,
            R.id.wait_row_1_name, R.id.wait_row_1_sub, R.id.wait_row_1_skip, R.id.wait_row_1_bought,
            RC_WAIT_ROW1_SKIP, RC_WAIT_ROW1_BOUGHT);

        if (rows.size() > 1) {
            views.setViewVisibility(R.id.wait_divider, View.VISIBLE);
            views.setInt(R.id.wait_divider, "setBackgroundColor", tokens.divider());
            views.setViewVisibility(R.id.wait_row_2, View.VISIBLE);
            bindRow(context, views, rows.get(1), state.hidden(), tokens,
                R.id.wait_row_2_name, R.id.wait_row_2_sub, R.id.wait_row_2_skip, R.id.wait_row_2_bought,
                RC_WAIT_ROW2_SKIP, RC_WAIT_ROW2_BOUGHT);
        } else {
            views.setViewVisibility(R.id.wait_divider, View.GONE);
            views.setViewVisibility(R.id.wait_row_2, View.GONE);
        }

        if (state.extraCount() > 0) {
            views.setViewVisibility(R.id.wait_more_label, View.VISIBLE);
            views.setTextViewText(R.id.wait_more_label, "+" + state.extraCount() + " more waiting");
            views.setTextColor(R.id.wait_more_label, tokens.muted());
        } else {
            views.setViewVisibility(R.id.wait_more_label, View.GONE);
        }
        return views;
    }

    private static void bindRow(
            Context context,
            RemoteViews views,
            WidgetStateRepository.WaitingRow row,
            boolean hidden,
            ThemeTokens tokens,
            int nameId,
            int subId,
            int skipId,
            int boughtId,
            int rcSkip,
            int rcBought
    ) {
        views.setTextViewText(nameId, row.name());
        views.setTextColor(nameId, tokens.ink());
        views.setTextViewText(subId, WidgetStateRepository.formatMoney(row.amountPaise(), hidden) + " · " + row.countdownText());
        views.setTextColor(subId, tokens.muted());
        views.setTextColor(skipId, WidgetTheme.okColor(tokens));
        views.setTextColor(boughtId, tokens.muted());

        views.setOnClickPendingIntent(skipId,
            WidgetRenderer.actionBroadcast(context, WidgetActionReceiver.ACTION_WAIT_SKIP,
                "wait_skip_" + row.id(), rcSkip, null, null, null, row.id(), 0L, null));
        views.setOnClickPendingIntent(boughtId,
            WidgetRenderer.actionBroadcast(context, WidgetActionReceiver.ACTION_WAIT_BOUGHT,
                "wait_bought_" + row.id(), rcBought, null, null, null, row.id(), 0L, null));
    }

    static RemoteViews buildSavedByWaiting(
            Context context,
            WidgetStateRepository.SavedByWaitingState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_saved_waiting);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.SAVED_BY_WAITING_2X2, WidgetType.ROUTE_INSIGHTS,
                WidgetType.SAVED_BY_WAITING_2X2.requestCode, null));

        views.setTextColor(R.id.saved_eyebrow, tokens.muted());
        views.setTextViewText(R.id.saved_amount, WidgetStateRepository.formatMoney(state.savedPaise(), state.hidden()));
        views.setTextColor(R.id.saved_amount, WidgetTheme.okColor(tokens));

        if (state.skippedCount() > 0) {
            String unit = state.skippedCount() == 1 ? " thing skipped" : " things skipped";
            String caption = state.skippedCount() + unit
                + (state.sinceDateLabel().isEmpty() ? "" : "\nsince " + state.sinceDateLabel());
            views.setTextViewText(R.id.saved_caption, caption);
        } else {
            views.setTextViewText(R.id.saved_caption, "Pause items before\nbuying to save");
        }
        views.setTextColor(R.id.saved_caption, tokens.muted());
        return views;
    }
}
