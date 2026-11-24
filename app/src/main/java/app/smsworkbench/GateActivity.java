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
    private static boolean unlocked;
    private static int visible;
    private static final Handler clock = new Handler(Looper.getMainLooper());
    private static final Runnable lock = () -> { if (visible == 0) unlocked = false; };
    private static long retryAfter;
    private AlertDialog gate;
    private final java.util.ArrayDeque<Runnable> afterUnlock = new java.util.ArrayDeque<>();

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
        protect();
    }

    private android.content.SharedPreferences gatePreferences() {
        return getSharedPreferences("app_lock", Context.MODE_PRIVATE);
    }

    private boolean enabled() { return gatePreferences().contains("verifier"); }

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
        var pin = secretEntry("PIN");
        gate = new AlertDialog.Builder(this).setTitle("Unlock Workbench").setView(pin).setCancelable(false)
            .setNegativeButton("Close", (dialog, which) -> finish()).setPositiveButton("Unlock", null).show();
        var window = gate.getWindow();
        if (window != null) {
            boolean dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(dark ? 0xFF101B18 : 0xFFF3F6F4));
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        }
        gate.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (SystemClock.elapsedRealtime() < retryAfter) { pin.setError("Wait before trying again."); return; }
            String typed = pin.getText().toString();
            if (!typed.matches("[0-9]{6,12}")) { pin.setError("Enter your PIN."); return; }
            view.setEnabled(false);
            new Thread(() -> {
                boolean matched = false;
                try {
                    byte[] verifier = Base64.decode(gatePreferences().getString("verifier", ""), Base64.NO_WRAP);
                    matched = verifier.length == 48 && MessageDigest.isEqual(Arrays.copyOfRange(verifier, 16, 48),
                        hash(typed, Arrays.copyOf(verifier, 16)));
                } catch (Exception ignored) {}
                boolean accepted = matched;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    view.setEnabled(true);
                    if (accepted) {
                        unlocked = true;
                        gate.dismiss();
                        content.setVisibility(View.VISIBLE);
                        while (!afterUnlock.isEmpty()) afterUnlock.removeFirst().run();
                    } else {
                        retryAfter = SystemClock.elapsedRealtime() + 6000;
                        pin.setError("Incorrect PIN.");
                    }
                });
            }, "workbench-pin").start();
        });
    }

    void configureLock() {
        if (enabled()) {
            new AlertDialog.Builder(this).setTitle("Remove PIN lock?")
                .setNegativeButton("Cancel", null).setPositiveButton("Remove", (dialog, which) ->
                    gatePreferences().edit().remove("verifier").apply()).show();
            return;
        }
        var pin = secretEntry("New PIN (6–12 digits)");
        var repeat = secretEntry("Repeat PIN");
        var row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.addView(pin);
        row.addView(repeat);
        var dialog = new AlertDialog.Builder(this).setTitle("Set Workbench PIN").setView(row)
            .setNegativeButton("Cancel", null).setPositiveButton("Set PIN", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String typed = pin.getText().toString();
            if (!typed.matches("[0-9]{6,12}") || !typed.equals(repeat.getText().toString())) {
                repeat.setError("Enter the same 6–12 digit PIN twice.");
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
                        gatePreferences().edit().putString("verifier", Base64.encodeToString(verifier, Base64.NO_WRAP)).apply();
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
        view.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
        return view;
    }

    private byte[] hash(String pin, byte[] salt) throws Exception {
        var spec = new PBEKeySpec(pin.toCharArray(), salt, 150_000, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }
}
