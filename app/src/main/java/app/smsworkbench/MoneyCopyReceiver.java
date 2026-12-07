package app.smsworkbench;
import app.smsworkbench.core.privacy.SensitiveClipboard;

import android.app.KeyguardManager;
import android.content.*;
import android.os.SystemClock;

public final class MoneyCopyReceiver extends BroadcastReceiver {
    public void onReceive(Context c,Intent intent) {
        String value=intent.getStringExtra("value");
        boolean otp="otp".equals(intent.getAction());
        if (value==null || GateActivity.pinEnabled(c) || c.getSystemService(KeyguardManager.class).isKeyguardLocked()
                || !FinanceAlerts.optedIn(c,otp) || !FinanceAlerts.canReceive(c)) return;
        if (otp && (SystemClock.elapsedRealtime()>intent.getLongExtra("until",0) || !value.matches("[0-9]{4,10}"))) return;
        SensitiveClipboard.copy(c,otp?"Verification code":"Transaction reference",value);
    }
}
