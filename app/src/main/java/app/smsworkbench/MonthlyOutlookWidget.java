package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

/**
 * Adaptive 4x3 Balance After Commitments widget (preserves existing MonthlyOutlookWidget placed instances
 * and user settings seamlessly across upgrades).
 */
public final class MonthlyOutlookWidget extends SpendingWidget {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        WidgetUpdater.update(context, WidgetType.PLAN_4X2);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int appWidgetId, Bundle newOptions) {
        WidgetUpdater.update(context, WidgetType.PLAN_4X2);
    }
}
