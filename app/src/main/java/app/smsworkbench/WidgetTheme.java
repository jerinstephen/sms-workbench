package app.smsworkbench;

import android.content.Context;
import android.widget.RemoteViews;

/** Theme tokens and surface drawables for Home Widgets honoring the app's theme setting. */
final class WidgetTheme {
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

    static int chipDrawable(Context context, ThemeTokens tokens) {
        if (!tokens.dark()) return R.drawable.widget_btn_chip_light;
        return isAmoled(context, tokens) ? R.drawable.widget_btn_chip_amoled : R.drawable.widget_btn_chip;
    }

    static int trackColor(ThemeTokens tokens) {
        return tokens.divider();
    }

    static void applySurface(Context context, RemoteViews views, ThemeTokens tokens) {
        views.setInt(R.id.widget_root, "setBackgroundResource", surfaceDrawable(context, tokens));
    }

}
