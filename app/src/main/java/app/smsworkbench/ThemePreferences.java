package app.smsworkbench;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;

final class ThemePreferences {
    private final SharedPreferences settings;
    ThemePreferences(Context context) { settings = context.getSharedPreferences("appearance", Context.MODE_PRIVATE); }
    ThemePalette palette() { return ThemePalette.saved(settings.getString("palette", null)); }
    String mode() { return settings.getString("mode", "system"); }
    String source() { return settings.getString("source", "preset"); }
    int custom() { return settings.getInt("custom", palette().primary); }
    void setMode(String value) { settings.edit().putString("mode", value).apply(); }
    void setPalette(ThemePalette value) {
        settings.edit().putString("palette", value.name()).putString("source", "preset").apply();
    }
    void setCustom(int value) {
        settings.edit().putInt("custom", value).putString("source", "custom").apply();
    }
    void setDynamic(boolean value) {
        settings.edit().putString("source", value ? "dynamic" : "preset").apply();
    }
    void reset() { settings.edit().clear().apply(); }

    ThemeTokens resolve(Context context) {
        var palette = palette();
        int primary = palette.primary;
        int secondary = palette.secondary;
        if ("custom".equals(source())) primary = secondary = custom();
        if ("dynamic".equals(source()) && Build.VERSION.SDK_INT >= 31) {
            primary = context.getColor(android.R.color.system_accent1_500);
            secondary = context.getColor(android.R.color.system_accent2_500);
        }
        boolean deviceDark = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        var base = ThemeTokens.resolve(palette, mode(), deviceDark, primary, secondary);
        if (!base.dark()) return base;
        int card = context.getColor(R.color.workbench_card);
        if ("preset".equals(source()) && palette == ThemePalette.saved(null))
            primary = context.getColor(R.color.workbench_accent);
        int tint = ThemeTokens.blend(card, primary, .16);
        int accent = ThemeTokens.accessible(primary, tint, 4.5);
        boolean black = "amoled".equals(mode()) || palette == ThemePalette.AMOLED;
        return new ThemeTokens(black ? base.background() : context.getColor(R.color.workbench_background),
            card, context.getColor(R.color.workbench_primary_text), context.getColor(R.color.workbench_secondary_text),
            context.getColor(R.color.workbench_chip), accent, base.secondary(), tint, card,
            context.getColor(R.color.workbench_primary_text), context.getColor(R.color.workbench_income),
            context.getColor(R.color.workbench_expense), true);
    }
}
