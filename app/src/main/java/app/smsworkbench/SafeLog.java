package app.smsworkbench;

import android.util.Log;

/** Contexts must be fixed developer tags; no exception messages, stack traces or user values. */
final class SafeLog {
    static void failure(String context, Throwable error) {
        Log.w("SmsWorkbench", context + ": " + error.getClass().getSimpleName());
    }
}
