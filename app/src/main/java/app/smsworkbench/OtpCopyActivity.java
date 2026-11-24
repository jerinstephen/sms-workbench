package app.smsworkbench;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Toast;

/** An explicit, non-exported notification action that copies only after the screen is unlocked. */
public final class OtpCopyActivity extends Activity {
    static final String CODE = "code";
    static final String RECEIVED = "received";
    static final String NOTIFICATION_ID = "notification_id";
    static final long LIFETIME_MS = 120_000;
    private boolean handled;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || handled) return;
        handled = true;
        var intent = getIntent();
        long received = intent.getLongExtra(RECEIVED, -1);
        long age = SystemClock.elapsedRealtime() - received;
        String code = intent.getStringExtra(CODE);
        if (!FinanceAlerts.optedIn(this, true) || !FinanceAlerts.canReceive(this)
                || getSystemService(KeyguardManager.class).isDeviceLocked() || received < 0
                || age < 0 || age > LIFETIME_MS || !OtpCode.isCopyable(code)) {
            Toast.makeText(this, "Open the SMS to copy the code.", Toast.LENGTH_SHORT).show();
        } else {
            SensitiveClipboard.copy(this, "Verification code", code);
            getSystemService(NotificationManager.class).cancel(FinanceAlerts.OTP_CHANNEL, intent.getIntExtra(NOTIFICATION_ID, 0));
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "OTP copied", Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
