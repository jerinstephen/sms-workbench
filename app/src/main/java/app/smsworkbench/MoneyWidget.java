package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

public final class MoneyWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        WidgetUpdater.updateAll(context);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        WidgetUpdater.updateAll(context);
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("money_widget", Context.MODE_PRIVATE);
    }

    static MoneyWidgetState.Settings settings(Context context, int id) {
        var prefs = prefs(context);
        return new MoneyWidgetState.Settings(prefs.getString("card:" + id, ""),
            prefs.getLong("plan:" + id, 0), prefs.getInt("close:" + id, 0),
            prefs.getLong("alert:" + id, MoneyWidgetState.Settings.DEFAULT_ALERT_PAISE));
    }

    @Override public void onDeleted(Context context, int[] ids) {
        var edit = prefs(context).edit();
        for (int id : ids) edit.remove("card:" + id).remove("plan:" + id).remove("close:" + id).remove("alert:" + id);
        edit.apply();
        AppTasks.execute(() -> WidgetStateLoader.forgetMoney(ids));
    }
}
