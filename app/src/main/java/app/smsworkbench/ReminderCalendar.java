package app.smsworkbench;

import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

final class ReminderCalendar {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, d MMMM");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a");
    private final FinancePanel screen;
    private final ZoneId zone;
    private final LocalDate today;
    private final LinearLayout body;
    private LocalDate selected;
    private YearMonth month;
    private Map<LocalDate, List<DueReminder>> days = Collections.emptyMap();
    private DailyLedger data;

    ReminderCalendar(MainActivity host, ZoneId zone) {
        this.zone = zone;
        today = LocalDate.now(zone);
        selected = today;
        month = YearMonth.from(today);
        screen = new FinancePanel(host, "Reminder calendar");
        var scroll = screen.scroll();
        body = screen.body();
        scroll.addView(body);
    }

    void open() {
        reload();
        screen.show();
    }

    private void reload() {
        var snapshot = screen.host.dailyScreen().calendar();
        data = snapshot.data();
        days = snapshot.days();
        draw();
    }

    private void goTo(YearMonth next) {
        month = next;
        selected = next.atDay(Math.min(selected.getDayOfMonth(), next.lengthOfMonth()));
        draw();
    }

    private void draw() {
        body.removeAllViews();
        screen.month(body, month, this::goTo);
        var monthTools = screen.row();
        body.addView(monthTools);
        long pending = days.entrySet().stream()
            .filter(entry -> YearMonth.from(entry.getKey()).equals(month))
            .flatMap(entry -> entry.getValue().stream()).filter(reminder -> !reminder.closed(data)).count();
        screen.text(monthTools, pending == 1 ? "1 open reminder" : pending + " open reminders",
            13, screen.theme.muted(), true).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        screen.action(monthTools, "Today", () -> {
            selected = today;
            month = YearMonth.from(today);
            draw();
        });
        grid();
        agenda();
    }

    private void grid() {
        var grid = screen.card(body, screen.theme.surface());
        grid.setPadding(0, screen.dp(4), 0, screen.dp(4));
        var weekday = screen.row();
        grid.addView(weekday);
        for (var day : DayOfWeek.values()) {
            var label = screen.text(weekday, day.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 11, screen.theme.muted(), true);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(1);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        }
        LocalDate start = month.atDay(1);
        LocalDate date = start.minusDays(start.getDayOfWeek().getValue() - 1L);
        while (!date.isAfter(month.atEndOfMonth())) {
            var week = screen.row();
            grid.addView(week);
            for (int i = 0; i < 7; i++, date = date.plusDays(1)) {
                var cell = date;
                if (YearMonth.from(cell).equals(month)) dayCell(week, cell);
                else week.addView(new View(screen.host), new LinearLayout.LayoutParams(0, 1, 1));
            }
        }
    }

    private void dayCell(LinearLayout week, LocalDate cell) {
        var items = days.getOrDefault(cell, Collections.emptyList());
        long pending = items.stream().filter(reminder -> !reminder.closed(data)).count();
        boolean chosen = cell.equals(selected);
        var button = new Button(screen.host.dialogContext());
        button.setText(Integer.toString(cell.getDayOfMonth()) + (pending > 0 ? "\n•" : items.isEmpty() ? "" : "\n✓"));
        button.setTextSize(13);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(screen.dp(48));
        button.setMinimumHeight(screen.dp(48));
        button.setPadding(0, screen.dp(2), 0, screen.dp(2));
        button.setStateListAnimator(null);
        button.setTextColor(chosen ? screen.theme.accent() : screen.theme.ink());
        button.setSelected(chosen);
        var shape = screen.shape(chosen ? screen.theme.tint() : screen.theme.surface(), 10);
        if (cell.equals(today)) shape.setStroke(screen.dp(1), screen.theme.accent());
        button.setBackground(shape);
        button.setContentDescription(cell.format(DAY) + ", " + pending + " open, " + (items.size() - pending)
            + " completed" + (cell.equals(today) ? ", today" : ""));
        button.setOnClickListener(view -> { selected = cell; draw(); });
        week.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void agenda() {
        var items = days.getOrDefault(selected, Collections.emptyList());
        screen.gap(body, 14);
        var heading = screen.text(body, selected.format(DAY), 18, screen.theme.ink(), true);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        if (items.isEmpty()) {
            var empty = screen.card(body, screen.theme.surface());
            screen.text(empty, "No reminders for this day.", 14, screen.theme.muted(), false);
            return;
        }
        for (DueReminder reminder : items) {
            var card = screen.card(body, screen.theme.surface());
            card.setBackground(screen.touch(screen.theme.surface(), 16));
            card.setMinimumHeight(screen.dp(64));
            var row = screen.row();
            card.addView(row);
            var details = screen.column();
            row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
            screen.text(details, reminder.label(), 16, screen.theme.ink(), true);
            var effective = ReminderMonth.effective(reminder, data, zone);
            String status = reminder.closed(data) ? (reminder.paise() > 0 ? "Paid" : "Done")
                : !effective.equals(reminder.at()) ? "Snoozed" : "Scheduled";
            screen.gap(details, 4);
            screen.text(details, effective.format(TIME) + " · " + status, 13, screen.theme.muted(), false);
            if (reminder.paise() > 0)
                screen.text(details, Trip.money(reminder.paise()), 15, screen.theme.ink(), true);
            var arrow = new ImageView(screen.host);
            arrow.setImageResource(R.drawable.trip_next);
            arrow.setColorFilter(screen.theme.accent());
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(arrow, new LinearLayout.LayoutParams(screen.dp(24), screen.dp(24)));
            card.setFocusable(true);
            card.setOnClickListener(view -> screen.host.dailyScreen().reminderOptions(reminder, this::reload));
        }
    }
}
