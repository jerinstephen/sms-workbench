package app.smsworkbench;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;

/** Resolves semantic theme attributes and applies Dark / Light / AMOLED Workbench themes. */
final class ThemeAttrs {
    private ThemeAttrs() {}

    static int themeResId(Context context) {
        var prefs = new ThemePreferences(context);
        String mode = prefs.mode();
        if ("amoled".equals(mode) || prefs.palette() == ThemePalette.AMOLED) {
            return R.style.WorkbenchTheme_Amoled;
        }
        if ("light".equals(mode)) {
            return R.style.WorkbenchTheme_Light;
        }
        if ("system".equals(mode)) {
            boolean night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
            return night ? R.style.WorkbenchTheme_Dark : R.style.WorkbenchTheme_Light;
        }
        return R.style.WorkbenchTheme_Dark;
    }

    static void applyActivityTheme(Activity activity) {
        activity.setTheme(themeResId(activity));
    }

    static int color(Context context, int attrResId, int fallback) {
        var tv = new TypedValue();
        if (context.getTheme().resolveAttribute(attrResId, tv, true)) {
            if (tv.resourceId != 0) return context.getColor(tv.resourceId);
            return tv.data;
        }
        return fallback;
    }

    static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(Context context, int fillColor, int radiusDp, int strokeColor) {
        var d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(context, radiusDp));
        if (strokeColor != 0) d.setStroke(dp(context, 1), strokeColor);
        return d;
    }

    static android.view.View addSkeletonBar(
            Context context,
            android.widget.LinearLayout host,
            ThemeTokens theme,
            int widthDp,
            int heightDp,
            int bottomMarginDp
    ) {
        var bar = new android.view.View(context);
        bar.setBackground(rounded(context, theme.surfaceRaised(), 8, 0));
        var lp = new android.widget.LinearLayout.LayoutParams(
            widthDp < 0 ? android.view.ViewGroup.LayoutParams.MATCH_PARENT : dp(context, widthDp),
            dp(context, heightDp)
        );
        if (bottomMarginDp > 0) lp.setMargins(0, 0, 0, dp(context, bottomMarginDp));
        host.addView(bar, lp);
        return bar;
    }
}
