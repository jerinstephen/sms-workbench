package app.smsworkbench;
import app.smsworkbench.core.security.PinHash;
import app.smsworkbench.core.logging.SafeLog;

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
            .setTitle(R.string.ui_title_support_via_upi_569395)
            .setMessage(recipient + "\n" + id)
            .setNeutralButton(R.string.ui_button_copy_id_72ac0d, (d, w) -> {
                var clipboard = getSystemService(android.content.ClipboardManager.class);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("UPI ID", id));
                Toast.makeText(this, "UPI ID copied", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton(R.string.ui_button_close_7d9eb7, null)
            .setPositiveButton(R.string.ui_button_open_upi_app_90c2d0, null).create();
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
    private static final Runnable lock = () -> {
        if (visible == 0) {
            unlocked = false;
            PreparedCache.clearAll();
        }
    };
    private final ScreenAmountPrivacy amountPrivacy = new ScreenAmountPrivacy();
    private final android.view.ViewTreeObserver.OnGlobalLayoutListener amountLayout = () ->
        amountPrivacy.apply(getWindow().getDecorView(), !isUiUnlocked() || WidgetPrivacy.hideAmountsSetting(this));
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

    private final java.util.Set<Dialog> privateDialogs=java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    final void protectPrivateDialog(Dialog dialog){
        privateDialogs.add(dialog);var root=dialog.getWindow().getDecorView();var masking=new ScreenAmountPrivacy();
        root.getViewTreeObserver().addOnGlobalLayoutListener(()->masking.apply(root,!isUiUnlocked()||WidgetPrivacy.hideAmountsSetting(this)));
        if(!screenshotsAllowed())dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }
    final Dialog privateDialog(){return new Dialog(this,ThemeAttrs.themeResId(this)){private boolean protectedOnce;@Override public void show(){if(!protectedOnce){protectPrivateDialog(this);protectedOnce=true;}super.show();}};}
    private void dismissPrivateDialogs(){for(var d:new java.util.ArrayList<>(privateDialogs))if(d.isShowing())d.dismiss();privateDialogs.clear();}

    final Context dialogContext() {
        return new android.view.ContextThemeWrapper(this, themeTokens().dark()
            ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        ThemeAttrs.applyActivityTheme(this);
        super.onCreate(savedInstanceState);
        applyScreenshotPreference();
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(amountLayout);
    }

    @Override protected void onStart() {
        super.onStart();
        visible++;
        clock.removeCallbacks(lock);
        protect();
    }

    @Override protected void onStop() {
        visible = Math.max(0, visible - 1);
        if (visible == 0) {
            if (enabled()) {
                PreparedCache.clearAll();
                amountPrivacy.clear();
                dismissPrivateDialogs();
                onLockCleared();
            }
            clock.postDelayed(lock, 400);
        }
        super.onStop();
    }

    protected void onLockCleared() {}

    protected void onPinUnlocked() {}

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
        var observer = getWindow().getDecorView().getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnGlobalLayoutListener(amountLayout);
        amountPrivacy.clear();
        super.onDestroy();
    }

    private android.content.SharedPreferences gatePreferences() {
        return getSharedPreferences("app_lock", Context.MODE_PRIVATE);
    }

    static boolean pinEnabled(Context context) {
        return context.getSharedPreferences("app_lock", Context.MODE_PRIVATE).contains("verifier");
    }

    private boolean enabled() { return pinEnabled(this); }

    final boolean isUiUnlocked() { return !enabled() || unlocked; }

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
        PreparedCache.clearAll();
        amountPrivacy.clear();
        dismissPrivateDialogs();
        onLockCleared();
        var content = findViewById(android.R.id.content);
        content.setVisibility(View.INVISIBLE);
        if (gate != null && gate.isShowing()) return;
        // Six digits for new PINs; explicit submission retains 6..12-digit legacy support.
        // Never read/display the stored PIN length on the lock screen.
        int expected = 0;
        gate = new PinUnlockView(this, expected, pin -> verify(pin, expected, content));
        gate.show();
    }

    private void verify(String typed, int expected, View content) {
        var screen = gate;
        screen.verifying();
        if (!AppTasks.execute(() -> {
            var result = PinSecurity.verify(this, typed, false);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || gate != screen) return;
                if (!resumed) {
                    screen.rejected("Enter your PIN again.", true);
                    return;
                }
                if (result == PinSecurity.Result.ACCEPTED) {
                    unlocked = true;
                    screen.dismiss();
                    content.setVisibility(View.VISIBLE);
                    onPinUnlocked();
                    while (!afterUnlock.isEmpty()) afterUnlock.removeFirst().run();
                } else screen.rejected(PinSecurity.message(result), true);
            });
        })) screen.rejected("PIN verification busy. Please try again.", true);
    }

    void configureLock() {
        if (enabled()) {
            var current = secretEntry("Current PIN");
            current.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
            var removal = new AlertDialog.Builder(this).setTitle(R.string.ui_title_remove_pin_lock_8d01e6)
                .setView(current).setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_remove_c3812f, null).show();
            removal.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                String typed = current.getText().toString();
                if (typed.length() < 6 || typed.length() > 12) {
                    current.setError("Enter Your 6-to-12 Digit Current PIN");
                    return;
                }
                button.setEnabled(false);
                if (!AppTasks.execute(() -> {
                    var result = PinSecurity.verify(this, typed, true);
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        button.setEnabled(true);
                        current.setText("");
                        if (result == PinSecurity.Result.ACCEPTED) {
                            WidgetUpdater.updateAll(this);
                            removal.dismiss();
                            Toast.makeText(this, "Workbench PIN Removed.", Toast.LENGTH_SHORT).show();
                        } else current.setError(PinSecurity.message(result));
                    });
                })) { button.setEnabled(true); current.setError("PIN Verification Busy. Please Try Again."); }
            });
            return;
        }
        var pin = secretEntry("New 6-digit PIN");
        var repeat = secretEntry("Repeat PIN");
        var row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.addView(pin);
        row.addView(repeat);
        var dialog = new AlertDialog.Builder(this).setTitle(R.string.ui_title_set_workbench_pin_170411).setView(row)
            .setNegativeButton(R.string.ui_button_cancel_19766e, null).setPositiveButton(R.string.ui_button_set_pin_02c618, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String typed = pin.getText().toString();
            if (!typed.matches("[0-9]{6}") || !typed.equals(repeat.getText().toString())) {
                repeat.setError("Enter the same 6-digit PIN twice.");
                return;
            }
            view.setEnabled(false);
            if (!AppTasks.execute(() -> {
                try {
                    byte[] salt = new byte[16];
                    new SecureRandom().nextBytes(salt);
                    byte[] verifier = java.nio.ByteBuffer.allocate(48).put(salt).put(PinHash.hash(typed, salt)).array();
                    if (!gatePreferences().edit().putString("verifier", Base64.encodeToString(verifier, Base64.NO_WRAP))
                            .remove("pin_length").remove("failures").remove("next_allowed")
                            .remove("throttle_boot").remove("throttle_delay").commit())
                        throw new IllegalStateException("Could not persist PIN setup");
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        unlocked = true;
                        HomeSnapshot.clear(this);
                        getSystemService(NotificationManager.class).cancelAll();
                        WidgetUpdater.updateAll(this);
                        dialog.dismiss();
                        Toast.makeText(this, "Workbench PIN Enabled.", Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception error) {
                    SafeLog.failure("pin-setup", error);
                    runOnUiThread(() -> { repeat.setError("Could not set PIN."); view.setEnabled(true); });
                }
            })) { repeat.setError("PIN setup busy. Please try again."); view.setEnabled(true); }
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

}
