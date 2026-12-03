package app.smsworkbench;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** Shared rounded container card matching design tokens across all dark/light/AMOLED themes. */
public class WorkbenchCardView extends LinearLayout {
    static final int VARIANT_SURFACE = 0;
    static final int VARIANT_RAISED = 1;
    static final int VARIANT_ATTENTION = 2;
    static final int VARIANT_ROSE = 3;

    public WorkbenchCardView(Context context) {
        this(context, null);
    }

    public WorkbenchCardView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        int pad = ThemeAttrs.dp(context, 18);
        setPadding(pad, ThemeAttrs.dp(context, 16), pad, ThemeAttrs.dp(context, 16));
        setVariant(VARIANT_SURFACE, null);
    }

    void setVariant(int variant, ThemeTokens tokens) {
        var ctx = getContext();
        int bg;
        int stroke = 0;
        switch (variant) {
            case VARIANT_RAISED -> {
                bg = tokens != null ? tokens.surfaceRaised() : ThemeAttrs.color(ctx, R.attr.wbSurfaceRaised, 0xFF26222B);
                stroke = tokens != null ? tokens.divider() : ThemeAttrs.color(ctx, R.attr.wbDivider, 0xFF2C2831);
            }
            case VARIANT_ATTENTION -> {
                bg = tokens != null ? tokens.attentionSurface() : ThemeAttrs.color(ctx, R.attr.wbAttentionSurface, 0xFF241E17);
                stroke = tokens != null ? tokens.attentionBorder() : ThemeAttrs.color(ctx, R.attr.wbAttentionBorder, 0xFF4B3B22);
            }
            case VARIANT_ROSE -> bg = tokens != null ? tokens.accentSurface() : ThemeAttrs.color(ctx, R.attr.wbAccentSurface, 0xFFF29BB5);
            default -> {
                bg = tokens != null ? tokens.surface() : ThemeAttrs.color(ctx, R.attr.wbSurface, 0xFF1D1B21);
                stroke = tokens != null ? tokens.divider() : ThemeAttrs.color(ctx, R.attr.wbDivider, 0xFF2C2831);
            }
        }
        setBackground(ThemeAttrs.rounded(ctx, bg, 24, stroke));
    }
}
