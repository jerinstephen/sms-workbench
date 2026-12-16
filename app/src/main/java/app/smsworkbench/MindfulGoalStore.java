package app.smsworkbench;

import android.content.Context;
import java.time.LocalDate;

final class MindfulGoalStore {
    static java.util.List<NamedGoals.Goal> namedGoals(DailyLedger journal, java.util.Map<String,Long> skipped) { return NamedGoals.prepare(journal,skipped); }

    private static final String PREFS = "mindful_goals";

    static MindfulGoals.Challenge activeChallenge(Context context) {
        var prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String kind = prefs.getString("challenge_kind", "");
        String rawStart = prefs.getString("challenge_start", "");
        int target = prefs.getInt("challenge_days", 0);
        if (kind.isEmpty() || rawStart.isEmpty() || target <= 0) return null;
        try {
            return new MindfulGoals.Challenge(kind, LocalDate.parse(rawStart), target);
        } catch (Exception invalid) {
            return null;
        }
    }

    static void startChallenge(Context context, String kind, LocalDate start, int targetDays) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("challenge_kind", kind)
            .putString("challenge_start", start.toString())
            .putInt("challenge_days", targetDays)
            .apply();
        WidgetUpdater.updateAll(context);
    }

    static void clearChallenge(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("challenge_kind").remove("challenge_start").remove("challenge_days")
            .apply();
        WidgetUpdater.updateAll(context);
    }
}
