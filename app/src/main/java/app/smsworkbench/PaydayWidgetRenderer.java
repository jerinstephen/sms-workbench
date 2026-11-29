package app.smsworkbench;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

final class PaydayWidgetRenderer {
    static final String ACTION_CHECK_BEFORE_BUY = "app.smsworkbench.CHECK_BEFORE_BUY";
    static final String ACTION_SETUP_PAYDAY = "app.smsworkbench.SETUP_PAYDAY";

    static void publishCombined(Context context, AppWidgetManager manager, int[] ids,
                                PaydayPlan.SplitOverview split, int privacy) {
        if (ids.length == 0) return;
        var upiClick = activityIntent(context, UpiPaydayWidget.OPEN, null, 11);
        var cardClick = activityIntent(context, CardPaydayWidget.OPEN,
            split == null ? null : split.card().cardId(), 12);
        var setupClick = activityIntent(context, ACTION_SETUP_PAYDAY, null, 13);
        var unlockClick = activityIntent(context, PaydayWidget.OPEN, null, 14);

        boolean locked = privacy == R.string.widget_pin_hidden;
        boolean hidden = privacy != 0 && !locked;
        boolean needsSetup = !locked && !hidden && (split == null || !split.invitation().isEmpty()
            || split.combinedDaily() == null || split.combinedDaily().signum() <= 0);

        var tokens = WidgetTheme.tokens(context);
        int track = WidgetTheme.trackColor(tokens);
        int upiColor = tokens.accent();
        int cardColor = tokens.secondary();
        int amber = WidgetTheme.amberText(tokens);

        var ring2x2 = ringState(context, tokens, "Safe to spend", locked, hidden, needsSetup,
            locked ? unlockClick : setupClick,
            split == null ? null : split.combinedDaily(),
            split == null ? null : split.combinedDaily(),
            BigDecimal.ZERO, BigDecimal.ZERO,
            split == null ? "" : "Payday in " + split.days() + (split.days() == 1 ? " day" : " days"),
            upiColor, upiColor);

        RemoteViews wide4x1;
        RemoteViews side4x1;
        if (locked || hidden || needsSetup) {
            wide4x1 = ring2x2;
            side4x1 = ring2x2;
        } else {
            wide4x1 = new RemoteViews(context.getPackageName(), R.layout.payday_widget_combined);
            WidgetTheme.applySurface(context, wide4x1, tokens);
            wide4x1.setTextColor(R.id.payday_title, tokens.muted());
            wide4x1.setTextColor(R.id.payday_value, tokens.ink());
            wide4x1.setTextColor(R.id.payday_left_label, tokens.muted());
            wide4x1.setTextColor(R.id.payday_footer_right_1, tokens.muted());
            wide4x1.setTextColor(R.id.payday_split_legend, tokens.muted());
            wide4x1.setOnClickPendingIntent(R.id.widget_root, unlockClick);
            wide4x1.setTextViewText(R.id.payday_value, wholeMoney(context, split.combinedDaily()));
            wide4x1.setTextViewText(R.id.payday_footer_right_1,
                "Payday in " + split.days() + (split.days() == 1 ? " day" : " days"));
            wide4x1.setImageViewBitmap(R.id.payday_bar, PaydayWidgetGraphics.splitBar(
                context, split.upiSharePercent(), upiColor, cardColor));
            wide4x1.setTextViewText(R.id.payday_split_legend,
                "• UPI " + wholeMoney(context, split.upi().dayBudget())
                    + "  • Card " + wholeMoney(context, split.card().dayBudget()));

            side4x1 = new RemoteViews(context.getPackageName(), R.layout.payday_widget_side_by_side);
            WidgetTheme.applySurface(context, side4x1, tokens);
            side4x1.setTextColor(R.id.payday_upi_value, tokens.ink());
            side4x1.setTextColor(R.id.payday_card_value, tokens.ink());
            side4x1.setOnClickPendingIntent(R.id.payday_upi_column, upiClick);
            side4x1.setOnClickPendingIntent(R.id.payday_card_column, cardClick);
            boolean upiSetup = split.upi().dayBudget() == null || split.upi().dayBudget().signum() <= 0;
            boolean upiOver = !upiSetup && split.upi().overToday().signum() > 0;
            var upiState = WidgetState.classify(false, false, upiSetup, false, upiOver, false);
            side4x1.setTextViewText(R.id.payday_upi_value,
                upiState == WidgetState.Kind.NOT_SET_UP ? "Not set up" : wholeMoney(context, split.upi().left()));
            side4x1.setImageViewBitmap(R.id.payday_upi_bar, PaydayWidgetGraphics.progressBar(
                context, upiState == WidgetState.Kind.NOT_SET_UP ? 0f
                    : upiState == WidgetState.Kind.OVER_TODAY ? 1f : ratio(split.upi().left(), split.upi().dayBudget()),
                upiState == WidgetState.Kind.OVER_TODAY ? amber : upiColor, track));
            boolean cardSetup = split.card().dayBudget() == null || split.card().dayBudget().signum() <= 0;
            boolean cardOver = !cardSetup && split.card().overToday().signum() > 0;
            var cardState = WidgetState.classify(false, false, cardSetup, false, cardOver, false);
            side4x1.setTextViewText(R.id.payday_card_value,
                cardState == WidgetState.Kind.NOT_SET_UP ? "Not set up" : wholeMoney(context, split.card().left()));
            side4x1.setImageViewBitmap(R.id.payday_card_bar, PaydayWidgetGraphics.progressBar(
                context, cardState == WidgetState.Kind.NOT_SET_UP ? 0f
                    : cardState == WidgetState.Kind.OVER_TODAY ? 1f : ratio(split.card().left(), split.card().dayBudget()),
                cardState == WidgetState.Kind.OVER_TODAY ? amber : cardColor, track));
        }

        if (Build.VERSION.SDK_INT >= 31) {
            manager.updateAppWidget(ids, new RemoteViews(Map.of(
                new SizeF(110, 110), ring2x2,
                new SizeF(240, 60), wide4x1,
                new SizeF(240, 110), side4x1
            )));
            return;
        }
        manager.updateAppWidget(ids, wide4x1);
    }

