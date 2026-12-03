package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

/** Plan 4x2 widget showing Bills / Free / Savings allocation until payday (replaces MonthlyOutlookWidget). */
public final class MonthlyOutlookWidget extends SpendingWidget {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        WidgetUpdater.update(context, WidgetType.PLAN_4X2);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int appWidgetId, Bundle newOptions) {
        WidgetUpdater.update(context, WidgetType.PLAN_4X2);
    }
}
