package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

/** W6 Category Limit 2x2 widget showing remaining category limit and progress bar. */
public final class CategoryBudgetWidget extends SpendingWidget {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        WidgetUpdater.update(context, WidgetType.CATEGORY_LIMIT_2X2);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int appWidgetId, Bundle newOptions) {
        WidgetUpdater.update(context, WidgetType.CATEGORY_LIMIT_2X2);
    }

    @Override public void onDeleted(Context context, int[] appWidgetIds) {
        if (appWidgetIds != null) {
            for (int id : appWidgetIds) {
                WidgetPrivacy.removeCategoryForWidget(context, id);
            }
        }
        super.onDeleted(context, appWidgetIds);
    }
}