    static void publishUpi(Context context, AppWidgetManager manager, int[] ids,
                           PaydayPlan.SplitOverview split, int privacy) {
        if (ids.length == 0) return;
        var upi = split == null ? null : split.upi();
        var tap = activityIntent(context, UpiPaydayWidget.OPEN, null, 21);
        var checkTap = activityIntent(context, ACTION_CHECK_BEFORE_BUY, null, 22);
        var setupTap = activityIntent(context, ACTION_SETUP_PAYDAY, null, 23);

        boolean locked = privacy == R.string.widget_pin_hidden;
        boolean hidden = privacy != 0 && !locked;
        boolean needsSetup = !locked && !hidden && (upi == null || !upi.invitation().isEmpty()
            || upi.dayBudget() == null || upi.dayBudget().signum() <= 0);

        var tokens = WidgetTheme.tokens(context);
        int track = WidgetTheme.trackColor(tokens);
        int upiColor = tokens.accent();
        int amber = WidgetTheme.amberText(tokens);

        var ring2x2 = ringState(context, tokens, "UPI left today", locked, hidden, needsSetup,
            needsSetup ? setupTap : tap,
            upi == null ? null : upi.left(),
            upi == null ? null : upi.dayBudget(),
            upi == null ? BigDecimal.ZERO : upi.overToday(),
            upi == null ? BigDecimal.ZERO : upi.tomorrow(),
            upi == null ? "" : "Payday in " + upi.days() + (upi.days() == 1 ? " day" : " days"),
            upiColor, upiColor);

        RemoteViews card4x2;
        if (locked || hidden || needsSetup) {
            card4x2 = ring2x2;
        } else {
            boolean over = upi.overToday().signum() > 0;
            var state = WidgetState.classify(false, false, false, false, over, false);
            card4x2 = new RemoteViews(context.getPackageName(), R.layout.payday_widget_upi);
            WidgetTheme.applySurface(context, card4x2, tokens);
            card4x2.setTextColor(R.id.payday_title, tokens.muted());
            card4x2.setTextColor(R.id.payday_value, tokens.ink());
            card4x2.setTextColor(R.id.payday_left_label, tokens.muted());
            card4x2.setTextColor(R.id.payday_of_total, tokens.muted());
            card4x2.setTextColor(R.id.payday_footer_left_1, tokens.muted());
            card4x2.setTextColor(R.id.payday_footer_right_1, tokens.muted());
            card4x2.setTextColor(R.id.payday_footer_left_2, tokens.muted());
            card4x2.setInt(R.id.payday_check, "setColorFilter", tokens.ink());
            card4x2.setOnClickPendingIntent(R.id.widget_root, tap);
            card4x2.setOnClickPendingIntent(R.id.payday_check, checkTap);
            card4x2.setTextViewText(R.id.payday_value, wholeMoney(context, upi.left()));
            card4x2.setTextViewText(R.id.payday_of_total, "of " + wholeMoney(context, upi.dayBudget()));
            card4x2.setTextViewText(R.id.payday_badge,
                WidgetState.statusLabel(state, wholeMoney(context, upi.overToday()), null));
            card4x2.setTextColor(R.id.payday_badge,
                state == WidgetState.Kind.OVER_TODAY ? amber : tokens.income());
            card4x2.setImageViewBitmap(R.id.payday_bar, PaydayWidgetGraphics.progressBar(
                context, state == WidgetState.Kind.OVER_TODAY ? 1f : ratio(upi.spent(), upi.dayBudget()),
                state == WidgetState.Kind.OVER_TODAY ? amber : upiColor, track));
            card4x2.setTextViewText(R.id.payday_footer_left_1,
                "Spent " + wholeMoney(context, upi.spent()) + " · " + upi.payments()
                    + (upi.payments() == 1 ? " payment" : " payments"));
            card4x2.setTextViewText(R.id.payday_footer_right_1,
                WidgetState.footerLabel(state, wholeMoney(context, upi.tomorrow()),
                    "Payday in " + upi.days() + (upi.days() == 1 ? " day" : " days"), null));
            card4x2.setTextViewText(R.id.payday_footer_left_2,
                "Balance " + wholeMoney(context, upi.balance()) + (upi.estimatedBalance() ? " · Estimated" : ""));
            int filledDots = upi.dayBudget().signum() <= 0 ? 0
                : Math.min(6, Math.max(1, Math.round(ratio(upi.left(), upi.dayBudget()) * 6)));
            card4x2.setImageViewBitmap(R.id.payday_dots, PaydayWidgetGraphics.paceDots(
                context, 6, filledDots, over ? amber : upiColor));
        }
        publishResponsive(manager, ids, ring2x2, card4x2);
    }

