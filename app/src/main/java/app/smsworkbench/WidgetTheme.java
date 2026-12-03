package app.smsworkbench;

import android.content.Context;
import android.widget.RemoteViews;

/** Theme tokens and surface drawables for Home Widgets honoring the app's theme setting. */
final class WidgetTheme {
    static final int DARK_SURFACE = 0xFF1D1B21;
    static final int DARK_SURFACE_RAISED = 0xFF26222B;
    static final int DARK_DIVIDER = 0xFF2C2831;
    static final int DARK_TEXT = 0xFFF4EFF3;
    static final int DARK_MUTED = 0xFFA9A2AF;
    static final int DARK_ACCENT = 0xFFF29BB5;
    static final int DARK_ON_ACCENT = 0xFF1A0F14;
    static final int DARK_OK = 0xFF7FD1B0;
    static final int DARK_AMBER = 0xFFF2C26B;
    static final int DARK_ATTN_SURFACE = 0xFF241E17;
    static final int DARK_ATTN_BORDER = 0xFF4B3B22;
    static final int DARK_LAVENDER = 0xFFB79CED;

    static ThemeTokens tokens(Context context) {
        return new ThemePreferences(context).resolve(context);
    }

    static boolean isAmoled(Context context, ThemeTokens tokens) {
        return tokens.dark() && "amoled".equals(new ThemePreferences(context).mode());
    }

    static int surfaceDrawable(Context context, ThemeTokens tokens) {
        if (!tokens.dark()) return R.drawable.payday_card_surface_light;
        return isAmoled(context, tokens) ? R.drawable.payday_card_surface_amoled : R.drawable.payday_card_surface;
    }

    static int attentionSurfaceDrawable(Context context, ThemeTokens tokens) {
        if (!tokens.dark()) return R.drawable.widget_surface_attention_light;
        return isAmoled(context, tokens) ? R.drawable.widget_surface_attention_amoled : R.drawable.widget_surface_attention;
    }

    static int roseSurfaceDrawable() {
        return R.drawable.widget_surface_rose;
    }

    static int chipDrawable(Context context, ThemeTokens tokens) {
        if (!tokens.dark()) return R.drawable.widget_btn_chip_light;
        return isAmoled(context, tokens) ? R.drawable.widget_btn_chip_amoled : R.drawable.widget_btn_chip;
    }

    static int attentionButtonDrawable(ThemeTokens tokens) {
        return tokens.dark() ? R.drawable.widget_btn_attention : R.drawable.widget_btn_attention_light;
    }

    static int progressDrawable(ThemeTokens tokens, boolean amber) {
        if (!tokens.dark()) return amber ? R.drawable.widget_progress_amber_light : R.drawable.widget_progress_ok_light;
        return amber ? R.drawable.widget_progress_amber : R.drawable.widget_progress_ok;
    }

    static int trackColor(ThemeTokens tokens) {
        return tokens.divider();
    }

    static int amberText(ThemeTokens tokens) {
        return tokens.attention();
    }

    static int okColor(ThemeTokens tokens) {
        return tokens.income();
    }

    static int lavenderColor(ThemeTokens tokens) {
        return tokens.lavender();
    }

    static int roseColor(ThemeTokens tokens) {
        return tokens.dark() ? DARK_ACCENT : tokens.accent();
    }

    static int onRoseColor(ThemeTokens tokens) {
        return tokens.dark() ? DARK_ON_ACCENT : tokens.textOnAccent();
    }

    static void applySurface(Context context, RemoteViews views, ThemeTokens tokens) {
        views.setInt(R.id.widget_root, "setBackgroundResource", surfaceDrawable(context, tokens));
    }

    static void applyAttentionSurface(Context context, RemoteViews views, ThemeTokens tokens) {
        views.setInt(R.id.widget_root, "setBackgroundResource", attentionSurfaceDrawable(context, tokens));
    }

    static void applyRoseSurface(RemoteViews views) {
        views.setInt(R.id.widget_root, "setBackgroundResource", roseSurfaceDrawable());
    }
}
