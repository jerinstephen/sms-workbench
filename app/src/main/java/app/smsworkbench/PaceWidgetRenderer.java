package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Set;

/** Maps PaceState -> RemoteViews for Pace 4x2 (compact + wide), Pace Ring 2x2, and Quick Pace 4x1. */
final class PaceWidgetRenderer {
    private static final int RC_PACE_PAUSE = 4201;
    private static final int RC_PACE_NEEDS_YOU = 4202;
    private static final int RC_PACE_SET_PACE = 4203;
    private static final int RC_QUICK_PAUSE = 4204;

    private PaceWidgetRenderer() {}

    static void updatePaceFamily(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.AllWidgetStates states,
            Set<WidgetType> filter
    ) {
        if (manager == null || states == null) return;
        ThemeTokens tokens = WidgetTheme.tokens(context);
        var pace = states.pace();

        if (filter.contains(WidgetType.PACE_4X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, PaydayWidget.class);
            if (ids.length > 0) {
                WidgetRenderer.publishResponsive(manager, ids, compact ->
                    compact
                        ? buildPaceRing(context, pace, tokens, WidgetType.PACE_4X2)
                        : buildPaceWide(context, pace, tokens)
                );
            }
        }

        if (filter.contains(WidgetType.PACE_RING_2X2)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, PaceRingWidget.class);
            if (ids.length > 0) {
                RemoteViews rv = buildPaceRing(context, pace, tokens, WidgetType.PACE_RING_2X2);
                manager.updateAppWidget(ids, rv);
            }
        }

