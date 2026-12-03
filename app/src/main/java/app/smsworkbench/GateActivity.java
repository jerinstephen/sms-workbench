package app.smsworkbench;

import android.app.*;
import android.content.Context;
import android.os.*;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import android.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

abstract class GateActivity extends Activity {
    final void openCoffee() {
        if (BuildConfig.FINANCE_ONLY) return;
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://buymeacoffee.com/stephenbj")));
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show();
        }
    }

    final void openUpiSupport() {
        if (BuildConfig.FINANCE_ONLY) return;
        final String id = "stephen.bj@ybl";
        final String recipient = "B JERIN STEPHEN";
        var dialog = new AlertDialog.Builder(this)
            .setTitle("Support via UPI")
            .setMessage(recipient + "\n" + id)
            .setNeutralButton("Copy ID", (d, w) -> {
                var clipboard = getSystemService(android.content.ClipboardManager.class);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("UPI ID", id));
                Toast.makeText(this, "UPI ID copied", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Close", null)
            .setPositiveButton("Open UPI app", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            var uri = new android.net.Uri.Builder().scheme("upi").authority("pay")
                .appendQueryParameter("pa", id).appendQueryParameter("pn", recipient)
                .appendQueryParameter("cu", "INR").build();
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, uri));
                dialog.dismiss();
            } catch (android.content.ActivityNotFoundException unavailable) {
                Toast.makeText(this, "No UPI app available. Use Copy ID.", Toast.LENGTH_LONG).show();
            }
        });
    }

    private static boolean unlocked;
    private static int visible;
    private static final Handler clock = new Handler(Looper.getMainLooper());
    private static final Runnable lock = () -> { if (visible == 0) unlocked = false; };
    private static long retryAfter;
    private PinUnlockView gate;
    private boolean resumed;
    private final java.util.ArrayDeque<Runnable> afterUnlock = new java.util.ArrayDeque<>();

    final ThemePreferences appearance() { return new ThemePreferences(this); }

    final ThemeTokens themeTokens() { return appearance().resolve(this); }

    private static final String ALLOW_SCREENSHOTS = "allow_screenshots";

    final boolean screenshotsAllowed() {
        return getSharedPreferences("privacy", Context.MODE_PRIVATE).getBoolean(ALLOW_SCREENSHOTS, false);
    }

    final void setScreenshotsAllowed(boolean allowed) {
        getSharedPreferences("privacy", Context.MODE_PRIVATE).edit().putBoolean(ALLOW_SCREENSHOTS, allowed).apply();
        applyScreenshotPreference();
    }

    final void applyScreenshotPreference() {
        int secure = android.view.WindowManager.LayoutParams.FLAG_SECURE;
        if (screenshotsAllowed()) getWindow().clearFlags(secure);
        else getWindow().addFlags(secure);
    }

    final Context dialogContext() {
        return new android.view.ContextThemeWrapper(this, themeTokens().dark()
            ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        ThemeAttrs.applyActivityTheme(this);
        super.onCreate(savedInstanceState);
    }

    @Override protected void onStart() {
        super.onStart();
        visible++;
        clock.removeCallbacks(lock);
        protect();
    }

    @Override protected void onStop() {
        visible = Math.max(0, visible - 1);
        if (visible == 0) clock.postDelayed(lock, 400);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        protect();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (gate != null) gate.dismiss();
        afterUnlock.clear();
        super.onDestroy();
    }

    private android.content.SharedPreferences gatePreferences() {
        return getSharedPreferences("app_lock", Context.MODE_PRIVATE);
    }

    static boolean pinEnabled(Context context) {
        return context.getSharedPreferences("app_lock", Context.MODE_PRIVATE).contains("verifier");
    }

    private boolean enabled() { return pinEnabled(this); }

    final void whenUnlocked(Runnable action) {
        if (!enabled() || unlocked) {
            action.run();
            return;
        }
        afterUnlock.add(action);
        protect();
    }

    private void protect() {
        if (!enabled() || unlocked || isFinishing()) return;
        var content = findViewById(android.R.id.content);
        content.setVisibility(View.INVISIBLE);
        if (gate != null && gate.isShowing()) return;
        int length = gatePreferences().getInt("pin_length", 0);
        if (length < 6 || length > 12) length = 0;
        int expected = length;
        gate = new PinUnlockView(this, expected, pin -> verify(pin, expected, content));
        gate.show();
    }

    private void verify(String typed, int expected, View content) {
        var screen = gate;
        if (SystemClock.elapsedRealtime() < retryAfter) {
            screen.rejected("Wait a few seconds before trying again.", expected != 0);
            return;
        }
        screen.verifying();
        new Thread(() -> {
            boolean matched = false;
            try {
                byte[] verifier = Base64.decode(gatePreferences().getString("verifier", ""), Base64.NO_WRAP);
                matched = verifier.length == 48 && MessageDigest.isEqual(Arrays.copyOfRange(verifier, 16, 48),
                    hash(typed, Arrays.copyOf(verifier, 16)));
            } catch (Exception ignored) {}
            boolean accepted = matched;
            runOnUiThread(() -> {
                if (!accepted) retryAfter = SystemClock.elapsedRealtime() + 6000;
                if (isDestroyed() || isFinishing() || gate != screen) return;
                if (!resumed) {
                    screen.rejected("Enter your PIN again.", true);
                    return;
                }
                if (accepted) {
                    retryAfter = 0;
                    gatePreferences().edit().putInt("pin_length", typed.length()).apply();
                    unlocked = true;
                    screen.dismiss();
                    content.setVisibility(View.VISIBLE);
                    while (!afterUnlock.isEmpty()) afterUnlock.removeFirst().run();
                } else {
                    boolean mayBeLong = expected == 0 && typed.length() == 6;
                    screen.rejected(mayBeLong ? "Incorrect PIN. If yours is longer, finish entering it and tap Unlock after a few seconds."
                        : "Incorrect PIN. Try again in a few seconds.", !mayBeLong);
                }
            });
        }, "workbench-pin").start();
    }

    void configureLock() {
        if (enabled()) {
            new AlertDialog.Builder(this).setTitle("Remove PIN lock?")
                .setNegativeButton("Cancel", null).setPositiveButton("Remove", (dialog, which) -> {
                    gatePreferences().edit().remove("verifier").remove("pin_length").apply();
                    SpendingWidget.refresh(this);
                }).show();
            return;
        }
        var pin = secretEntry("New 6-digit PIN");
        var repeat = secretEntry("Repeat PIN");
        var row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.addView(pin);
        row.addView(repeat);
        var dialog = new AlertDialog.Builder(this).setTitle("Set Workbench PIN").setView(row)
            .setNegativeButton("Cancel", null).setPositiveButton("Set PIN", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String typed = pin.getText().toString();
            if (!typed.matches("[0-9]{6}") || !typed.equals(repeat.getText().toString())) {
                repeat.setError("Enter the same 6-digit PIN twice.");
                return;
            }
            view.setEnabled(false);
            new Thread(() -> {
                try {
                    byte[] salt = new byte[16];
                    new SecureRandom().nextBytes(salt);
                    byte[] verifier = java.nio.ByteBuffer.allocate(48).put(salt).put(hash(typed, salt)).array();
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        unlocked = true;
                        gatePreferences().edit().putString("verifier", Base64.encodeToString(verifier, Base64.NO_WRAP)).putInt("pin_length", 6).apply();
                        getSystemService(NotificationManager.class).cancelAll();
                        SpendingWidget.refresh(this);
                        dialog.dismiss();
                        Toast.makeText(this, "Workbench PIN enabled.", Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception error) {
                    runOnUiThread(() -> { repeat.setError("Could not set PIN."); view.setEnabled(true); });
                }
            }, "workbench-pin").start();
        });
    }

    private EditText secretEntry(String label) {
        var view = new EditText(this);
        view.setHint(label);
        view.setSingleLine(true);
        view.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        view.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
        return view;
    }

    private byte[] hash(String pin, byte[] salt) throws Exception {
        var spec = new PBEKeySpec(pin.toCharArray(), salt, 150_000, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }
}
