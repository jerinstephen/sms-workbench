package app.smsworkbench;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.widget.RemoteViews;

import java.util.Set;

/** Maps WeekStreakState (W1 4x2) to RemoteViews with Mon-Sun daily pace badges. */
final class WeekStreakWidgetRenderer {
    private static final int[] LETTER_IDS = {
        R.id.streak_letter_0, R.id.streak_letter_1, R.id.streak_letter_2,
        R.id.streak_letter_3, R.id.streak_letter_4, R.id.streak_letter_5, R.id.streak_letter_6
    };
    private static final int[] DOT_IDS = {
        R.id.streak_dot_0, R.id.streak_dot_1, R.id.streak_dot_2,
        R.id.streak_dot_3, R.id.streak_dot_4, R.id.streak_dot_5, R.id.streak_dot_6
    };

    private WeekStreakWidgetRenderer() {}

    static void updateWeekStreak(
            Context context,
            AppWidgetManager manager,
            WidgetStateRepository.AllWidgetStates states,
            Set<WidgetType> filter
    ) {
        if (manager == null || states == null || !filter.contains(WidgetType.WEEK_STREAK_4X2)) return;
        int[] ids = WidgetUpdater.widgetIds(manager, context, WeekStreakWidget.class);
        if (ids.length == 0) return;

        ThemeTokens tokens = WidgetTheme.tokens(context);
        manager.updateAppWidget(ids, buildWeekStreak(context, states.weekStreak(), tokens));
    }

    static RemoteViews buildWeekStreak(
            Context context,
            WidgetStateRepository.WeekStreakState state,
            ThemeTokens tokens
    ) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_week_streak);
        String route = state.paceConfigured() ? WidgetType.ROUTE_ACTIVITY : WidgetType.ROUTE_SET_PACE;
        WidgetRenderer.applyStandardSurfaceAndTap(context, views, tokens,
            WidgetRenderer.deepLink(context, WidgetType.WEEK_STREAK_4X2, route,
                WidgetType.WEEK_STREAK_4X2.requestCode, null));

        views.setTextColor(R.id.streak_eyebrow, tokens.muted());
        if (!state.paceConfigured()) {
            views.setTextViewText(R.id.streak_counter, "Set your pace");
            views.setTextColor(R.id.streak_counter, WidgetTheme.roseColor(tokens));
            views.setTextViewText(R.id.streak_footer, "Set payday pace to score each day this week.");
        } else {
            int n = state.underPaceDays();
            views.setTextViewText(R.id.streak_counter, n + (n == 1 ? " day under pace" : " days under pace"));
            views.setTextColor(R.id.streak_counter, WidgetTheme.okColor(tokens));
            views.setTextViewText(R.id.streak_footer,
                state.calmestWeek() ? "Quiet weeks add up without trying." : "Filled tick means no spending that day.");
        }
        views.setTextColor(R.id.streak_footer, tokens.muted());

        var days = state.days();
        for (int i = 0; i < 7 && i < days.size(); i++) {
            var day = days.get(i);
            views.setTextViewText(LETTER_IDS[i], day.dayLetter());
            boolean isToday = day.kind() == WidgetStateRepository.DayStreakKind.TODAY;
            views.setTextColor(LETTER_IDS[i], isToday ? WidgetTheme.roseColor(tokens) : tokens.muted());
            views.setImageViewBitmap(DOT_IDS[i], WidgetBitmaps.weekDayDot(context, day.kind(), tokens));
        }
        return views;
    }
}