    static void publishCard(Context context, AppWidgetManager manager, int[] ids,
                            PaydayPlan.SplitOverview split, int privacy) {
        if (ids.length == 0) return;
        var card = split == null ? null : split.card();
        var tap = activityIntent(context, CardPaydayWidget.OPEN, card == null ? null : card.cardId(), 31);
        var checkTap = activityIntent(context, ACTION_CHECK_BEFORE_BUY, null, 32);
        var setupTap = activityIntent(context, ACTION_SETUP_PAYDAY, null, 33);

        boolean locked = privacy == R.string.widget_pin_hidden;
        boolean hidden = privacy != 0 && !locked;
        boolean needsSetup = !locked && !hidden && (card == null || !card.invitation().isEmpty()
            || card.dayBudget() == null || card.dayBudget().signum() <= 0);

        var tokens = WidgetTheme.tokens(context);
        int track = WidgetTheme.trackColor(tokens);
        int cardColor = tokens.secondary();
        int amber = WidgetTheme.amberText(tokens);

        String dueFooter = card != null && card.dueInDays() != null
            ? "Bill due in " + card.dueInDays() + "d"
            : "Cycle budget";
        var ring2x2 = ringState(context, tokens, "Card left today", locked, hidden, needsSetup,
            needsSetup ? setupTap : tap,
            card == null ? null : card.left(),
            card == null ? null : card.dayBudget(),
            card == null ? BigDecimal.ZERO : card.overToday(),
            card == null ? BigDecimal.ZERO : card.tomorrow(),
            dueFooter,
            cardColor, amber);

        RemoteViews card4x2;
        if (locked || hidden || needsSetup) {
            card4x2 = ring2x2;
        } else {
            boolean over = card.overToday().signum() > 0;
            var state = WidgetState.classify(false, false, false, false, over, false);
            card4x2 = new RemoteViews(context.getPackageName(), R.layout.payday_widget_card);
            WidgetTheme.applySurface(context, card4x2, tokens);
            card4x2.setTextColor(R.id.payday_title, tokens.muted());
            card4x2.setTextColor(R.id.payday_value, tokens.ink());
            card4x2.setTextColor(R.id.payday_left_label, tokens.muted());
            card4x2.setTextColor(R.id.payday_of_total, tokens.muted());
            card4x2.setTextColor(R.id.payday_footer_left_1, tokens.muted());
            card4x2.setTextColor(R.id.payday_footer_right_1, tokens.muted());
            card4x2.setTextColor(R.id.payday_footer_left_2, tokens.muted());
            card4x2.setTextColor(R.id.payday_footer_right_2, tokens.muted());
            card4x2.setInt(R.id.payday_check, "setColorFilter", tokens.ink());
            card4x2.setOnClickPendingIntent(R.id.widget_root, tap);
            card4x2.setOnClickPendingIntent(R.id.payday_check, checkTap);
            card4x2.setTextViewText(R.id.payday_title, card.cardLabel());
            card4x2.setTextViewText(R.id.payday_badge,
                state == WidgetState.Kind.OVER_TODAY || card.dueInDays() == null
                    ? WidgetState.statusLabel(state, wholeMoney(context, card.overToday()), null)
                    : "Due in " + card.dueInDays() + "d");
            card4x2.setTextColor(R.id.payday_badge,
                state == WidgetState.Kind.OVER_TODAY || card.dueInDays() != null ? amber : tokens.income());
            card4x2.setTextViewText(R.id.payday_value, wholeMoney(context, card.left()));
            card4x2.setTextViewText(R.id.payday_of_total, "of " + wholeMoney(context, card.dayBudget()));
            card4x2.setImageViewBitmap(R.id.payday_bar, PaydayWidgetGraphics.progressBar(
                context, state == WidgetState.Kind.OVER_TODAY ? 1f : ratio(card.spent(), card.dayBudget()),
                state == WidgetState.Kind.OVER_TODAY ? amber : cardColor, track));
            card4x2.setTextViewText(R.id.payday_footer_left_1, "Spent " + wholeMoney(context, card.spent()) + " today");
            card4x2.setTextViewText(R.id.payday_footer_right_1,
                WidgetState.footerLabel(state, wholeMoney(context, card.tomorrow()),
                    wholeMoney(context, card.toPayday()) + (card.hasCycle() ? " left in cycle" : " to payday"), null));
            card4x2.setTextViewText(R.id.payday_footer_left_2,
                "Cycle spend " + wholeMoney(context, card.cycleSpend())
                    + (card.estimatedBudget() ? " · Estimated" : ""));
            card4x2.setTextViewText(R.id.payday_footer_right_2,
                card.estimatedBill() != null
                    ? "Estimated bill " + wholeMoney(context, card.estimatedBill())
                    : card.budgetSource());
        }
        publishResponsive(manager, ids, ring2x2, card4x2);
    }

