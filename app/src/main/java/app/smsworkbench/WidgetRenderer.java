package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.SizeF;
import android.widget.RemoteViews;

import java.util.LinkedHashMap;
import java.util.function.Function;

/** Shared RemoteViews rendering, responsive layout mapping, and explicit PendingIntent helpers. */
final class WidgetRenderer {
    static final String ACTION_WIDGET_LINK = "app.smsworkbench.ACTION_WIDGET_LINK";
    static final String EXTRA_WIDGET_ROUTE = "widget_route";
    static final String EXTRA_WIDGET_FP = "widget_fp";

    private WidgetRenderer() {}

    static PendingIntent deepLink(Context context, WidgetType type, String route, int requestCode, String extraFp) {
        Uri.Builder uri = new Uri.Builder()
            .scheme("workbench")
            .authority("widget")
            .appendPath(route);
        if (extraFp != null && !extraFp.isEmpty()) {
            uri.appendQueryParameter("fp", extraFp);
        }
        Intent intent = new Intent(context, MainActivity.class)
            .setAction(ACTION_WIDGET_LINK)
            .setData(uri.build())
            .putExtra(EXTRA_WIDGET_ROUTE, route)
            .putExtra(EXTRA_WIDGET_FP, extraFp == null ? "" : extraFp)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int code = requestCode > 0 ? requestCode : type.requestCode;
        return PendingIntent.getActivity(context, code, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent activityLink(Context context, Class<?> activityClass, String route, int requestCode, int appWidgetId) {
        Uri uri = new Uri.Builder()
            .scheme("workbench")
            .authority("widget")
            .appendPath(route)
            .appendQueryParameter("id", Integer.toString(appWidgetId))
            .build();
        Intent intent = new Intent(context, activityClass)
            .setAction(ACTION_WIDGET_LINK)
            .setData(uri)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent actionBroadcast(
            Context context,
            String action,
            String uniqueSegment,
            int requestCode,
            String fp,
            String pairFp,
            String kind,
            String id,
            long amountPaise,
            String label
    ) {
        Uri uri = new Uri.Builder()
            .scheme("workbench")
            .authority("widget_action")
            .appendPath(uniqueSegment == null || uniqueSegment.isEmpty() ? "act" : uniqueSegment)
            .build();
        Intent intent = new Intent(context, WidgetActionReceiver.class)
            .setAction(action)
            .setData(uri);
        if (fp != null) intent.putExtra(WidgetActionReceiver.EXTRA_FP, fp);
        if (pairFp != null) intent.putExtra(WidgetActionReceiver.EXTRA_PAIR_FP, pairFp);
        if (kind != null) intent.putExtra(WidgetActionReceiver.EXTRA_KIND, kind);
        if (id != null) intent.putExtra(WidgetActionReceiver.EXTRA_ID, id);
        if (amountPaise > 0L) intent.putExtra(WidgetActionReceiver.EXTRA_AMOUNT_PAISE, amountPaise);
        if (label != null) intent.putExtra(WidgetActionReceiver.EXTRA_LABEL, label);
        if (GateActivity.pinEnabled(context)) {
            intent.setClass(context, WidgetActionActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return PendingIntent.getActivity(context, requestCode, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        }
        return PendingIntent.getBroadcast(context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Updates placed widget IDs with compact/wide adaptive RemoteViews (SizeF on API 31+, options on older OS). */
    static void publishResponsive(AppWidgetManager manager, int[] widgetIds, Function<Boolean, RemoteViews> builder) {
        if (manager == null || widgetIds == null || widgetIds.length == 0) return;
        if (Build.VERSION.SDK_INT >= 31) {
            RemoteViews compact = builder.apply(true);
            RemoteViews wide = builder.apply(false);
            var map = new LinkedHashMap<SizeF, RemoteViews>(2);
            map.put(new SizeF(130f, 90f), compact);
            map.put(new SizeF(240f, 100f), wide);
            RemoteViews responsive = new RemoteViews(map);
            manager.updateAppWidget(widgetIds, responsive);
            return;
        }
        for (int id : widgetIds) {
            Bundle opts = manager.getAppWidgetOptions(id);
            int minWidthDp = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250) : 250;
            boolean compact = minWidthDp < 220;
            manager.updateAppWidget(id, builder.apply(compact));
        }
    }

    static void applyStandardSurfaceAndTap(Context context, RemoteViews views, ThemeTokens tokens, PendingIntent bodyTap) {
        WidgetTheme.applySurface(context, views, tokens);
        views.setOnClickPendingIntent(R.id.widget_root, bodyTap);
    }
}
