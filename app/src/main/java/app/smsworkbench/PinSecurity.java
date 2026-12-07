package app.smsworkbench;
import app.smsworkbench.core.security.PinHash;
import app.smsworkbench.core.security.PinThrottle;
import app.smsworkbench.core.logging.SafeLog;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;

/** One serialized, durable verifier path shared by unlock and PIN removal. */
final class PinSecurity {
    enum Result { ACCEPTED, INCORRECT, WAIT, ERROR }
    private static SharedPreferences prefs(Context context) { return context.getSharedPreferences("app_lock", 0); }
    private static PinThrottle.State load(SharedPreferences prefs, int boot) {
        return new PinThrottle.State(prefs.getInt("failures", 0), prefs.getInt("throttle_boot", boot),
            prefs.getLong("next_allowed", 0), prefs.getLong("throttle_delay", 0));
    }
    private static void save(SharedPreferences prefs, PinThrottle.State state) {
        if (!prefs.edit().putInt("failures", state.failures()).putInt("throttle_boot", state.boot())
                .putLong("next_allowed", state.deadline()).putLong("throttle_delay", state.delay()).commit())
            throw new IllegalStateException("Could not persist PIN throttle");
    }
    static synchronized Result verify(Context context, String typed, boolean remove) {
        try {
            var prefs = prefs(context);
            int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT);
            long elapsed = SystemClock.elapsedRealtime();
            var old = load(prefs, boot);
            var state = PinThrottle.resume(old, boot, elapsed);
            if (!state.equals(old)) save(prefs, state);
            if (PinThrottle.remaining(state, elapsed) > 0) return Result.WAIT;
            byte[] verifier = Base64.decode(prefs.getString("verifier", ""), Base64.NO_WRAP);
            if (!PinHash.matches(typed, verifier)) {
                save(prefs, PinThrottle.failure(state, boot, SystemClock.elapsedRealtime()));
                return Result.INCORRECT;
            }
            var edit = prefs.edit().remove("pin_length").remove("failures").remove("next_allowed")
                .remove("throttle_boot").remove("throttle_delay");
            if (remove) edit.remove("verifier");
            if (!edit.commit()) throw new IllegalStateException("Could not persist PIN verification");
            return Result.ACCEPTED;
        } catch (Exception error) {
            SafeLog.failure("pin-verify", error);
            return Result.ERROR;
        }
    }
    static String message(Result result) {
        return switch (result) {
            case WAIT -> "Too many attempts. Wait before trying again.";
            case ERROR -> "PIN verification unavailable. Please try again.";
            default -> "Incorrect PIN. Please try again.";
        };
    }
}
