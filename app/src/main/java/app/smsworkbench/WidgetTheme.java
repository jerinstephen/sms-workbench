package app.smsworkbench;

import android.content.Context;
import android.widget.RemoteViews;

final class WidgetTheme {
    static final int AMBER = 0xFFF5C451;

    static ThemeTokens tokens(Context context) {
        return new ThemePreferences(context).resolve(context);
    }

    static int surfaceDrawable(Context context, ThemeTokens tokens) {
        if (!tokens.dark()) return R.drawable.payday_card_surface_light;
        String mode = new ThemePreferences(context).mode();
        return "amoled".equals(mode) ? R.drawable.payday_card_surface_amoled : R.drawable.payday_card_surface;
    }

    static int trackColor(ThemeTokens tokens) {
        return ThemeTokens.blend(tokens.surface(), tokens.border(), 0.45);
    }

    static int amberText(ThemeTokens tokens) {
        return ThemeTokens.accessible(AMBER, tokens.surface(), 4.5);
    }

    static void applySurface(Context context, RemoteViews views, ThemeTokens tokens) {
        views.setInt(R.id.widget_root, "setBackgroundResource", surfaceDrawable(context, tokens));
    }
}
