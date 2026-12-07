package app.smsworkbench;

import android.widget.LinearLayout;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.TreeMap;

/** Renders the Trip Overview screen (total spend hero, daily chart, traveler totals, actions). */
final class TripOverviewBinder {
    private TripOverviewBinder() {}

    static void bind(TripActivity host, LinearLayout page, Trip trip, Trip.Scan scan, Trip.Summary summary) {
        var hero = host.card(page);
        host.text(hero, "Total spend", 14, host.muted, false);
        host.text(hero, Trip.money(summary.total()), 32, host.ink, true);
        host.text(hero, summary.included().size() + (summary.included().size() == 1 ? " expense" : " expenses")
            + " · Your share " + Trip.money(summary.balances().get(Trip.YOU).share()), 13, host.muted, false);

        var chart = host.card(page);
        host.text(chart, "Spend by day", 16, host.ink, true);
        var days = new TreeMap<LocalDate, BigInteger>();
        for (var entry : summary.included()) {
            days.merge(trip.day(entry), BigInteger.valueOf(trip.netAmount(entry)), BigInteger::add);
        }
        if (days.isEmpty()) {
            host.text(chart, "No included expenses yet. Add an expense or review SMS matches.", 14, host.muted, false);
        } else {
            chart.addView(new TripSpendChart(host, days, host.themeTokens()), new LinearLayout.LayoutParams(-1, host.dp(135)));
        }
        if (days.size() > 7) host.text(chart, "Last 7 spending days", 12, host.muted, false);

        var people = host.card(page);
        host.text(people, "Who paid", 16, host.ink, true);
        summary.balances().forEach((name, balance) ->
            host.text(people, name + "  ·  " + Trip.money(balance.paid()), 15, host.ink, false));

        long warnings = scan.entries().stream()
            .filter(entry -> !entry.isManual() && !trip.choices().containsKey(entry.id())).count();
        if (warnings > 0) {
            host.button(page, "⚠ " + warnings + (warnings == 1 ? " expense" : " expenses") + " to confirm",
                null, false, () -> host.move(TripActivity.Screen.REVIEW));
        }
        host.button(page, "Split expenses and travelers", "split", false, () -> host.move(TripActivity.Screen.SPLIT));
        host.button(page, "Trip report", "copy", false, () -> host.move(TripActivity.Screen.REPORT));
    }
}
