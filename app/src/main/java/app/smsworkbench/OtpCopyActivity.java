package app.smsworkbench;
import app.smsworkbench.domain.text.OtpCode;
import app.smsworkbench.core.privacy.SensitiveClipboard;

import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Toast;

/** An explicit, non-exported notification action that copies only after the screen is unlocked. */
public final class OtpCopyActivity extends GateActivity {
    static final String COPY = "app.smsworkbench.COPY_OTP";
    static final String CODE = "code";
    static final String RECEIVED = "received";
    static final String NOTIFICATION_ID = "notification_id";
    static final String NOTIFICATION_TAG = "notification_tag";
    static final String SENDER = "sender";
    private boolean foreground;
    private boolean authorized;
    private boolean handled;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(new android.widget.FrameLayout(this));
        if (!COPY.equals(getIntent().getAction())) finish();
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (!isFinishing()) whenUnlocked(() -> {
            authorized = true;
            copyIfReady();
        });
    }

    @Override protected void onPause() {
        foreground = false;
        authorized = false;
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) copyIfReady();
    }

    private void copyIfReady() {
        if (!authorized || !foreground || !hasWindowFocus() || handled || isFinishing()) return;
        handled = true;
        var intent = getIntent();
        long received = intent.getLongExtra(RECEIVED, -1);
        String code = intent.getStringExtra(CODE);
        String tag = intent.getStringExtra(NOTIFICATION_TAG);
        String sender = intent.getStringExtra(SENDER);
        if (!FinanceAlerts.optedIn(this, true) || !FinanceAlerts.canReceive(this)
                || !FinanceAlerts.canNotify(this, true) || getSystemService(KeyguardManager.class).isKeyguardLocked()
                || sender == null || new InboxRules(this).on("mute", sender)
                || !OtpCode.isFresh(code, received, SystemClock.elapsedRealtime()) || SystemClock.elapsedRealtime()-received >= 60_000) {
            Toast.makeText(this, "Open the SMS to copy the code.", Toast.LENGTH_SHORT).show();
        } else {
            SensitiveClipboard.copy(this, "Verification code", code);
            getSystemService(NotificationManager.class).cancel(tag, intent.getIntExtra(NOTIFICATION_ID, 0));
            NotificationFactory.otpCopied(this, tag, intent.getIntExtra(NOTIFICATION_ID, 0));
            AlertHistory.add(this, "otp:" + intent.getIntExtra(NOTIFICATION_ID, 0), "OTP",
                "Code copied", "Verification code copied after unlocking", "");
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "OTP copied", Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
