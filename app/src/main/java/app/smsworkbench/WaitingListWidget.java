package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;

/** W3 Waiting List 4x2 widget showing up to 2 cooling-off purchases with Skip / Bought actions. */
public final class WaitingListWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        WidgetUpdater.update(context, WidgetType.WAITING_LIST_4X2);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int appWidgetId, Bundle newOptions) {
        WidgetUpdater.update(context, WidgetType.WAITING_LIST_4X2);
    }
}
