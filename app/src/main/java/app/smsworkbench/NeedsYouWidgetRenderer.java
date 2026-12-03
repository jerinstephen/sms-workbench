package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Set;

/** Maps NeedsYouState -> RemoteViews for W7 Needs You 4x1 (amber actionable vs calm settled state). */
final class NeedsYouWidgetRenderer {
    private static final int RC_PRIMARY = 4301;
    private static final int RC_SECONDARY = 4302;

    private NeedsYouWidgetRenderer() {}

    static void updateNeedsYou(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.AllWidgetStates states,
            Set<WidgetType> filter
    ) {
        if (manager == null || states == null || !filter.contains(WidgetType.NEEDS_YOU_4X1)) return;
        int[] ids = WidgetUpdater.widgetIds(manager, context, NeedsYouWidget.class);
        if (ids.length == 0) return;

        ThemeTokens tokens = WidgetTheme.tokens(context);
        manager.updateAppWidget(ids, buildNeedsYou(context, states.needsYou(), tokens));
    }

    static RemoteViews buildNeedsYou(
            Context context,
            WidgetStateRepository.NeedsYouState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_needs_you);

        if (!state.hasItem()) {
            WidgetTheme.applySurface(context, views, tokens);
            views.setOnClickPendingIntent(R.id.widget_root,
                WidgetRenderer.deepLink(context, WidgetType.NEEDS_YOU_4X1, WidgetType.ROUTE_TODAY,
                    WidgetType.NEEDS_YOU_4X1.requestCode, null));
            views.setTextViewText(R.id.needs_you_title, "Nothing needs you ✓");
            views.setTextColor(R.id.needs_you_title, WidgetTheme.okColor(tokens));
            views.setTextViewText(R.id.needs_you_subtitle, "Everything looks settled");
            views.setTextColor(R.id.needs_you_subtitle, tokens.muted());
            views.setViewVisibility(R.id.needs_you_actions, View.GONE);
            return views;
        }

        WidgetTheme.applyAttentionSurface(context, views, tokens);
        PendingIntent bodyTap = WidgetRenderer.deepLink(context, WidgetType.NEEDS_YOU_4X1,
            WidgetType.ROUTE_NEEDS_YOU, WidgetType.NEEDS_YOU_4X1.requestCode, state.debitFingerprint());
        views.setOnClickPendingIntent(R.id.widget_root, bodyTap);

        views.setTextViewText(R.id.needs_you_title, state.title());
        views.setTextColor(R.id.needs_you_title, tokens.ink());
        views.setTextViewText(R.id.needs_you_subtitle, state.detail());
        views.setTextColor(R.id.needs_you_subtitle, tokens.muted());

        views.setViewVisibility(R.id.needs_you_actions, View.VISIBLE);
        views.setInt(R.id.needs_you_primary, "setBackgroundResource", R.drawable.widget_btn_rose);
        views.setTextViewText(R.id.needs_you_primary, state.primaryLabel());
        views.setTextColor(R.id.needs_you_primary, WidgetTheme.onRoseColor(tokens));
        views.setOnClickPendingIntent(R.id.needs_you_primary,
            WidgetRenderer.actionBroadcast(context, WidgetActionReceiver.ACTION_NEEDS_YOU_PRIMARY,
                "needs_primary_" + state.debitFingerprint(), RC_PRIMARY,
                state.debitFingerprint(), state.creditFingerprint(), state.kind(), null, 0L, null));

        views.setInt(R.id.needs_you_secondary, "setBackgroundResource", WidgetTheme.chipDrawable(context, tokens));
        views.setTextViewText(R.id.needs_you_secondary, state.secondaryLabel());
        views.setTextColor(R.id.needs_you_secondary, tokens.ink());
        views.setOnClickPendingIntent(R.id.needs_you_secondary,
            WidgetRenderer.actionBroadcast(context, WidgetActionReceiver.ACTION_NEEDS_YOU_SECONDARY,
                "needs_secondary_" + state.debitFingerprint(), RC_SECONDARY,
                state.debitFingerprint(), state.creditFingerprint(), state.kind(), null, 0L, null));
        return views;
    }
}