        if (filter.contains(WidgetType.QUICK_PACE_4X1)) {
            int[] ids = WidgetUpdater.widgetIds(manager, context, QuickPaceWidget.class);
            if (ids.length > 0) {
                RemoteViews rv = buildQuickPace(context, pace, tokens);
                manager.updateAppWidget(ids, rv);
            }
        }
    }

    static RemoteViews buildPaceWide(Context context, WidgetStateRepository.PaceState pace, ThemeTokens tokens) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pace_wide);
        PendingIntent bodyTap = WidgetRenderer.deepLink(context, WidgetType.PACE_4X2, WidgetType.ROUTE_TODAY,
            WidgetType.PACE_4X2.requestCode, null);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens, bodyTap);

        boolean notSetUp = pace.status() == WidgetStateRepository.PaceStatus.NOT_SET_UP;
        boolean pastPace = pace.status() == WidgetStateRepository.PaceStatus.PAST_PACE;
        boolean needsYou = pace.status() == WidgetStateRepository.PaceStatus.NEEDS_YOU;

        views.setImageViewBitmap(R.id.pace_ring_image,
            WidgetBitmaps.paceRing(context, 100, pace.progressRatio(), pastPace, notSetUp, tokens));

        views.setTextColor(R.id.pace_eyebrow, tokens.muted());

        if (notSetUp) {
            views.setTextViewText(R.id.pace_ring_amount, "—");
            views.setTextColor(R.id.pace_ring_amount, tokens.muted());
            views.setViewVisibility(R.id.pace_ring_sub, View.GONE);

            views.setTextViewText(R.id.pace_headline, "Set your pace");
            views.setTextColor(R.id.pace_headline, tokens.ink());
            views.setViewVisibility(R.id.pace_spent_inline, View.GONE);

            views.setViewVisibility(R.id.pace_status_note, View.VISIBLE);
            views.setTextViewText(R.id.pace_status_note, "Takes about a minute");
            views.setTextColor(R.id.pace_status_note, tokens.muted());

            views.setInt(R.id.pace_cta_button, "setBackgroundResource", R.drawable.widget_btn_rose);
            views.setViewVisibility(R.id.pace_cta_icon, View.GONE);
            views.setTextViewText(R.id.pace_cta_text, "Set Payday");
            views.setTextColor(R.id.pace_cta_text, WidgetTheme.onRoseColor(tokens));
            views.setOnClickPendingIntent(R.id.pace_cta_button,
                WidgetRenderer.deepLink(context, WidgetType.PACE_4X2, WidgetType.ROUTE_SET_PACE, RC_PACE_SET_PACE, null));
            return views;
        }

        boolean hidden = pace.hidden();
        views.setViewVisibility(R.id.pace_ring_sub, View.VISIBLE);
        if (pastPace) {
            views.setTextViewText(R.id.pace_ring_amount, WidgetStateRepository.formatMoney(pace.overTodayPaise(), hidden));
            views.setTextColor(R.id.pace_ring_amount, WidgetTheme.amberText(tokens));
            views.setTextViewText(R.id.pace_ring_sub, "past pace");
        } else {
            long displayLeft = Math.max(0L, pace.leftTodayPaise());
            views.setTextViewText(R.id.pace_ring_amount, WidgetStateRepository.formatMoney(displayLeft, hidden));
            views.setTextColor(R.id.pace_ring_amount, tokens.ink());
            views.setTextViewText(R.id.pace_ring_sub, "left");
        }
        views.setTextColor(R.id.pace_ring_sub, tokens.muted());

        views.setTextViewText(R.id.pace_headline, WidgetStateRepository.formatMoney(pace.dailyPacePaise(), hidden));
        views.setTextColor(R.id.pace_headline, tokens.ink());
        views.setViewVisibility(R.id.pace_spent_inline, View.VISIBLE);
        views.setTextViewText(R.id.pace_spent_inline,
            "· " + WidgetStateRepository.formatMoney(pace.spentTodayPaise(), hidden) + " spent");
        views.setTextColor(R.id.pace_spent_inline, tokens.muted());

        if (pastPace) {
            views.setViewVisibility(R.id.pace_status_note, View.VISIBLE);
            views.setTextViewText(R.id.pace_status_note, "Tomorrow resets.");
            views.setTextColor(R.id.pace_status_note, tokens.muted());
        } else {
            views.setViewVisibility(R.id.pace_status_note, View.GONE);
        }

        if (needsYou) {
            views.setInt(R.id.pace_cta_button, "setBackgroundResource", R.drawable.widget_btn_solid_amber);
            views.setViewVisibility(R.id.pace_cta_icon, View.GONE);
            views.setTextViewText(R.id.pace_cta_text, pace.needsYouButtonLabel());
            views.setTextColor(R.id.pace_cta_text, WidgetTheme.DARK_ON_ACCENT);
            views.setOnClickPendingIntent(R.id.pace_cta_button,
                WidgetRenderer.deepLink(context, WidgetType.PACE_4X2, WidgetType.ROUTE_NEEDS_YOU, RC_PACE_NEEDS_YOU, null));
        } else {
            views.setInt(R.id.pace_cta_button, "setBackgroundResource", R.drawable.widget_btn_rose);
            views.setViewVisibility(R.id.pace_cta_icon, View.VISIBLE);
            views.setTextViewText(R.id.pace_cta_text, "Pause Before Buying");
            views.setTextColor(R.id.pace_cta_text, WidgetTheme.onRoseColor(tokens));
            views.setOnClickPendingIntent(R.id.pace_cta_button,
                WidgetRenderer.deepLink(context, WidgetType.PACE_4X2, WidgetType.ROUTE_PAUSE, RC_PACE_PAUSE, null));
        }
        return views;
    }

    static RemoteViews buildPaceRing(
            Context context,
            WidgetStateRepository.PaceState pace,
            ThemeTokens tokens,
            WidgetType targetType
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_pace_ring);
        PendingIntent bodyTap = WidgetRenderer.deepLink(context, targetType, WidgetType.ROUTE_TODAY, targetType.requestCode, null);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens, bodyTap);

        boolean notSetUp = pace.status() == WidgetStateRepository.PaceStatus.NOT_SET_UP;
        boolean pastPace = pace.status() == WidgetStateRepository.PaceStatus.PAST_PACE;
        views.setImageViewBitmap(R.id.pace_ring_image,
            WidgetBitmaps.paceRing(context, 112, pace.progressRatio(), pastPace, notSetUp, tokens));

        views.setTextColor(R.id.pace_ring_sub, tokens.muted());
        if (notSetUp) {
            views.setTextViewText(R.id.pace_ring_amount, "—");
            views.setTextColor(R.id.pace_ring_amount, tokens.muted());
            views.setTextViewText(R.id.pace_ring_sub, "Set pace");
        } else if (pastPace) {
            views.setTextViewText(R.id.pace_ring_amount, WidgetStateRepository.formatMoney(pace.overTodayPaise(), pace.hidden()));
            views.setTextColor(R.id.pace_ring_amount, WidgetTheme.amberText(tokens));
            views.setTextViewText(R.id.pace_ring_sub, "past pace");
        } else {
            long displayLeft = Math.max(0L, pace.leftTodayPaise());
            views.setTextViewText(R.id.pace_ring_amount, WidgetStateRepository.formatMoney(displayLeft, pace.hidden()));
            views.setTextColor(R.id.pace_ring_amount, tokens.ink());
            views.setTextViewText(R.id.pace_ring_sub, "left today");
        }
        return views;
    }

    static RemoteViews buildQuickPace(Context context, WidgetStateRepository.PaceState pace, ThemeTokens tokens) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_quick_pace);
        PendingIntent bodyTap = WidgetRenderer.deepLink(context, WidgetType.QUICK_PACE_4X1, WidgetType.ROUTE_TODAY,
            WidgetType.QUICK_PACE_4X1.requestCode, null);
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens, bodyTap);

        boolean notSetUp = pace.status() == WidgetStateRepository.PaceStatus.NOT_SET_UP;
        boolean pastPace = pace.status() == WidgetStateRepository.PaceStatus.PAST_PACE;
        views.setImageViewBitmap(R.id.quick_ring_image,
            WidgetBitmaps.paceRing(context, 42, pace.progressRatio(), pastPace, notSetUp, tokens));

        if (notSetUp) {
            views.setTextViewText(R.id.quick_headline, "Set your pace");
            views.setTextColor(R.id.quick_headline, tokens.ink());
        } else if (pastPace) {
            views.setTextViewText(R.id.quick_headline,
                WidgetStateRepository.formatMoney(pace.overTodayPaise(), pace.hidden()) + " past pace");
            views.setTextColor(R.id.quick_headline, WidgetTheme.amberText(tokens));
        } else {
            long displayLeft = Math.max(0L, pace.leftTodayPaise());
            views.setTextViewText(R.id.quick_headline,
                WidgetStateRepository.formatMoney(displayLeft, pace.hidden()) + " left today");
            views.setTextColor(R.id.quick_headline, tokens.ink());
        }

        views.setTextViewText(R.id.quick_subtitle, pace.quickSubtitle());
        views.setTextColor(R.id.quick_subtitle, tokens.muted());
        views.setOnClickPendingIntent(R.id.quick_pause_btn,
            WidgetRenderer.deepLink(context, WidgetType.QUICK_PACE_4X1, WidgetType.ROUTE_PAUSE, RC_QUICK_PAUSE, null));
        return views;
    }
}
