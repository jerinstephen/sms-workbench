package app.smsworkbench;

import android.view.Gravity;
import android.widget.LinearLayout;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Renders the Trip directory list and quick summary cards for TripActivity. */
final class TripListBinder {
    private TripListBinder() {}

    static void bind(
            TripActivity host,
            LinearLayout page,
            boolean ready,
            List<Trip> trips,
            Map<String, Trip.Summary> directorySummaries
    ) {
        if (!ready) {
            host.text(page, "Opening saved trips…", 16, host.muted, false);
            return;
        }
        if (trips.isEmpty()) {
            var empty = host.card(page);
            host.text(empty, "No Trips Yet", 18, host.ink, true);
            host.text(empty, "Group SMS expenses around trip dates and split them fairly with travel companions.",
                14, host.muted, false);
            host.button(empty, "Create a Trip", null, true, host::newTrip);
        }
        for (var saved : trips) {
            var tile = host.card(page);
            var row = new LinearLayout(host);
            row.setGravity(Gravity.CENTER_VERTICAL);
            tile.addView(row);
            host.glyph(row, R.drawable.nav_trips);
            var labels = host.column();
            row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            host.text(labels, saved.name(), 16, host.ink, true);
            host.text(labels, saved.dateRange() + " · " + saved.travelers().size() + " travelers",
                13, host.muted, false);
            host.glyph(row, R.drawable.trip_next);
            host.clickableRow(row, saved.name() + ", open trip", () -> host.loadTrip(saved, TripActivity.Screen.OVERVIEW));
            var today = LocalDate.now(saved.zone());
            String statusText = today.isBefore(saved.from()) ? "Upcoming"
                : today.isAfter(saved.through()) ? "Past Trip"
                : "Active · Day " + (today.toEpochDay() - saved.from().toEpochDay() + 1);
            host.text(tile, statusText, 12, host.accent, true);
            var totals = directorySummaries.get(saved.id());
            if (totals != null) {
                var totView = host.text(tile, Trip.money(totals.total()), 28, host.ink, true);
                totView.setFontFeatureSettings("tnum");
                var you = totals.balances().get(Trip.YOU);
                host.text(tile, "Total spend · Your share " + Trip.money(you.share()), 13, host.muted, false);
                var shortcuts = new LinearLayout(host);
                tile.addView(shortcuts);
                host.action(shortcuts, "Review", null, false, () -> host.loadTrip(saved, TripActivity.Screen.REVIEW));
                host.action(shortcuts, "Open", null, false, () -> host.loadTrip(saved, TripActivity.Screen.OVERVIEW));
                host.action(shortcuts, "Settle", null, true, () -> host.loadTrip(saved, TripActivity.Screen.SETTLE));
            }
        }
    }
}
