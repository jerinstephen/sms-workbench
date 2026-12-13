package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

public final class CreditCardWidget extends SpendingWidget {
    static final String OPEN = "app.smsworkbench.OPEN_CREDIT_CARD_WIDGET";

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        WidgetUpdater.ensureScheduled(context);
        SpendingWidget.refreshLegacyOnMain(context);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        WidgetUpdater.ensureScheduled(context);
        SpendingWidget.refreshLegacyOnMain(context);
    }
}
