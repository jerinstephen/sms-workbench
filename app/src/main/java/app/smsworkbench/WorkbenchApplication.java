package app.smsworkbench;
import app.smsworkbench.core.logging.SafeLog;

import android.app.Application;
import android.util.Log;

public final class WorkbenchApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        SafeLog.sink = (context, type) -> Log.w("SmsWorkbench", context + ": " + type);
    }
}
