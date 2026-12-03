package app.smsworkbench;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Accessible floating bottom Undo pill matching Page 3 and Page 5 dark/light/AMOLED tokens. */
public class WorkbenchUndoBarView extends LinearLayout {
    public WorkbenchUndoBarView(Context context) {
        this(context, null);
    }

    public WorkbenchUndoBarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(ThemeAttrs.dp(context, 16), ThemeAttrs.dp(context, 6), ThemeAttrs.dp(context, 8), ThemeAttrs.dp(context, 6));
    }

    void bind(String label, ThemeTokens tokens, Runnable onUndo, Runnable onDismiss) {
        removeAllViews();
        var ctx = getContext();
        int bg = tokens != null ? tokens.surfaceRaised() : ThemeAttrs.color(ctx, R.attr.wbSurfaceRaised, 0xFF26222B);
        int border = tokens != null ? tokens.divider() : ThemeAttrs.color(ctx, R.attr.wbDivider, 0xFF2C2831);
        int ink = tokens != null ? tokens.ink() : ThemeAttrs.color(ctx, R.attr.wbText, 0xFFF4EFF3);
        int muted = tokens != null ? tokens.muted() : ThemeAttrs.color(ctx, R.attr.wbTextMuted, 0xFFA9A2AF);
        int accent = tokens != null ? tokens.accent() : ThemeAttrs.color(ctx, R.attr.wbAccent, 0xFFF29BB5);

        setBackground(ThemeAttrs.rounded(ctx, bg, 18, border));

        var msg = new TextView(ctx);
        msg.setText(label);
        msg.setTextSize(14);
        msg.setTextColor(ink);
        msg.setMaxLines(2);
        addView(msg, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        var undoBtn = new Button(ctx);
        undoBtn.setText("Undo");
        undoBtn.setAllCaps(false);
        undoBtn.setTextSize(14);
        undoBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        int undoColor = ThemeTokens.accessible(accent, bg, 4.5);
        undoBtn.setTextColor(undoColor);
        var undoShape = ThemeAttrs.rounded(ctx, ThemeTokens.blend(bg, ink, 0.08), 14, 0);
        int ripple = (ink & 0x00FFFFFF) | 0x22000000;
        undoBtn.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(ripple), undoShape, null));
        undoBtn.setFocusable(true);
        undoBtn.setMinHeight(ThemeAttrs.dp(ctx, 48));
        undoBtn.setMinimumHeight(ThemeAttrs.dp(ctx, 48));
        undoBtn.setMinWidth(ThemeAttrs.dp(ctx, 48));
        undoBtn.setPadding(ThemeAttrs.dp(ctx, 12), 0, ThemeAttrs.dp(ctx, 12), 0);
        undoBtn.setStateListAnimator(null);
        undoBtn.setOnClickListener(v -> onUndo.run());
        addView(undoBtn);

        if (onDismiss != null) {
            var close = new ImageButton(ctx);
            close.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
            close.setColorFilter(muted);
            close.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(ripple),
                ThemeAttrs.rounded(ctx, android.graphics.Color.TRANSPARENT, 99, 0), null));
            close.setFocusable(true);
            close.setContentDescription("Dismiss Notice");
            close.setOnClickListener(v -> onDismiss.run());
            int touch = ThemeAttrs.dp(ctx, 48);
            addView(close, new LayoutParams(touch, touch));
        }
    }
}