    private static RemoteViews ringState(Context context, ThemeTokens tokens, String title, boolean locked, boolean hidden,
                                         boolean needsSetup, PendingIntent click, BigDecimal left,
                                         BigDecimal dayBudget, BigDecimal overToday, BigDecimal tomorrow,
                                         String footer, int accentColor, int footerColor) {
        boolean over = overToday != null && overToday.signum() > 0;
        var state = WidgetState.classify(locked, hidden, needsSetup || dayBudget == null || dayBudget.signum() <= 0, false, over, false);
        var view = new RemoteViews(context.getPackageName(), R.layout.payday_widget_ring);
        WidgetTheme.applySurface(context, view, tokens);
        view.setOnClickPendingIntent(R.id.widget_root, click);
        if (state == WidgetState.Kind.LOCKED || state == WidgetState.Kind.HIDDEN) {
            view.setTextViewText(R.id.payday_title, "Safe to spend");
            view.setTextColor(R.id.payday_title, tokens.muted());
            view.setImageViewBitmap(R.id.payday_ring, PaydayWidgetGraphics.lockedRing(context, tokens.muted()));
            view.setViewVisibility(R.id.payday_ring_center, View.GONE);
            view.setViewVisibility(R.id.payday_badge, View.GONE);
            view.setTextViewText(R.id.payday_footer_left_1, WidgetState.statusLabel(state, "", ""));
            view.setTextColor(R.id.payday_footer_left_1, tokens.muted());
            return view;
        }
        if (state == WidgetState.Kind.NOT_SET_UP) {
            view.setTextViewText(R.id.payday_title, "Not set up");
            view.setTextColor(R.id.payday_title, tokens.muted());
            view.setImageViewBitmap(R.id.payday_ring, PaydayWidgetGraphics.setupRing(context, tokens.muted()));
            view.setViewVisibility(R.id.payday_ring_center, View.GONE);
            view.setViewVisibility(R.id.payday_badge, View.VISIBLE);
            view.setTextViewText(R.id.payday_badge, WidgetState.statusLabel(state, "", ""));
            view.setTextColor(R.id.payday_badge, tokens.accent());
            view.setTextViewText(R.id.payday_footer_left_1, WidgetState.footerLabel(state, "", "", ""));
            view.setTextColor(R.id.payday_footer_left_1, tokens.ink());
            return view;
        }
        int amber = WidgetTheme.amberText(tokens);
        view.setTextViewText(R.id.payday_title, title);
        view.setTextColor(R.id.payday_title, tokens.muted());
        view.setViewVisibility(R.id.payday_ring_center, View.VISIBLE);
        view.setTextViewText(R.id.payday_value, state == WidgetState.Kind.OVER_TODAY ? "₹0" : wholeMoney(context, left));
        view.setTextColor(R.id.payday_value, tokens.ink());
        view.setTextViewText(R.id.payday_of_total, "of " + wholeMoney(context, dayBudget));
        view.setTextColor(R.id.payday_of_total, tokens.muted());
        view.setImageViewBitmap(R.id.payday_ring, PaydayWidgetGraphics.ring(
            context, state == WidgetState.Kind.OVER_TODAY ? 1f : ratio(left, dayBudget),
            state == WidgetState.Kind.OVER_TODAY ? amber : accentColor, WidgetTheme.trackColor(tokens)));
        if (state == WidgetState.Kind.OVER_TODAY) {
            view.setViewVisibility(R.id.payday_badge, View.VISIBLE);
            view.setTextViewText(R.id.payday_badge, WidgetState.statusLabel(state, wholeMoney(context, overToday), ""));
            view.setTextColor(R.id.payday_badge, amber);
            view.setTextViewText(R.id.payday_footer_left_1, WidgetState.footerLabel(state, wholeMoney(context, tomorrow), "", ""));
            view.setTextColor(R.id.payday_footer_left_1, tokens.muted());
        } else {
            view.setViewVisibility(R.id.payday_badge, View.GONE);
            view.setTextViewText(R.id.payday_footer_left_1, footer);
            view.setTextColor(R.id.payday_footer_left_1, footerColor);
        }
        return view;
    }

