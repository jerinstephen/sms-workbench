package app.smsworkbench;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;

final class PhoneSmsConsent {
    private PhoneSmsConsent() {}

    static boolean canRead(Context context) {
        return BuildConfig.PHONE_SMS
            && (!BuildConfig.FINANCE_ONLY || context.getSharedPreferences("phone_sms", Context.MODE_PRIVATE)
                .getBoolean("connected", false))
            && context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    static void setConnected(Context context, boolean connected) {
        context.getSharedPreferences("phone_sms", Context.MODE_PRIVATE).edit().putBoolean("connected", connected).apply();
    }
}
