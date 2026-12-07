package app.smsworkbench;

import android.content.*;
import android.util.Base64;
import app.smsworkbench.core.security.PinHash;

/** Synthetic-only checks use a separate preference file, preserving the user's app lock. */
public final class PinRegressionReceiver extends BroadcastReceiver {
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    @Override public void onReceive(Context context, Intent intent) {
        var pending = goAsync();
        AppTasks.execute(() -> {
            var test = new ContextWrapper(context) {
                @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                    return super.getSharedPreferences(name.equals("app_lock") ? "review_pin_lock" : name, mode);
                }
            };
            try {
                var prefs = test.getSharedPreferences("app_lock", 0);
                if (intent.getBooleanExtra("after_restart", false)) {
                    check(PinSecurity.verify(test, "123456", true) == PinSecurity.Result.WAIT, "Force-stop does not reset throttle");
                    check(prefs.contains("verifier"), "Throttled removal preserves verifier");
                    android.util.Log.i("SmsWorkbenchReview", "PASS persisted PIN throttle after process restart");
                    return;
                }
                prefs.edit().clear().commit();
                byte[] salt = new byte[16];
                String verifier = Base64.encodeToString(java.nio.ByteBuffer.allocate(48).put(salt)
                    .put(PinHash.hash("123456", salt)).array(), Base64.NO_WRAP);
                prefs.edit().putString("verifier", verifier).putInt("pin_length", 6).commit();
                check(PinSecurity.verify(test, "654321", true) == PinSecurity.Result.INCORRECT, "Removal verifies current PIN");
                check(prefs.contains("verifier"), "Wrong PIN cannot remove lock");
                check(PinSecurity.verify(test, "123456", false) == PinSecurity.Result.ACCEPTED, "Legacy verifier unlocks");
                check(prefs.getInt("failures", 0) == 0, "Unlock resets failure counter");
                check(PinSecurity.verify(test, "123456", true) == PinSecurity.Result.ACCEPTED, "Verified removal succeeds");
                check(!prefs.contains("verifier"), "Verified removal deletes verifier");
                prefs.edit().putString("verifier", "invalid").commit();
                check(PinSecurity.verify(test, "123456", false) == PinSecurity.Result.ERROR, "Crypto failure is distinct");
                prefs.edit().putString("verifier", verifier).commit();
                for (int i = 0; i < 3; i++) check(PinSecurity.verify(test, "654321", false) == PinSecurity.Result.INCORRECT, "Count wrong PIN");
                check(PinSecurity.verify(test, "123456", true) == PinSecurity.Result.WAIT, "Throttle also gates removal");
                android.util.Log.i("SmsWorkbenchReview", "PASS PIN removal, legacy hash, crypto error and persisted throttle; restart test ready");
            } catch (Throwable error) { android.util.Log.e("SmsWorkbenchReview", "FAIL PIN " + error.getClass().getSimpleName()); }
            finally { pending.finish(); }
        });
    }
}
