package app.smsworkbench;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.widget.Button;

/** Shared pill chip with minimum 48dp touch target and theme-token styling. */
public class WorkbenchChipView extends Button {
    enum State { NORMAL, ACTIVE, ATTENTION, DASHED }

    public WorkbenchChipView(Context context) {
        this(context, null);
    }

    public WorkbenchChipView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setAllCaps(false);
        setStateListAnimator(null);
        setTextSize(14);
        int touch = ThemeAttrs.dp(context, 48);
        setMinHeight(touch);
        setMinimumHeight(touch);
        setMinWidth(touch);
        setMinimumWidth(0);
        setPadding(ThemeAttrs.dp(context, 16), ThemeAttrs.dp(context, 6), ThemeAttrs.dp(context, 16), ThemeAttrs.dp(context, 6));
        setChipState(State.NORMAL, null);
    }

    void setChipState(State state, ThemeTokens tokens) {
        var ctx = getContext();
        int fill;
        int ink;
        int stroke = 0;
        boolean dash = false;
        switch (state) {
            case ACTIVE -> {
                fill = tokens != null ? tokens.accentSurface() : ThemeAttrs.color(ctx, R.attr.wbAccentSurface, 0xFFF29BB5);
                ink = tokens != null ? tokens.textOnAccent() : ThemeAttrs.color(ctx, R.attr.wbTextOnAccent, 0xFF1A0F14);
                setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            }
            case ATTENTION -> {
                fill = tokens != null ? tokens.attentionSurface() : ThemeAttrs.color(ctx, R.attr.wbAttentionSurface, 0xFF241E17);
                ink = tokens != null ? tokens.ink() : ThemeAttrs.color(ctx, R.attr.wbText, 0xFFF4EFF3);
                stroke = tokens != null ? tokens.attention() : ThemeAttrs.color(ctx, R.attr.wbAttention, 0xFFF2C26B);
                setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            }
            case DASHED -> {
                fill = Color.TRANSPARENT;
                ink = tokens != null ? tokens.muted() : ThemeAttrs.color(ctx, R.attr.wbTextMuted, 0xFFA9A2AF);
                stroke = tokens != null ? tokens.divider() : ThemeAttrs.color(ctx, R.attr.wbDivider, 0xFF2C2831);
                dash = true;
                setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            }
            default -> {
                fill = tokens != null ? tokens.chip() : ThemeAttrs.color(ctx, R.attr.wbChip, 0xFF2A2630);
                ink = tokens != null ? tokens.ink() : ThemeAttrs.color(ctx, R.attr.wbText, 0xFFF4EFF3);
                setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            }
        }
        var d = ThemeAttrs.rounded(ctx, fill, 22, 0);
        if (stroke != 0) {
            if (dash) d.setStroke(ThemeAttrs.dp(ctx, 1), stroke, ThemeAttrs.dp(ctx, 4), ThemeAttrs.dp(ctx, 4));
            else d.setStroke(ThemeAttrs.dp(ctx, 1), stroke);
        }
        int rippleColor = (ink & 0x00FFFFFF) | 0x22000000;
        setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), d, null));
        setTextColor(ink);
        setSelected(state == State.ACTIVE || state == State.ATTENTION);
    }
}
