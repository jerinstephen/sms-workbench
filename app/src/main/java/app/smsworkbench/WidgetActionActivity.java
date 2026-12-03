package app.smsworkbench;

import android.os.Bundle;
import android.widget.TextView;

/** Activity PendingIntent destination so Android can show the PIN before a widget mutation. */
public final class WidgetActionActivity extends GateActivity {
    private boolean dispatched;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        applyScreenshotPreference();
        var status = new TextView(this);
        status.setText("Updating widget…");
        status.setTextColor(themeTokens().ink());
        status.setBackgroundColor(themeTokens().background());
        setContentView(status);
        // Avoid replaying a cash action if the activity is recreated after dispatch.
        dispatched = state != null && state.getBoolean("dispatched");
        if (dispatched) finish();
    }

    @Override protected void onResume() {
        super.onResume();
        if (dispatched || isFinishing()) return;
        whenUnlocked(() -> {
            if (dispatched || isFinishing() || isDestroyed()) return;
            dispatched = true;
            WidgetActionReceiver.handleAuthenticatedAction(getApplicationContext(), getIntent(), this::finish);
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("dispatched", dispatched);
        super.onSaveInstanceState(state);
    }
}
