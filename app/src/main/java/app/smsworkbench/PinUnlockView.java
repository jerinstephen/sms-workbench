package app.smsworkbench;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.util.function.Consumer;

final class PinUnlockView {
    private final GateActivity host;
    private final Dialog dialog;
    private final int length, background, surface, ink, muted, accent, outline;
    private final Consumer<String> verify;
    private final StringBuilder typed = new StringBuilder();
    private final TextView status;
    private final LinearLayout indicators;
    private Button unlock;
    private boolean checking;

    PinUnlockView(GateActivity host, int knownLength, Consumer<String> verify) {
        this.host = host;
        this.length = 0; // Explicit submission hides expected length and supports legacy PINs.
        this.verify = verify;
        var theme = host.themeTokens();
        background = theme.background();
        surface = theme.surface();
        ink = theme.ink();
        muted = theme.muted();
        accent = theme.accent();
        outline = theme.border();
        dialog = new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        var scroll = new ScrollView(host);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(background);
        var frame = new FrameLayout(host);
        scroll.addView(frame);
        var center = new LinearLayout(host) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(width), dp(380)), MeasureSpec.EXACTLY), height);
            }
        };
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(dp(20), dp(24), dp(20), dp(24));
        frame.addView(center, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        var logo = new ImageView(host);
        logo.setImageResource(app.smsworkbench.R.drawable.workbench_icon);
        logo.setBackground(shape(surface, 18));
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        center.addView(logo, new LinearLayout.LayoutParams(dp(64), dp(64)));
        var heading = label(center, "Unlock Workbench", 27, ink, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        label(center, "Enter your PIN", 15, muted, false);
        indicators = new LinearLayout(host);
        indicators.setGravity(Gravity.CENTER);
        var pinSize = new LinearLayout.LayoutParams(-1, dp(40));
        pinSize.topMargin = dp(6);
        center.addView(indicators, pinSize);
        indicators.setFocusable(true);
        indicators.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status = label(center, "", 14, muted, false);
        status.setMinimumHeight(dp(44));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        for (int row = 0; row < 4; row++) {
            var keys = new LinearLayout(host);
            center.addView(keys);
            for (int column = 0; column < 3; column++) {
                int number = row * 3 + column + 1;
                if (number == 10) key(keys, "Clear", 14, "Clear PIN", () -> {
                    if (!checking) { typed.setLength(0); update(); }
                });
                else if (number == 11) key(keys, "0", 22, "0", () -> enter('0'));
                else if (number == 12) key(keys, "⌫", 22, "Delete last digit", this::delete);
                else key(keys, Integer.toString(number), 22, Integer.toString(number), () -> enter((char) ('0' + number)));
            }
        }
        var actions = new LinearLayout(host);
        center.addView(actions);
        key(actions, "Close app", 14, "Close Workbench", host::finish);
        unlock = key(actions, "Unlock", 14, "Unlock Workbench", () -> submit(true));

        if (!BuildConfig.FINANCE_ONLY) {
            var support = new Button(host, null, android.R.attr.borderlessButtonStyle);
            support.setText("Buy me a coffee");
            support.setAllCaps(false);
            support.setTextColor(ThemeTokens.accessible(android.graphics.Color.WHITE, accent, 4.5));
            support.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(outline), shape(accent, 16), null));
            label(center, "Help fund the next Workbench update", 14, muted, false);
            support.setMinimumHeight(dp(48));
            support.setOnClickListener(v -> {
                if (checking) return;
                typed.setLength(0);
                update();
                host.openCoffee();
            });
            var supportRow = new LinearLayout(host);
            center.addView(supportRow);
            supportRow.addView(support, new LinearLayout.LayoutParams(0, -2, 2));
            key(supportRow, "UPI", 14, "Support via UPI", () -> {
                if (checking) return;
                typed.setLength(0);
                update();
                host.openUpiSupport();
            });
        }
        label(center, "Version " + BuildConfig.VERSION_NAME, 13, muted, false);
        dialog.setContentView(scroll);
        dialog.setOnKeyListener((unused, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DEL) { delete(); return true; }
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) { submit(true); return true; }
            char digit = (char) event.getUnicodeChar();
            if (digit < '0' || digit > '9') return false;
            enter(digit);
            return true;
        });
        update();
    }

    void show() {
        dialog.show();
        var window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(background));
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            window.setLayout(-1, -1);
        }
    }

    boolean isShowing() { return dialog.isShowing(); }

    void dismiss() { dialog.dismiss(); }

    void verifying() {
        checking = true;
        status.setText("Checking PIN…");
        update();
    }

    void rejected(String message, boolean clear) {
        checking = false;
        if (clear) typed.setLength(0);
        status.setText(message);
        update();
    }

    private void enter(char digit) {
        int limit = length == 0 ? 12 : length;
        if (checking || typed.length() >= limit) return;
        typed.append(digit);
        if (typed.length() <= 6) status.setText("");
        update();
        submit(false);
    }

    private void delete() {
        if (checking || typed.length() == 0) return;
        typed.deleteCharAt(typed.length() - 1);
        status.setText("");
        update();
    }

    private void submit(boolean explicit) {
        int count = typed.length();
        if (!checking && explicit && count >= 6 && count <= 12) {
            verify.accept(typed.toString());
        }
    }

    private void update() {
        indicators.removeAllViews();
        int entered = typed.length();
        int count = Math.max(1, entered); // Grows with typed digits without revealing stored PIN length.
        for (int i = 0; i < count; i++) {
            var dot = new View(host);
            dot.setBackground(shape(entered > 0 ? accent : outline, 8));
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            var size = new LinearLayout.LayoutParams(dp(12), dp(12));
            size.setMargins(dp(5), 0, dp(5), 0);
            indicators.addView(dot, size);
        }
        indicators.setContentDescription(entered == 0 ? "PIN Empty"
            : entered + (entered == 1 ? " Digit Entered" : " Digits Entered"));
        if (unlock != null) unlock.setEnabled(!checking && entered >= 6);
    }

    private TextView label(LinearLayout parent, String label, int size, int color, boolean bold) {
        var view = new TextView(host);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, dp(6), 0, dp(4));
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private Button key(LinearLayout parent, String label, int size, String description, Runnable action) {
        var button = new Button(host);
        button.setText(label);
        button.setTextSize(size);
        button.setAllCaps(false);
        button.setTextColor(ink);
        button.setContentDescription(description);
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        button.setPadding(dp(4), dp(4), dp(4), dp(4));
        button.setStateListAnimator(null);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(outline), shape(surface, 14), null));
        var sizeParams = new LinearLayout.LayoutParams(0, dp(54), 1);
        sizeParams.setMargins(dp(4), dp(4), dp(4), dp(4));
        parent.addView(button, sizeParams);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private GradientDrawable shape(int color, int radius) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(int size) { return Math.round(size * host.getResources().getDisplayMetrics().density); }
}
