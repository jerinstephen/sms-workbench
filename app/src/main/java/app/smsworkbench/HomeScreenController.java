package app.smsworkbench;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.widget.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Actionable home cards, rendered from saved account summaries. */
final class HomeScreenController {
    private final Context context;
    private final ThemeTokens theme;
    HomeScreenController(Context context, ThemeTokens theme) { this.context = context; this.theme = theme; }
    void show(LinearLayout host, PaydayPlan.Today plan, List<CardAccounts.Account> accounts,
            DailyLedger daily, ZoneId zone, Runnable openAccounts, Runnable openCommitments,
            HomeActionSummary actions, Runnable openReview) {
        var card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
        card.setPadding(pad, pad, pad, pad);
        var shape = new GradientDrawable(); shape.setColor(theme.surface()); shape.setCornerRadius(pad);
        card.setBackground(shape);
        var params = new LinearLayout.LayoutParams(-1, -2); params.setMargins(0, pad / 2, 0, pad / 2);
        host.addView(card, params);
        line(card, "Today’s spending", 15, false);
        line(card, NotificationFactory.money(plan.spent()), 24, true);
        var today = LocalDate.now(zone);
        var prefs = context.getSharedPreferences("card_settings", Context.MODE_PRIVATE);
        for (var account : accounts) {
            String id = account.id().toString();
            if (!account.credit() || prefs.getBoolean("hidden:" + id, false)) continue;
            var budget = PaydayPlan.amount(prefs.getString("budget:" + id, daily.get("payday:card_budget")));
            if (budget.signum() <= 0) continue;
            var bill = CardBillingSummary.from(account, today, zone, prefs.contains("close:" + id),
                prefs.getInt("close:" + id, 19), prefs.getInt("due:" + id, 8));
            line(card, "Card spending allowance · " + NotificationFactory.money(budget.subtract(bill.spending()).max(BigDecimal.ZERO)), 16, true);
            line(card, account.id().issuer() + " ••" + account.id().lastFour()
                + (bill.cycle() == null ? " · Remaining within your monthly plan" : " · Remaining within your cycle budget"), 12, false);
            action(card, "Review cards", openAccounts);
            break;
        }
        for (var account : accounts) {
            String id = account.id().toString();
            if (!account.credit() || prefs.getBoolean("hidden:" + id, false)) continue;
            boolean configured = prefs.contains("close:" + id);
            var bill = CardBillingSummary.from(account, today, zone, configured,
                prefs.getInt("close:" + id, 19), prefs.getInt("due:" + id, 8));
            if (bill.remaining() == null || bill.remaining().signum() <= 0 || bill.paymentDue() == null) continue;
            long days = ChronoUnit.DAYS.between(today, bill.paymentDue());
            if (days > 14) continue;
            line(card, account.id().issuer() + " card bill · " + NotificationFactory.money(bill.remaining()), 15, true);
            line(card, days < 0 ? "Overdue by " + -days + " days" : days == 0 ? "Due today" : "Due in " + days + " days", 13, false);
        }
        for (var due : actions.commitments()) {
            line(card, due.label() + " · " + Trip.money(due.paise()), 15, true);
            long days = ChronoUnit.DAYS.between(today, due.day());
            line(card, days == 0 ? "Due today" : "Due in " + days + " days", 13, false);
        }
        action(card, "Upcoming bills and EMIs", openCommitments);
        if (actions.reviewCount() > 0) action(card, actions.reviewCount() + " transactions need review", openReview);
    }
    private void line(LinearLayout host, String value, int size, boolean bold) {
        AwarenessCards.line(host, value, size, bold ? theme.ink() : theme.muted(), bold);
    }
    private void action(LinearLayout host, String label, Runnable action) {
        var button = new Button(context); button.setText(label); button.setAllCaps(false);
        button.setOnClickListener(view -> action.run()); host.addView(button);
    }
}
