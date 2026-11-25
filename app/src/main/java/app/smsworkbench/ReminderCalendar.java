package app.smsworkbench;

import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.*;

final class ReminderCalendar {
    private final MainActivity host;
    private final ZoneId zone;
    private final LocalDate today;
    private final Dialog dialog;
    private final int background, surface, ink, muted, accent, soft, border;
    private LocalDate selected;
    private YearMonth month;
    private Map<LocalDate, List<DueReminder>> days = Collections.emptyMap();
    private DailyLedger data;

    ReminderCalendar(MainActivity host, ZoneId zone) {
        this.host = host;
        this.zone = zone;
        today = LocalDate.now(zone);
        selected = today;
        month = YearMonth.from(today);
        boolean dark = (host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        background = dark ? 0xFF101B18 : 0xFFF3F6F4;
        surface = dark ? 0xFF192924 : Color.WHITE;
        ink = dark ? 0xFFF0F7F4 : 0xFF142B26;
        muted = dark ? 0xFFB0C7BE : 0xFF526660;
        accent = dark ? 0xFF9BE4C0 : 0xFF146454;
        soft = dark ? 0xFF254638 : 0xFFE4F1E8;
        border = dark ? 0xFF3C574C : 0xFFDDE7E1;
        dialog = new Dialog(host);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
    }

    void open() {
        reload();
        dialog.show();
        var window = dialog.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            window.setBackgroundDrawable(new ColorDrawable(background));
            window.setLayout(-1, -1);
        }
    }

    void reload() {
        var snapshot = host.dailyScreen().calendar();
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
        var root = column();
        root.setBackgroundColor(background);
        var header = row();
        header.setPadding(dp(12), dp(8), dp(12), dp(4));
        root.addView(header);
        icon(header, R.drawable.trip_back, "Close reminder calendar", dialog::dismiss);
        var title = text(header, "Reminder calendar", 22, ink, true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        var todayAction = button(header, "Today", () -> {
            selected = today;
            month = YearMonth.from(today);
            draw();
        });
        todayAction.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(48)));
        var scroll = new ScrollView(host);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        var body = column();
        body.setPadding(dp(12), 0, dp(12), dp(12));
        scroll.addView(body);
        var monthBar = row();
        body.addView(monthBar);
        icon(monthBar, R.drawable.trip_back, "Previous month", () -> goTo(month.minusMonths(1)));
        var monthName = text(monthBar, month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), 19, ink, true);
        monthName.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        monthName.setGravity(Gravity.CENTER);
        icon(monthBar, R.drawable.trip_next, "Next month", () -> goTo(month.plusMonths(1)));
        grid(body);
        agenda(body);
        dialog.setContentView(root);
    }

    private void grid(LinearLayout body) {
        var wide = new HorizontalScrollView(host);
        wide.setFillViewport(true);
        body.addView(wide);
        var grid = column();
        grid.setMinimumWidth(dp(336));
        grid.setBackground(shape(surface, 16, true));
        wide.addView(grid);
        var weekday = row();
        grid.addView(weekday);
        for (var day : DayOfWeek.values()) {
            var label = text(weekday, day.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 11, muted, true);
            label.setGravity(Gravity.CENTER);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, dp(32), 1));
        }
        LocalDate date = month.atDay(1).minusDays(month.atDay(1).getDayOfWeek().getValue() - 1L);
        LocalDate end = month.atEndOfMonth();
        while (!date.isAfter(end)) {
            var week = row();
            grid.addView(week);
            for (int i = 0; i < 7; i++, date = date.plusDays(1)) {
                LocalDate cell = date;
                int count = days.getOrDefault(cell, Collections.emptyList()).size();
                var label = new Button(host);
                boolean current = YearMonth.from(cell).equals(month);
                boolean chosen = cell.equals(selected);
                label.setText(current ? Integer.toString(cell.getDayOfMonth()) + (count == 0 ? "" : "\n• " + count) : "");
                label.setTextSize(13);
                label.setAllCaps(false);
                label.setMinWidth(0);
                label.setMinimumWidth(0);
                label.setPadding(0, 0, 0, 0);
                label.setStateListAnimator(null);
                label.setBackground(shape(chosen ? soft : surface, 10, cell.equals(today) && current));
                label.setTextColor(chosen ? accent : ink);
                label.setSelected(chosen);
                if (current) {
                    label.setContentDescription(cell.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy"))
                        + ", " + count + (count == 1 ? " reminder" : " reminders") + (cell.equals(today) ? ", today" : ""));
                    label.setOnClickListener(view -> { selected = cell; draw(); });
                } else {
                    label.setEnabled(false);
                    label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                }
                week.addView(label, new LinearLayout.LayoutParams(0, dp(52), 1));
            }
        }
    }

    private void agenda(LinearLayout body) {
        var items = days.getOrDefault(selected, Collections.emptyList());
        var heading = text(body, selected.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), 18, ink, true);
        heading.setPadding(dp(2), dp(16), 0, dp(6));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        if (items.isEmpty()) {
            text(body, "No SMS reminders for this day.", 14, muted, false);
            return;
        }
        for (DueReminder reminder : items) {
            var card = column();
            var params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(8);
            body.addView(card, params);
            card.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(soft), shape(surface, 14, true), null));
            card.setPadding(dp(14), dp(8), dp(14), dp(8));
            card.setMinimumHeight(dp(64));
            text(card, reminder.label(), 16, ink, true);
            var effective = ReminderMonth.effective(reminder, data, zone);
            String when = effective.format(DateTimeFormatter.ofPattern("h:mm a"));
            if (reminder.closed(data)) when += " · Done";
            else if (!effective.equals(reminder.at())) when += " · Snoozed";
            if (reminder.paise() > 0) when += " · " + Trip.money(reminder.paise());
            text(card, when, 13, muted, false);
            card.setFocusable(true);
            card.setOnClickListener(view -> host.dailyScreen().reminderOptions(reminder, this::reload));
        }
    }

    private void icon(LinearLayout row, int image, String title, Runnable action) {
        var button = new ImageButton(host);
        button.setImageResource(image);
        button.setColorFilter(accent);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setBackground(shape(soft, 14, false));
        button.setContentDescription(title);
        button.setTooltipText(title);
        button.setOnClickListener(view -> action.run());
        var size = new LinearLayout.LayoutParams(dp(48), dp(48));
        size.setMargins(dp(3), 0, dp(6), 0);
        row.addView(button, size);
    }

    private Button button(LinearLayout row, String title, Runnable action) {
        var button = new Button(host);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(accent);
        button.setBackground(shape(soft, 14, false));
        button.setOnClickListener(view -> action.run());
        row.addView(button);
        return button;
    }

    private GradientDrawable shape(int color, int radius, boolean outlined) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (outlined) drawable.setStroke(dp(1), border);
        return drawable;
    }

    private TextView text(LinearLayout parent, String text, int sp, int color, boolean bold) {
        var view = new TextView(host);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        parent.addView(view);
        return view;
    }

    private LinearLayout row() {
        var row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        var column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private int dp(int size) { return Math.round(size * host.getResources().getDisplayMetrics().density); }
}