    private static void publishResponsive(AppWidgetManager manager, int[] ids, RemoteViews small, RemoteViews wide) {
        if (Build.VERSION.SDK_INT >= 31) {
            manager.updateAppWidget(ids, new RemoteViews(Map.of(
                new SizeF(110, 110), small,
                new SizeF(240, 110), wide
            )));
            return;
        }
        for (int id : ids) {
            var options = manager.getAppWidgetOptions(id);
            int width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH);
            manager.updateAppWidget(id, width >= 220 ? wide : small);
        }
    }

    private static PendingIntent activityIntent(Context context, String action, String cardId, int requestCode) {
        var intent = new Intent(context, MainActivity.class).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (cardId != null && !cardId.isEmpty()) intent.putExtra(CardPaydayWidget.EXTRA_CARD_ID, cardId);
        return PendingIntent.getActivity(context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static float ratio(BigDecimal part, BigDecimal whole) {
        if (part == null || whole == null || whole.signum() <= 0) return 0f;
        return Math.max(0f, Math.min(1f, part.divide(whole, 4, RoundingMode.HALF_UP).floatValue()));
    }

    private static String wholeMoney(Context context, BigDecimal amount) {
        if (amount == null) return context.getString(R.string.widget_preview_placeholder);
        return SpendingWidget.money(context, amount.setScale(0, RoundingMode.DOWN));
    }
}
