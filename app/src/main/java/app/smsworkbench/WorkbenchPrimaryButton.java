package app.smsworkbench;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.widget.Button;

/** Primary rounded pill CTA (Rose filled, Attention amber filled, or Outlined OK). */
public class WorkbenchPrimaryButton extends Button {
    enum Variant { ROSE, ATTENTION, OUTLINED_OK, TEXT_MUTED }

    public WorkbenchPrimaryButton(Context context) {
        this(context, null);
    }

    public WorkbenchPrimaryButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        setAllCaps(false);
        setStateListAnimator(null);
        setTextSize(16);
        setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        int minH = ThemeAttrs.dp(context, 52);
        setMinHeight(minH);
        setMinimumHeight(minH);
        setPadding(ThemeAttrs.dp(context, 20), ThemeAttrs.dp(context, 8), ThemeAttrs.dp(context, 20), ThemeAttrs.dp(context, 8));
        setVariant(Variant.ROSE, null);
    }

    void setVariant(Variant variant, ThemeTokens tokens) {
        var ctx = getContext();
        int fill;
        int ink;
        int stroke = 0;
        switch (variant) {
            case ATTENTION -> {
                fill = tokens != null ? tokens.attention() : ThemeAttrs.color(ctx, R.attr.wbAttention, 0xFFF2C26B);
                ink = 0xFF1A0F14;
            }
            case OUTLINED_OK -> {
                fill = tokens != null ? tokens.surfaceRaised() : ThemeAttrs.color(ctx, R.attr.wbSurfaceRaised, 0xFF26222B);
                ink = tokens != null ? tokens.income() : ThemeAttrs.color(ctx, R.attr.wbOk, 0xFF7FD1B0);
                stroke = ThemeTokens.accessible(ink, fill, 3.0);
            }
            case TEXT_MUTED -> {
                fill = Color.TRANSPARENT;
                ink = tokens != null ? tokens.muted() : ThemeAttrs.color(ctx, R.attr.wbTextMuted, 0xFFA9A2AF);
                setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            }
            default -> {
                fill = tokens != null ? tokens.accentSurface() : ThemeAttrs.color(ctx, R.attr.wbAccentSurface, 0xFFF29BB5);
                ink = tokens != null ? tokens.textOnAccent() : ThemeAttrs.color(ctx, R.attr.wbTextOnAccent, 0xFF1A0F14);
            }
        }
        var d = ThemeAttrs.rounded(ctx, fill, 24, stroke);
        int ripple = (ink & 0x00FFFFFF) | 0x22000000;
        setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), d, null));
        setTextColor(ink);
    }
}
