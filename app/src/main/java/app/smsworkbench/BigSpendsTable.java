package app.smsworkbench;

import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.smsworkbench.core.format.MoneyFormat;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class BigSpendsTable {
    private final MainActivity host;
    private final ZoneId zone;
    private final ThemeTokens theme;
    private final LinearLayout rows;
    private TextView month, next;
    private YearMonth selected;
    private int request;

    BigSpendsTable(MainActivity host, ZoneId zone) {
        this.host = host;
        this.zone = zone;
        theme = host.theme;
        rows = host.column();
    }

    void attach(LinearLayout parent, YearMonth initial) {
        var card = host.card(parent, theme.surface());
        host.text(card, "Top 10 Spends", 18, theme.ink(), true);
        var nav = horizontal(card);
        var previous = cell(nav, "\u2039", 48, 24, true);
        previous.setContentDescription("Previous month");
        previous.setOnClickListener(v -> load(selected.minusMonths(1)));
        month = cell(nav, "", 0, 16, true);
        month.setGravity(Gravity.CENTER);
        next = cell(nav, "\u203a", 48, 24, true);
        next.setContentDescription("Next month");
        next.setOnClickListener(v -> load(selected.plusMonths(1)));
        card.addView(rows);
        load(initial);
    }

    private void load(YearMonth period) {
        selected = period;
        int current = ++request;
        month.setText(period.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)));
        next.setEnabled(period.isBefore(YearMonth.now(zone)));
        next.setAlpha(next.isEnabled() ? 1f : .3f);
        rows.setMinimumHeight(rows.getHeight());
        rows.removeAllViews();
        host.text(rows, "Loading payments...", 14, theme.muted(), false);
        host.readCategory(host.largestPaymentsFor(period), result -> {
            if (current != request || !rows.isAttachedToWindow()) return;
            rows.removeAllViews();
            rows.setMinimumHeight(0);
            if (result == null || result.isEmpty()) {
                host.text(rows, result == null ? "Could not load payments" : "No spending this month",
                    14, theme.muted(), false);
                return;
            }
            var heading = horizontal(rows);
            cell(heading, "Day", 40, 13, false);
            cell(heading, "Payee", 0, 13, false);
            cell(heading, "Amount", -2, 13, false);
            boolean hidden = WidgetPrivacy.hideAmountsSetting(host);
            for (var item : result) {
                var row = horizontal(rows);
                int day = Instant.ofEpochMilli(item.timestamp()).atZone(zone).getDayOfMonth();
                cell(row, Integer.toString(day), 40, 14, false);
                String name = item.merchant();
                cell(row, name == null || name.isBlank() ? "Payment" : name, 0, 14, true);
                cell(row, hidden ? "\u20b9\u2022\u2022\u2022" : MoneyFormat.compactPaise(item.paise()), -2, 15, true);
            }
        });
    }

    private LinearLayout horizontal(LinearLayout parent) {
        var line = new LinearLayout(host);
        line.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(line, new LinearLayout.LayoutParams(-1, -2));
        return line;
    }

    private TextView cell(LinearLayout line, String value, int width, int size, boolean bold) {
        var text = host.text(line, value, size, bold ? theme.ink() : theme.muted(), bold);
        text.setLayoutParams(new LinearLayout.LayoutParams(width > 0 ? host.dp(width) : width, -2, width == 0 ? 1 : 0));
        text.setGravity(width == 48 ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
        text.setMinHeight(host.dp(width == 48 ? 48 : 36));
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        if (width == 0) text.setPaddingRelative(0, 0, host.dp(6), 0);
        return text;
    }
}
